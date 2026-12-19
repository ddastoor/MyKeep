package com.example.power

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.MainActivity
import com.example.R
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.repository.NotesRepository
import com.example.domain.GmailLabelImport
import com.example.domain.MessengerText
import com.example.domain.StorageCleanup
import com.example.domain.TrashPolicy
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.google.docs.GoogleDocsExport
import com.example.integrations.CrossAppSyncModule
import com.example.integrations.NotificationChannels
import com.example.integrations.ReminderBroadcastReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import java.util.UUID

/** Runs [block] off the main thread from a receiver, keeping the broadcast alive until it ends. */
internal fun BroadcastReceiver.runAsync(block: suspend () -> Unit) {
    val pending: BroadcastReceiver.PendingResult? = goAsync()
    if (pending == null) {
        runBlocking { block() }
        return
    }
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try { block() } finally { pending.finish() }
    }
}

private fun canNotify(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun openAppIntent(context: Context, noteId: String?, requestCode: Int): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (noteId != null) putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
    }
    return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

// ---------------------------------------------------------------------------------------------
// Nag mode: a reminder repeats every 10 minutes until it is marked done.
// ---------------------------------------------------------------------------------------------
object NagMode {
    const val INTERVAL_MS = 10 * 60_000L
    const val ACTION_STOP = "com.example.power.NAG_STOP"
    private const val EXTRA_NOTE = "note_id"

    /** Called when a time reminder fires: schedules the next nag unless the note is finished. */
    suspend fun onReminderFired(context: Context, noteId: String) {
        val prefs = PowerPrefs.get(context)
        if (!prefs.isNagging(noteId)) return
        val details = runCatching { MyKeepDatabase.getInstance(context).dao().getNoteByIdOnce(noteId) }.getOrNull()
        val finished = details == null || details.note.isTrashed || details.note.doneAt != null ||
            (details.checklistItems.isNotEmpty() && details.checklistItems.all { it.isChecked })
        if (finished) { prefs.setNag(noteId, false); return }
        scheduleNext(context, noteId, details!!.note.title, System.currentTimeMillis() + INTERVAL_MS)
    }

    fun scheduleNext(context: Context, noteId: String, title: String, at: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderBroadcastReceiver::class.java).apply {
            putExtra(NotificationChannels.EXTRA_NOTE_ID, noteId)
            putExtra(NotificationChannels.EXTRA_NOTE_TITLE, title)
        }
        // Same request code as the note's reminder, so clearing the reminder also stops the nagging.
        val pi = PendingIntent.getBroadcast(context, noteId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.set(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Adds "Done, stop reminding" to a reminder notification for a nagging note. */
    fun addStopAction(builder: NotificationCompat.Builder, context: Context, noteId: String): NotificationCompat.Builder {
        if (!PowerPrefs.get(context).isNagging(noteId)) return builder
        val intent = Intent(context, NagStopReceiver::class.java).setAction(ACTION_STOP).putExtra(EXTRA_NOTE, noteId)
        val pi = PendingIntent.getBroadcast(context, noteId.hashCode() + 7, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return builder.addAction(0, "Done, stop reminding", pi).setSubText("Repeats every 10 minutes")
    }

    fun stop(context: Context, noteId: String) {
        PowerPrefs.get(context).setNag(noteId, false)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, noteId.hashCode(), Intent(context, ReminderBroadcastReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.cancel(pi)
        NotificationManagerCompat.from(context).cancel(noteId.hashCode())
    }

    internal fun noteIdOf(intent: Intent): String? = intent.getStringExtra(EXTRA_NOTE)
}

class NagStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val noteId = NagMode.noteIdOf(intent) ?: return
        NagMode.stop(context.applicationContext, noteId)
    }
}

// ---------------------------------------------------------------------------------------------
// Quick add from a pinned notification: a reply box that adds straight to a chosen list.
// ---------------------------------------------------------------------------------------------
object QuickAddNotification {
    const val CHANNEL = "mykeep_quick_add"
    const val ACTION_ADD = "com.example.power.QUICK_ADD"
    const val KEY_TEXT = "quick_add_text"
    private const val NOTIFICATION_ID = 0x51A0

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL, "Quick add", NotificationManager.IMPORTANCE_LOW).apply {
                description = "A pinned notification with a reply box that adds items to a list"
                setShowBadge(false)
            }
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun show(context: Context, lastAdded: String? = null) {
        val noteId = PowerPrefs.get(context).quickAddNoteId.value ?: return hide(context)
        val details = withContext(Dispatchers.IO) { MyKeepDatabase.getInstance(context).dao().getNoteByIdOnce(noteId) }
        if (details == null || details.note.isTrashed || details.note.isPrivate) {
            PowerPrefs.get(context).setQuickAdd(null)
            return hide(context)
        }
        if (!canNotify(context)) return
        ensureChannel(context)
        val title = details.note.title.ifBlank { "your list" }
        val input = RemoteInput.Builder(KEY_TEXT).setLabel("Add to $title (commas for several)").build()
        val addIntent = Intent(context, QuickAddReceiver::class.java).setAction(ACTION_ADD)
        val addPi = PendingIntent.getBroadcast(
            context, NOTIFICATION_ID, addIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0),
        )
        val action = NotificationCompat.Action.Builder(0, "Add item", addPi).addRemoteInput(input).setAllowGeneratedReplies(false).build()
        val open = details.checklistItems.count { !it.isChecked }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Quick add: $title")
            .setContentText(lastAdded?.let { "Added $it · $open open" } ?: "$open open item${if (open == 1) "" else "s"}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent(context, noteId, NOTIFICATION_ID))
            .addAction(action)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n)
    }

