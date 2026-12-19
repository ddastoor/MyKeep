package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.domain.CaptureTools
import com.example.ui.KEY_ON_THIS_DAY_HIDDEN
import com.example.ui.MyKeepViewModel
import com.example.ui.captureToolsPrefs
import com.example.ui.googlePhotosPickIntent
import com.example.ui.pinNoteShortcut
import com.example.ui.sendToWhatsApp
import com.example.ui.setExpiry
import com.example.ui.startOr
import com.example.ui.tickItems
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.Calendar
import java.util.TimeZone

// ------------------------------------------------------------------ 9. slash commands

/** The "/" menu under the note body while a command is being typed. */
@Composable
fun SlashCommandPanel(query: String, onPick: (CaptureTools.SlashCommand) -> Unit) {
    val list = remember(query) { CaptureTools.matchSlash(query).take(8) }
    if (list.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 3.dp,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().testTag("slash_menu"),
    ) {
        Column(Modifier.padding(vertical = 4.dp)) {
            list.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("slash_${c.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(c.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (c.id == "date") CaptureTools.formatDay(System.currentTimeMillis()) else c.hint,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Template picker for the "/template" command; [templates] are name to text. */
@Composable
fun SlashTemplateDialog(templates: List<Pair<String, String>>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert a template") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (templates.isEmpty()) Text("No templates yet.")
                templates.forEach { (name, text) ->
                    ListItem(headlineContent = { Text(name) }, modifier = Modifier.clickable { onPick(text) })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ------------------------------------------------------------------ 3. tap-to-act chips

/** Call, WhatsApp, Maps, Directions and Pay buttons for what's written in a note. */
@Composable
fun TapToActRow(details: NoteWithDetails, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val n = details.note
    val text = remember(n.title, n.body, details.checklistItems) { "${n.title}\n${n.body}\n${details.checklistItems.joinToString("\n") { it.text }}" }
    val actions = remember(text) { CaptureTools.findActions(text) }
    val hasPlace = n.locationLat != null || !n.locationAddress.isNullOrBlank() || !n.locationName.isNullOrBlank()
    if (actions.isEmpty() && !hasPlace) return
    @Composable
    fun chip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
        AssistChip(
            onClick = onClick,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
            leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
            modifier = Modifier.testTag(tag),
        )
    }
    val view = { url: String -> startOr(context, Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("tap_to_act"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasPlace) chip("Directions", Icons.Default.Directions, "act_directions") {
            view(CaptureTools.directionsUrl(n.locationName, n.locationAddress, n.locationLat, n.locationLng))
        }
        actions.forEachIndexed { i, a ->
            when (a.kind) {
                CaptureTools.ActionKind.PHONE -> {
                    chip("Call ${a.value}", Icons.Default.Phone, "act_call_$i") { startOr(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + a.value.filter { it.isDigit() || it == '+' }))) }
                    chip("WhatsApp", Icons.AutoMirrored.Filled.Chat, "act_whatsapp_$i") { view("https://wa.me/${CaptureTools.whatsAppNumber(a.value)}") }
                }
                CaptureTools.ActionKind.ADDRESS -> chip(a.value, Icons.Default.Place, "act_map_$i") { view(CaptureTools.mapsSearchUrl(a.value)) }
                CaptureTools.ActionKind.UPI -> chip("Pay ${a.value}", Icons.Default.Payments, "act_upi_$i") {
                    val chooser = Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(CaptureTools.upiPayUrl(a.value))), "Pay with")
                    if (!startOr(context, chooser)) Toast.makeText(context, "No UPI app found", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

// ------------------------------------------------------------------ note menu: send & capture

private enum class CapturePanel { MENU, REPLY, EXPIRY, QR }

/** "Send & capture" for one note: WhatsApp, tick from a reply, expiry date, QR code, home-screen shortcut. */
@Composable
fun CaptureToolsDialog(details: NoteWithDetails, viewModel: MyKeepViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var panel by remember { mutableStateOf(CapturePanel.MENU) }
    val n = details.note
    val isList = n.noteType == NoteType.CHECKLIST || details.checklistItems.isNotEmpty()
    when (panel) {
        CapturePanel.REPLY -> TickFromReplyDialog(details, viewModel, onDismiss)
        CapturePanel.EXPIRY -> ExpiryDateDialog(details, viewModel, onDismiss)
        CapturePanel.QR -> QrCodeDialog(details, onDismiss)
        CapturePanel.MENU -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Send & capture") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).testTag("capture_tools_dialog")) {
                    @Composable
                    fun row(label: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
                        ListItem(
                            headlineContent = { Text(label) },
                            supportingContent = { Text(sub) },
                            leadingContent = { Icon(icon, contentDescription = null) },
                            modifier = Modifier.clickable(onClick = onClick).testTag(tag),
                        )
                    }
                    row("Send to WhatsApp", if (isList) "As a ☐/☑ list" else "As text", Icons.Default.Share, "capture_whatsapp") {
                        onDismiss()
                        sendToWhatsApp(context, CaptureTools.noteToWhatsApp(details))
                    }
                    if (isList) row("Tick off from a reply", "Paste the WhatsApp reply", Icons.Default.CheckCircle, "capture_tick_reply") { panel = CapturePanel.REPLY }
                    val expiry = CaptureTools.noteExpiry(details)
                    row(
                        if (expiry != null) "Expiry: ${CaptureTools.formatDay(expiry)}" else "Set expiry date",
                        "Reminder 30 days before", Icons.Default.Event, "capture_expiry",
                    ) { panel = CapturePanel.EXPIRY }
                    row("Show as QR code", "Another phone scans it to get the note", Icons.Default.QrCode, "capture_qr") { panel = CapturePanel.QR }
                    row("Add to home screen", "Open this note in one tap", Icons.Default.AddToHomeScreen, "capture_shortcut") {
                        onDismiss()
                        if (!pinNoteShortcut(context, n.id, n.title)) viewModel.emitMessage("Your home screen doesn't support pinned shortcuts")
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
    }
}

@Composable
private fun TickFromReplyDialog(details: NoteWithDetails, viewModel: MyKeepViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var reply by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (reply.isEmpty() && text.isNotBlank()) reply = text
    }
    val items = remember(details.checklistItems) { details.sortedChecklist.map { CaptureTools.Item(it.id, it.text, it.isChecked, it.indentLevel) } }
    val matches = remember(reply, items) { CaptureTools.matchReply(reply, items) }
    var skipped by remember { mutableStateOf(setOf<String>()) }
    val chosen = matches.filter { it.itemId !in skipped }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tick off from a reply") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Paste the WhatsApp reply. “☑ Milk”, “got eggs and bread” or “rice ✅” tick those items.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(reply, { reply = it }, minLines = 3, modifier = Modifier.fillMaxWidth().testTag("tick_reply_text"), placeholder = { Text("Paste the reply here") })
                matches.forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = m.itemId !in skipped, onCheckedChange = { on -> skipped = if (on) skipped - m.itemId else skipped + m.itemId })
                        Text(m.text)
                    }
                }
                if (reply.isNotBlank() && matches.isEmpty()) Text("No list items found in that reply.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = { viewModel.tickItems(details.note.id, chosen.map { it.itemId }.toSet()); onDismiss() }, modifier = Modifier.testTag("tick_reply_apply")) {
                Text(if (chosen.isEmpty()) "Tick" else "Tick ${chosen.size}")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpiryDateDialog(details: NoteWithDetails, viewModel: MyKeepViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val current = CaptureTools.noteExpiry(details)
    // The date picker works in UTC days; convert from and to 9:00 local.
    val initialUtc = current?.let { ms ->
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)) }.timeInMillis
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = initialUtc)
    var remind by remember { mutableStateOf(true) }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(enabled = state.selectedDateMillis != null, modifier = Modifier.testTag("expiry_save"), onClick = {
                val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = state.selectedDateMillis!! }
                val local = Calendar.getInstance().apply { clear(); set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 9, 0, 0) }.timeInMillis
                viewModel.setExpiry(context, details.note.id, local, remind)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { viewModel.setExpiry(context, details.note.id, null, false); onDismiss() }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    ) {
        Column {
            DatePicker(state = state, title = { Text("Expires on", modifier = Modifier.padding(start = 24.dp, top = 16.dp)) })
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
                Checkbox(checked = remind, onCheckedChange = { remind = it })
                Text("Remind me 30 days before")
            }
        }
    }
}

/** A QR code that opens the note in MyKeep for the web on any phone, ready to save. */
@Composable
private fun QrCodeDialog(details: NoteWithDetails, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val n = details.note
    val link = remember(n.title, n.body, details.checklistItems) { CaptureTools.qrLink(n.title, n.body, n.noteType, details.sortedChecklist) }
    val bitmap = remember(link.url) { qrBitmap(link.url, 720) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share with a QR code") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Image(
                    bitmap = bitmap.asImageBitmap(), contentDescription = "QR code", filterQuality = FilterQuality.None,
                    modifier = Modifier.size(240.dp).background(Color.White).testTag("qr_code"),
                )
                Spacer(Modifier.size(8.dp))
                Text("Point another phone's camera at this code. It opens the note in MyKeep for the web, ready to save. Images and voice notes aren't included.", style = MaterialTheme.typography.bodySmall)
                if (link.truncated) Text("This note is long, so the code holds a shortened copy.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = {
            TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("MyKeep note link", link.url))
                Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy link") }
        },
    )
}

