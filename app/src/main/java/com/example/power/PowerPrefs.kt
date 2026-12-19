package com.example.power

import android.content.Context
import android.content.SharedPreferences
import com.example.data.local.NoteWithDetails
import com.example.domain.ColorRule
import com.example.domain.GmailLabelImport
import com.example.domain.SmartFolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Per-device settings for the organising and list power features: smart folders, color rules,
 * nagging reminders, trash auto-empty, the quick-add notification, the screenshot inbox, the Gmail
 * label import and live read-only links. Kept in its own SharedPreferences file, like saved
 * searches these are view settings for this device, not note data.
 */
class PowerPrefs private constructor(context: Context) {
    private val app: Context = context.applicationContext
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _folders = MutableStateFlow(SmartFolder.decodeAll(prefs.getString(K_FOLDERS, null)))
    val smartFolders: StateFlow<List<SmartFolder>> = _folders.asStateFlow()

    private val _rules = MutableStateFlow(ColorRule.decodeAll(prefs.getString(K_RULES, null)))
    val colorRules: StateFlow<List<ColorRule>> = _rules.asStateFlow()

    private val _nag = MutableStateFlow(prefs.getStringSet(K_NAG, emptySet())!!.toSet())
    val nagNotes: StateFlow<Set<String>> = _nag.asStateFlow()

    private val _links = MutableStateFlow(readMap(K_LINKS).mapValues { it.value.toString() })
    /** Notes with a live read-only link: note id to Google Doc id. */
    val liveLinks: StateFlow<Map<String, String>> = _links.asStateFlow()

    private val _trashDays = MutableStateFlow(prefs.getInt(K_TRASH_DAYS, 30))
    val trashDays: StateFlow<Int> = _trashDays.asStateFlow()

    private val _quickAdd = MutableStateFlow(prefs.getString(K_QUICK_ADD, null))
    /** The list the pinned quick-add notification adds to, or null when it is off. */
    val quickAddNoteId: StateFlow<String?> = _quickAdd.asStateFlow()

    private val _screenshots = MutableStateFlow(prefs.getBoolean(K_SHOTS, false))
    val screenshotInbox: StateFlow<Boolean> = _screenshots.asStateFlow()

    private val _gmail = MutableStateFlow(prefs.getString(K_GMAIL_LABEL, GmailLabelImport.DEFAULT_LABEL)!!)
    val gmailLabel: StateFlow<String> = _gmail.asStateFlow()

    fun saveFolders(list: List<SmartFolder>) {
        prefs.edit().putString(K_FOLDERS, SmartFolder.encodeAll(list)).apply(); _folders.value = list
    }

    fun saveRules(list: List<ColorRule>) {
        prefs.edit().putString(K_RULES, ColorRule.encodeAll(list)).apply(); _rules.value = list
    }

    fun setNag(noteId: String, on: Boolean) {
        val next = if (on) _nag.value + noteId else _nag.value - noteId
        prefs.edit().putStringSet(K_NAG, next).apply(); _nag.value = next
    }

    fun isNagging(noteId: String) = noteId in _nag.value

    fun setLiveLink(noteId: String, docId: String?) {
        val next = if (docId == null) _links.value - noteId else _links.value + (noteId to docId)
        writeMap(K_LINKS, next); _links.value = next
    }

    /** When each live link was last pushed, to skip notes that haven't changed. */
    fun linkPushedAt(noteId: String): Long = readMap(K_LINK_PUSHED)[noteId]?.toString()?.toLongOrNull() ?: 0L
    fun setLinkPushedAt(noteId: String, at: Long) = writeMap(K_LINK_PUSHED, readMap(K_LINK_PUSHED) + (noteId to at))

    fun setTrashDays(days: Int) {
        prefs.edit().putInt(K_TRASH_DAYS, days).apply(); _trashDays.value = days
    }

    /** Note id to when the "will be deleted tomorrow" heads-up was shown. */
    fun trashWarned(): Map<String, Long> = readMap(K_TRASH_WARNED).mapValues { it.value.toString().toLongOrNull() ?: 0L }
    fun setTrashWarned(map: Map<String, Long>) = writeMap(K_TRASH_WARNED, map)

    fun setQuickAdd(noteId: String?) {
        prefs.edit().putString(K_QUICK_ADD, noteId).apply(); _quickAdd.value = noteId
    }

    fun setScreenshotInbox(on: Boolean) {
        prefs.edit().putBoolean(K_SHOTS, on).apply(); _screenshots.value = on
        if (on && screenshotsSeenUntil() == 0L) setScreenshotsSeenUntil(System.currentTimeMillis())
    }

    /** Screenshots taken before this time (epoch millis) are not offered again. */
    fun screenshotsSeenUntil(): Long = prefs.getLong(K_SHOTS_SEEN, 0L)
    fun setScreenshotsSeenUntil(at: Long) = prefs.edit().putLong(K_SHOTS_SEEN, at).apply()

    fun setGmailLabel(label: String) {
        val v = label.trim().ifEmpty { GmailLabelImport.DEFAULT_LABEL }
        prefs.edit().putString(K_GMAIL_LABEL, v).apply(); _gmail.value = v
    }
    fun gmailLastImport(): Long = prefs.getLong(K_GMAIL_LAST, 0L)
    fun setGmailLastImport(at: Long) = prefs.edit().putLong(K_GMAIL_LAST, at).apply()

    fun effectiveColor(note: NoteWithDetails): String = ColorRule.effectiveColor(note, _rules.value)

    private fun readMap(key: String): Map<String, Any> = runCatching {
        val o = JSONObject(prefs.getString(key, null) ?: return emptyMap())
        o.keys().asSequence().associateWith { o.get(it) }
    }.getOrDefault(emptyMap())

    private fun writeMap(key: String, map: Map<String, Any>) {
        prefs.edit().putString(key, JSONObject(map).toString()).apply()
    }

    companion object {
        private const val FILE = "mykeep_power"
        private const val K_FOLDERS = "smart_folders"
        private const val K_RULES = "color_rules"
        private const val K_NAG = "nag_notes"
        private const val K_LINKS = "live_links"
        private const val K_LINK_PUSHED = "live_links_pushed"
        private const val K_TRASH_DAYS = "trash_days"
        private const val K_TRASH_WARNED = "trash_warned"
        private const val K_QUICK_ADD = "quick_add_note"
        private const val K_SHOTS = "screenshot_inbox"
        private const val K_SHOTS_SEEN = "screenshot_seen_until"
        private const val K_GMAIL_LABEL = "gmail_label"
        private const val K_GMAIL_LAST = "gmail_last_import"

        @Volatile private var instance: PowerPrefs? = null
        fun get(context: Context): PowerPrefs =
            // A new application context (as in tests, which start a fresh app each time) gets a fresh copy.
            instance?.takeIf { it.app === context.applicationContext } ?: synchronized(this) {
                instance?.takeIf { it.app === context.applicationContext } ?: PowerPrefs(context).also { instance = it }
            }
    }
}