    fun hide(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)

    /** Adds [text] (split on commas and new lines) as open items at the end of the list. */
    suspend fun addItems(context: Context, noteId: String, text: String): List<String> {
        val parts = text.split(',', '\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()
        val repo = NotesRepository(MyKeepDatabase.getInstance(context).dao())
        val details = repo.getNoteOnce(noteId) ?: return emptyList()
        if (details.note.isPrivate) return emptyList()
        val items = details.sortedChecklist + parts.map { ChecklistItemEntity(noteId = noteId, text = it) }
        val note = if (details.note.noteType == NoteType.CHECKLIST) details.note else details.note.copy(noteType = NoteType.CHECKLIST)
        repo.saveNoteEdits(note, items, recordVersion = true, versionLabel = "Added from the notification")
        return parts
    }
}

class QuickAddReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(QuickAddNotification.KEY_TEXT)?.toString().orEmpty()
        val app = context.applicationContext
        runAsync {
            val noteId = PowerPrefs.get(app).quickAddNoteId.value ?: return@runAsync
            val added = QuickAddNotification.addItems(app, noteId, text)
            QuickAddNotification.show(app, added.joinToString(", ").takeIf { it.isNotEmpty() })
        }
    }
}

/** Shows the quick-add notification again after a restart. */
class QuickAddBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        runAsync { QuickAddNotification.show(app) }
    }
}

// ---------------------------------------------------------------------------------------------
// Screenshot inbox: new screenshots are offered as notes, with their text read.
// ---------------------------------------------------------------------------------------------
object ScreenshotInbox {
    data class Shot(val uri: Uri, val name: String, val takenAt: Long, val bytes: Long)

    val permission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(context, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED)

    /** Screenshots taken after [since] (epoch millis), newest first. */
    fun newShots(context: Context, since: Long, limit: Int = 30): List<Shot> {
        if (!hasPermission(context)) return emptyList()
        val out = mutableListOf<Shot>()
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.SIZE)
        val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Images.Media.RELATIVE_PATH else MediaStore.Images.Media.DATA
        val selection = "${MediaStore.Images.Media.DATE_ADDED} > ? AND ($pathColumn LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?)"
        val args = arrayOf((since / 1000).toString(), "%Screenshot%", "Screenshot%")
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args, "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getLong(0)
                    out += Shot(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), c.getString(1) ?: "Screenshot", c.getLong(2) * 1000, c.getLong(3))
                }
            }
        }
        return out
    }
}

// ---------------------------------------------------------------------------------------------
// Time-blocking: put a note on a calendar slot.
// ---------------------------------------------------------------------------------------------
object CalendarBlocks {
    data class Result(val eventId: Long?, val fallback: Intent?)

    fun block(context: Context, details: NoteWithDetails, start: Long, minutes: Int): Result {
        val title = details.note.title.ifBlank { details.sortedChecklist.firstOrNull()?.text ?: "MyKeep note" }
        val desc = CrossAppSyncModule.formatNotePlainText(details)
        val end = start + minutes * 60_000L
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.Events.DESCRIPTION, desc)
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
        }
        if (!CrossAppSyncModule.hasCalendarPermissions(context)) return Result(null, intent)
        return runCatching {
            val calId = context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID),
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
                arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
                "${CalendarContract.Calendars.IS_PRIMARY} DESC",
            )?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: return Result(null, intent)
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, desc)
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, end)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            }
            val id = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)?.lastPathSegment?.toLongOrNull()
            if (id == null) Result(null, intent) else Result(id, null)
        }.getOrElse { Result(null, intent) }
    }
}