fun qrBitmap(text: String, size: Int): Bitmap {
    val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(matrix.width * matrix.height) { i -> if (matrix.get(i % matrix.width, i / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

// ------------------------------------------------------------------ 11. On this day

@Composable
fun OnThisDayCard(notes: List<NoteWithDetails>, onOpen: (NoteWithDetails) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val today = CaptureTools.dayKey(System.currentTimeMillis())
    var hidden by remember { mutableStateOf(captureToolsPrefs(context).getString(KEY_ON_THIS_DAY_HIDDEN, null)) }
    val list = remember(notes) {
        val byId = notes.associateBy { it.note.id }
        CaptureTools.onThisDay(notes.map { it.note }, System.currentTimeMillis(), 3).mapNotNull { x -> byId[x.note.id]?.let { it to x.yearsAgo } }
    }
    if (hidden == today || list.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("on_this_day"),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("On this day", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    hidden = today
                    captureToolsPrefs(context).edit().putString(KEY_ON_THIS_DAY_HIDDEN, today).apply()
                }, modifier = Modifier.testTag("on_this_day_hide")) { Icon(Icons.Default.Close, contentDescription = "Hide for today") }
            }
            list.forEach { (d, years) ->
                Column(Modifier.fillMaxWidth().clickable { onOpen(d) }.padding(vertical = 6.dp, horizontal = 2.dp)) {
                    Text(CaptureTools.yearsAgoLabel(years), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        d.note.title.ifBlank { d.note.body.lineSequence().firstOrNull().orEmpty() }.ifBlank { "Untitled" },
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 4. Google Photos

/** Returns a function that opens the Google Photos picker (or the system photo picker without it). */
@Composable
fun rememberGooglePhotosPicker(onPicked: (List<Uri>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data ?: return@rememberLauncherForActivityResult
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        if (uris.isNotEmpty()) onPicked(uris)
    }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris -> if (uris.isNotEmpty()) onPicked(uris) }
    return {
        val intent = googlePhotosPickIntent(context)
        if (intent == null || !runCatching { photos.launch(intent) }.isSuccess) {
            system.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

// ------------------------------------------------------------------ helpers for screens

@Composable
fun ExpiryRow(note: NoteEntity, expiry: Long, now: Long, onClick: () -> Unit) {
    val state = CaptureTools.expiryState(expiry, now)
    val color = when (state) {
        CaptureTools.ExpiryState.EXPIRED -> MaterialTheme.colorScheme.errorContainer
        CaptureTools.ExpiryState.SOON -> MaterialTheme.colorScheme.secondaryContainer
        CaptureTools.ExpiryState.LATER -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Surface(shape = RoundedCornerShape(14.dp), color = color, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("expiry_row")) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Event, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(note.title.ifBlank { note.body.lineSequence().firstOrNull().orEmpty() }.ifBlank { "Untitled" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    CaptureTools.expiryLabel(expiry, now) + (note.reminderTimeMillis?.let { " · reminder ${CaptureTools.formatDay(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