// ---------------------------------------------------------------------------------------------
// Sharing: Telegram and Signal, and live read-only links served from Google Drive.
// ---------------------------------------------------------------------------------------------
object MessengerShare {
    fun intent(context: Context, packageName: String, text: String): Intent {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        val installed = runCatching { context.packageManager.getPackageInfo(packageName, 0) }.isSuccess
        return when {
            installed -> send.setPackage(packageName)
            packageName == MessengerText.TELEGRAM_PACKAGE -> Intent(Intent.ACTION_VIEW, Uri.parse(MessengerText.telegramWebUrl(text)))
            else -> Intent.createChooser(send, "Signal isn't installed. Share with…")
        }
    }

    fun launch(context: Context, packageName: String, text: String) {
        val i = intent(context, packageName, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(i) } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

object ReadOnlyLinks {
    private val http = OkHttpClient()
    private val JSON = "application/json; charset=UTF-8".toMediaType()

    fun viewUrl(docId: String) = "https://docs.google.com/document/d/$docId/view"

    /** Sends the note to its Google Doc and lets anyone with the link read it. */
    suspend fun publish(context: Context, details: NoteWithDetails, token: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val dao = MyKeepDatabase.getInstance(context).dao()
            val doc = GoogleDocsExport(dao).send(details, token).getOrThrow()
            val body = """{"role":"reader","type":"anyone","allowFileDiscovery":false}""".toRequestBody(JSON)
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/${doc.docId}/permissions?supportsAllDrives=true")
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code, res.body?.string()))
            }
            PowerPrefs.get(context).setLiveLink(details.note.id, doc.docId)
            PowerPrefs.get(context).setLinkPushedAt(details.note.id, details.note.updatedAt)
            viewUrl(doc.docId)
        }
    }

    /** Stops sharing: removes the "anyone with the link" permission. The Doc itself stays in Drive. */
    suspend fun unpublish(context: Context, noteId: String, token: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val docId = PowerPrefs.get(context).liveLinks.value[noteId] ?: return@runCatching
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/$docId/permissions/anyoneWithLink?supportsAllDrives=true")
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful && res.code != 404) throw IllegalStateException(GoogleApiAuth.explainHttpError("Google Drive", res.code, res.body?.string()))
            }
            PowerPrefs.get(context).setLiveLink(noteId, null)
        }
    }

    /** Re-sends linked notes that changed since their last push, quietly (no consent screens). */
    suspend fun refreshChanged(context: Context, notes: List<NoteWithDetails>) {
        val prefs = PowerPrefs.get(context)
        val links = prefs.liveLinks.value
        if (links.isEmpty()) return
        val changed = notes.filter { it.note.id in links && !it.note.isPrivate && !it.note.isTrashed && it.note.updatedAt > prefs.linkPushedAt(it.note.id) }
        if (changed.isEmpty()) return
        val token = (GoogleApiAuth.request(context, listOf(GoogleScopes.DRIVE_FILE)) as? GoogleAuthResult.Token)?.accessToken ?: return
        val dao = MyKeepDatabase.getInstance(context).dao()
        for (d in changed) {
            if (GoogleDocsExport(dao).send(d, token).isSuccess) prefs.setLinkPushedAt(d.note.id, d.note.updatedAt)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Email forwarding through a Gmail label.
// ---------------------------------------------------------------------------------------------
object GmailLabelSync {
    private val http = OkHttpClient()
    private const val API = "https://gmail.googleapis.com/gmail/v1/users/me"

    data class Outcome(val imported: Int, val skipped: Int, val labelFound: Boolean)

    private fun get(token: String, url: String): JSONObject {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException(GoogleApiAuth.explainHttpError("Gmail", res.code, body))
            return JSONObject(body)
        }
    }

    private fun decode(data: String): String =
        runCatching { String(Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8) }.getOrDefault("")

    /** The plain text of a message payload: text/plain if there is one, else the HTML as text. */
    internal fun bodyText(payload: JSONObject): String {
        var plain: String? = null
        var html: String? = null
        fun walk(p: JSONObject) {
            val mime = p.optString("mimeType")
            val data = p.optJSONObject("body")?.optString("data").orEmpty()
            if (data.isNotEmpty()) {
                if (mime == "text/plain" && plain == null) plain = decode(data)
                if (mime == "text/html" && html == null) html = decode(data)
            }
            val parts = p.optJSONArray("parts") ?: return
            for (i in 0 until parts.length()) walk(parts.getJSONObject(i))
        }
        walk(payload)
        return plain ?: html?.let(GmailLabelImport::htmlToText).orEmpty()
    }

    suspend fun run(context: Context, token: String, label: String): Outcome = withContext(Dispatchers.IO) {
        val labels = get(token, "$API/labels").optJSONArray("labels")
        val labelId = (0 until (labels?.length() ?: 0)).map { labels!!.getJSONObject(it) }
            .firstOrNull { it.optString("name").equals(label, ignoreCase = true) }?.optString("id")
            ?: return@withContext Outcome(0, 0, labelFound = false)
        val list = get(token, "$API/messages?labelIds=${URLEncoder.encode(labelId, "UTF-8")}&maxResults=50").optJSONArray("messages")
        val repo = NotesRepository(MyKeepDatabase.getInstance(context).dao())
        var imported = 0
        var skipped = 0
        for (i in 0 until (list?.length() ?: 0)) {
            val id = list!!.getJSONObject(i).optString("id")
            if (repo.findByFingerprint(GmailLabelImport.fingerprint(id)) != null) { skipped++; continue }
            val msg = get(token, "$API/messages/$id?format=full")
            val payload = msg.optJSONObject("payload") ?: continue
            val headers = payload.optJSONArray("headers")
            fun header(name: String) = (0 until (headers?.length() ?: 0)).map { headers!!.getJSONObject(it) }
                .firstOrNull { it.optString("name").equals(name, ignoreCase = true) }?.optString("value").orEmpty()
            val draft = GmailLabelImport.draft(id, msg.optString("threadId", id), header("Subject"), header("From"), header("Date"), bodyText(payload).ifBlank { msg.optString("snippet") })
            val noteId = repo.createNote(title = draft.title, body = draft.body, sourceFingerprint = draft.fingerprint)
            repo.getNoteOnce(noteId)?.let { d ->
                repo.saveNoteEdits(d.note.copy(sourceUrl = draft.sourceUrl, sourceLabel = draft.sourceLabel), emptyList(), recordVersion = false)
            }
            imported++
        }
        PowerPrefs.get(context).setGmailLastImport(System.currentTimeMillis())
        Outcome(imported, skipped, labelFound = true)
    }
}

// ---------------------------------------------------------------------------------------------
// Storage cleanup: find huge images and audio, and compress or remove them.
// ---------------------------------------------------------------------------------------------
object StorageScan {
    data class Item(val attachment: AttachmentEntity, val noteTitle: String, val bytes: Long)

    fun scan(notes: List<NoteWithDetails>): List<Item> = notes
        .filter { !it.note.isPrivate }
        .flatMap { d ->
            d.attachments.filter { it.type != AttachmentType.LINK_PREVIEW }.mapNotNull { a ->
                val f = File(a.localPath)
                if (!f.exists()) null else Item(a, d.note.title.ifBlank { "Untitled" }, f.length())
            }
        }
        .sortedByDescending { it.bytes }

    /** Re-encodes an image at most [StorageCleanup.MAX_SIDE] pixels on its longest side. Returns bytes saved. */
    suspend fun compress(context: Context, repo: NotesRepository, item: Item): Long = withContext(Dispatchers.IO) {
        val src = File(item.attachment.localPath)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return@withContext 0L
        var sample = 1
        while (longest / (sample * 2) >= StorageCleanup.MAX_SIDE) sample *= 2
        val decoded = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext 0L
        val scale = minOf(1f, StorageCleanup.MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
        val bmp = if (scale < 1f) Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true) else decoded
        val out = File(src.parentFile, "img_${UUID.randomUUID().toString().take(8)}.jpg")
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        if (out.length() >= src.length()) { out.delete(); return@withContext 0L }
        val saved = src.length() - out.length()
        repo.setSyncedAttachmentPath(item.attachment.copy(mimeType = "image/jpeg"), out.absolutePath)
        src.delete()
        saved
    }

    suspend fun remove(repo: NotesRepository, item: Item) = withContext(Dispatchers.IO) {
        repo.removeAttachment(item.attachment.id)
        File(item.attachment.localPath).delete()
    }
}

// ---------------------------------------------------------------------------------------------
// Export everything to PDF.
// ---------------------------------------------------------------------------------------------
object PdfExport {
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 48

    fun write(context: Context, notes: List<NoteWithDetails>, title: String): File {
        val doc = PdfDocument()
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 16f; typeface = Typeface.DEFAULT_BOLD }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = 0xFF777777.toInt() }
        val width = PAGE_W - 2 * MARGIN
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun newPage() {
            page?.let { doc.finishPage(it) }
            page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, ++pageNo).create())
            y = MARGIN.toFloat()
        }
        fun draw(text: String, paint: TextPaint, gapAfter: Float = 4f) {
            if (text.isEmpty()) return
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            for (line in 0 until layout.lineCount) {
                val h = (layout.getLineBottom(line) - layout.getLineTop(line)).toFloat()
                if (page == null || y + h > PAGE_H - MARGIN) newPage()
                val c = page!!.canvas
                c.save()
                c.translate(MARGIN.toFloat(), y - layout.getLineTop(line))
                c.clipRect(0, layout.getLineTop(line), width, layout.getLineBottom(line))
                layout.draw(c)
                c.restore()
                y += h
            }
            y += gapAfter
        }
        newPage()
        draw(title, TextPaint(titlePaint).apply { textSize = 22f }, 2f)
        draw("${notes.size} note${if (notes.size == 1) "" else "s"} · exported ${DateFormat.getDateTimeInstance().format(Date())}", metaPaint, 18f)
        for (d in notes) {
            if (y > PAGE_H - MARGIN - 80) newPage()
            draw(d.note.title.ifBlank { "Untitled" }, titlePaint, 2f)
            draw(DateFormat.getDateInstance().format(Date(d.note.updatedAt)) + (if (d.tags.isNotEmpty()) " · " + d.tags.joinToString(", ") { it.name } else ""), metaPaint, 6f)
            if (d.note.body.isNotBlank()) draw(d.note.body.trim(), bodyPaint, 6f)
            d.sortedChecklist.forEach { item ->
                draw("    ".repeat(item.indentLevel.coerceIn(0, 3)) + (if (item.isChecked) "☑ " else "☐ ") + item.text, bodyPaint, 1f)
            }
            val att = d.attachments.count { it.type != AttachmentType.LINK_PREVIEW }
            if (att > 0) draw("$att attachment${if (att == 1) "" else "s"} not included", metaPaint, 0f)
            y += 18f
        }
        page?.let { doc.finishPage(it) }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safe = title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "MyKeep" }
        val file = File(dir, "$safe.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return file
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share PDF",
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Trash auto-empty with a heads-up first.
// ---------------------------------------------------------------------------------------------
object TrashAutoEmpty {
    private const val CHANNEL = "mykeep_housekeeping"

    data class Result(val warned: Int, val deleted: List<String>)

    /** Warns about notes that will be deleted soon and deletes those warned about at least a day ago. */
    suspend fun run(context: Context, repo: NotesRepository, now: Long = System.currentTimeMillis()): Result {
        val prefs = PowerPrefs.get(context)
        val trashed = repo.getAllNotesOnce().filter { it.note.isTrashed }.associate { it.note.id to it.note.updatedAt }
        val warned = prefs.trashWarned().filterKeys { it in trashed }
        val plan = TrashPolicy.plan(trashed, prefs.trashDays.value, warned, now)
        plan.toDelete.forEach { repo.deleteNotePermanently(it) }
        val nextWarned = warned - plan.toDelete.toSet() + plan.toWarn.associateWith { now }
        prefs.setTrashWarned(nextWarned)
        if (plan.toWarn.isNotEmpty()) notifyHeadsUp(context, plan.toWarn.size)
        return Result(plan.toWarn.size, plan.toDelete)
    }

    @SuppressLint("MissingPermission")
    private fun notifyHeadsUp(context: Context, count: Int) {
        if (!canNotify(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Housekeeping", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val text = "$count note${if (count == 1) "" else "s"} in Trash will be deleted for good tomorrow. Open Trash to restore any you want to keep."
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Trash will be emptied tomorrow")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context, null, 0x7A54))
            .build()
        NotificationManagerCompat.from(context).notify(0x7A54, n)
    }
}
