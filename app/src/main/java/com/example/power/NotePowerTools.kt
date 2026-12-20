package com.example.power

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.selectable
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.domain.MessengerText
import com.example.domain.PriceQuantity
import com.example.domain.SpokenList
import com.example.domain.TimeBlock
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.launch
import java.util.Calendar

/** Running total for checklists whose items have prices, e.g. "2 x Milk @ 1.20". */
@Composable
fun ChecklistTotalsRow(items: List<ChecklistItemEntity>, modifier: Modifier = Modifier) {
    val totals = remember(items) { PriceQuantity.totals(items.map { it.text to it.isChecked }) } ?: return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        modifier = modifier.fillMaxWidth().testTag("checklist_totals"),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Total ${PriceQuantity.money(totals.total, totals.currency)}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "In cart ${PriceQuantity.money(totals.inCart, totals.currency)} · Left ${PriceQuantity.money(totals.remaining, totals.currency)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun Context.copy(text: String) {
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("MyKeep", text))
}

/** The Android voice typing screen; returns what was said. */
@Composable
fun rememberSpeechLauncher(onText: (String) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (result.resultCode == Activity.RESULT_OK && !said.isNullOrBlank()) onText(said)
    }
    return {
        runCatching {
            launcher.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say the items, like \"milk, eggs and bread\""),
            )
        }
    }
}

/**
 * List and reminder tools for one note: shopping mode, add items by voice, nag mode, time-block on
 * the calendar, send to Telegram or Signal, a live read-only link and a PDF.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotePowerToolsDialog(
    details: NoteWithDetails,
    viewModel: MyKeepViewModel,
    onDismiss: () -> Unit,
    onLaunch: (Intent) -> Unit,
    beforeAction: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PowerPrefs.get(context) }
    val nagging by prefs.nagNotes.collectAsState()
    val links by prefs.liveLinks.collectAsState()
    val noteId = details.note.id
    val isList = details.note.noteType == NoteType.CHECKLIST || details.checklistItems.isNotEmpty()
    var shopping by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }

    fun addSpoken(text: String) {
        val items = SpokenList.split(text)
        if (items.isEmpty()) return
        scope.launch {
            val current = viewModel.repository.getNoteOnce(noteId) ?: return@launch
            val merged = current.sortedChecklist + items.map { ChecklistItemEntity(noteId = noteId, text = it) }
            viewModel.repository.saveNoteEdits(current.note.copy(noteType = NoteType.CHECKLIST), merged, recordVersion = true, versionLabel = "Added by voice")
            viewModel.emitMessage("Added ${items.size} item${if (items.size == 1) "" else "s"}: ${items.joinToString(", ")}")
        }
    }
    val speak = rememberSpeechLauncher(::addSpoken)

    var pendingLink by remember { mutableStateOf<(suspend (String) -> Unit)?>(null) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = (context as? Activity)?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
            ?: generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        val run = pendingLink
        pendingLink = null
        if (token != null && run != null) scope.launch { run(token) } else busy = null
    }
    fun withDrive(label: String, block: suspend (String) -> Unit) {
        busy = label
        scope.launch {
            when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.DRIVE_FILE))) {
                is GoogleAuthResult.Token -> block(auth.accessToken)
                is GoogleAuthResult.NeedsConsent -> { pendingLink = block; consent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build()) }
                is GoogleAuthResult.Failed -> { busy = null; viewModel.emitMessage(auth.message) }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("List & reminder tools") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (isList) {
                    ListItem(
                        headlineContent = { Text("Shopping mode") },
                        supportingContent = { Text("Big tap targets, screen stays on, ticked items hide") },
                        leadingContent = { Icon(Icons.Default.ShoppingCart, null) },
                        modifier = Modifier.clickable { beforeAction(); shopping = true }.testTag("tool_shopping_mode"),
                    )
                }
                ListItem(
                    headlineContent = { Text("Add items by voice") },
                    supportingContent = { Text("Say \"milk, eggs and bread\" to add three items") },
                    leadingContent = { Icon(Icons.Default.Mic, null) },
                    modifier = Modifier.clickable { beforeAction(); speak() }.testTag("tool_voice_list"),
                )
                ListItem(
                    headlineContent = { Text("Nag mode") },
                    supportingContent = {
                        Text(
                            if (details.note.reminderTimeMillis == null) "Set a time reminder first; it will then repeat every 10 minutes until you tap Done"
                            else "The reminder repeats every 10 minutes until you tap Done",
                        )
                    },
                    leadingContent = { Icon(Icons.Default.NotificationsActive, null) },
                    trailingContent = {
                        Switch(
                            checked = noteId in nagging,
                            onCheckedChange = { on ->
                                if (on) prefs.setNag(noteId, true) else NagMode.stop(context, noteId)
                                val due = details.note.reminderTimeMillis
                                if (on && due != null && due < System.currentTimeMillis()) {
                                    NagMode.scheduleNext(context, noteId, details.note.title, System.currentTimeMillis() + NagMode.INTERVAL_MS)
                                } else if (!on && due != null && due > System.currentTimeMillis()) {
                                    // Stopping cancelled the alarm; put the upcoming reminder back.
                                    viewModel.locationManager.scheduleTimeReminder(noteId, details.note.title, details.note.body.take(120), due)
                                }
                            },
                            modifier = Modifier.testTag("tool_nag_switch"),
                        )
                    },
                )
                ListItem(
                    headlineContent = { Text("Put on the calendar") },
                    supportingContent = { Text("Block time for this note in Google Calendar") },
                    leadingContent = { Icon(Icons.Default.CalendarMonth, null) },
                    modifier = Modifier.clickable { beforeAction(); blocking = true }.testTag("tool_time_block"),
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                ListItem(
                    headlineContent = { Text("Send to Telegram") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.Send, null) },
                    modifier = Modifier.clickable {
                        beforeAction(); onDismiss()
                        MessengerShare.launch(context, MessengerText.TELEGRAM_PACKAGE, MessengerText.of(details))
                    }.testTag("tool_telegram"),
                )
                ListItem(
                    headlineContent = { Text("Send to Signal") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.Send, null) },
                    modifier = Modifier.clickable {
                        beforeAction(); onDismiss()
                        MessengerShare.launch(context, MessengerText.SIGNAL_PACKAGE, MessengerText.of(details))
                    }.testTag("tool_signal"),
                )
                val linked = links[noteId]
                ListItem(
                    headlineContent = { Text(if (linked != null) "Copy read-only link" else "Make a read-only link") },
                    supportingContent = {
                        Text(
                            busy ?: if (linked != null) "Anyone with the link can read it; it updates when you edit"
                            else "A web page anyone can open, served from your Google Drive",
                        )
                    },
                    leadingContent = { Icon(Icons.Default.Link, null) },
                    modifier = Modifier.clickable(enabled = busy == null && !details.note.isPrivate) {
                        beforeAction()
                        if (linked != null) {
                            context.copy(ReadOnlyLinks.viewUrl(linked))
                            viewModel.emitMessage("Link copied")
                        } else {
                            withDrive("Making the link…") { token ->
                                val fresh = viewModel.repository.getNoteOnce(noteId) ?: details
                                ReadOnlyLinks.publish(context, fresh, token)
                                    .onSuccess { url -> context.copy(url); viewModel.emitMessage("Read-only link copied") }
                                    .onFailure { viewModel.emitMessage(it.message ?: "Couldn't make the link") }
                                busy = null
                            }
                        }
                    }.testTag("tool_read_only_link"),
                )
                if (linked != null) {
                    TextButton(
                        onClick = {
                            withDrive("Turning the link off…") { token ->
                                ReadOnlyLinks.unpublish(context, noteId, token)
                                    .onSuccess { viewModel.emitMessage("The link no longer works") }
                                    .onFailure { viewModel.emitMessage(it.message ?: "Couldn't turn the link off") }
                                busy = null
                            }
                        },
                        modifier = Modifier.padding(start = 48.dp),
                    ) { Text("Stop sharing the link") }
                }
                ListItem(
                    headlineContent = { Text("Export as PDF") },
                    leadingContent = { Icon(Icons.Default.PictureAsPdf, null) },
                    modifier = Modifier.clickable {
                        beforeAction()
                        scope.launch {
                            val fresh = viewModel.repository.getNoteOnce(noteId) ?: details
                            val file = PdfExport.write(context, listOf(fresh), fresh.note.title.ifBlank { "MyKeep note" })
                            onLaunch(PdfExport.shareIntent(context, file))
                        }
                    }.testTag("tool_pdf"),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )

    if (shopping) ShoppingModeDialog(noteId = noteId, viewModel = viewModel, onClose = { shopping = false })
    if (blocking) {
        TimeBlockDialog(
            onDismiss = { blocking = false },
            onPick = { start, minutes ->
                blocking = false
                val r = CalendarBlocks.block(context, details, start, minutes)
                if (r.eventId != null) viewModel.emitMessage("Added to your calendar, ${DateUtils.formatDateTime(context, start, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_WEEKDAY)}")
                else r.fallback?.let(onLaunch)
            },
        )
    }
}

/** Choose a day, start time and length for a calendar block. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimeBlockDialog(onDismiss: () -> Unit, onPick: (start: Long, minutes: Int) -> Unit, initialDay: Long? = null) {
    val today = remember { com.example.domain.WeekView.dayStart(com.example.domain.WeekView.weekStart(System.currentTimeMillis()), 0) }
    val todayStart = remember {
        Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    }
    var day by remember { mutableLongStateOf(initialDay ?: todayStart) }
    var hour by remember { mutableIntStateOf(((Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 1).coerceIn(6, 22))) }
    var minutes by remember { mutableIntStateOf(30) }
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Put on the calendar") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Day", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (0 until 7).forEach { i ->
                        val d = com.example.domain.WeekView.dayStart(todayStart, i)
                        FilterChip(
                            selected = day == d,
                            onClick = { day = d },
                            label = { Text(if (i == 0) "Today" else if (i == 1) "Tomorrow" else DateUtils.formatDateTime(context, d, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)) },
                        )
                    }
                }
                Text("Starts", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (6..22).forEach { h ->
                        FilterChip(selected = hour == h, onClick = { hour = h }, label = { Text(DateUtils.formatDateTime(context, TimeBlock.slotStart(today, h), DateUtils.FORMAT_SHOW_TIME)) })
                    }
                }
                Text("Length", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TimeBlock.DURATIONS.forEach { m ->
                        FilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text(if (m < 60) "$m min" else "${m / 60}h${if (m % 60 != 0) " ${m % 60}m" else ""}") })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(TimeBlock.slotStart(day, hour), minutes) }, modifier = Modifier.testTag("time_block_confirm")) { Text("Add to calendar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shopping mode: big tap targets, the screen stays on, and ticked items hide. */
@Composable
fun ShoppingModeDialog(noteId: String, viewModel: MyKeepViewModel, onClose: () -> Unit) {
    val details by viewModel.repository.observeNote(noteId).collectAsStateWithLifecycle(initialValue = null)
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    var showTicked by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("shopping_mode"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.systemBarsPadding()) {
                val d = details
                val items = d?.sortedChecklist.orEmpty()
                val open = items.filter { !it.isChecked }
                val ticked = items.filter { it.isChecked }
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose, modifier = Modifier.testTag("shopping_close")) { Icon(Icons.Default.Close, "Leave shopping mode") }
                    Column(Modifier.weight(1f)) {
                        Text(d?.note?.title?.ifBlank { "Shopping" } ?: "Shopping", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${open.size} left · ${ticked.size} in cart", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { showTicked = !showTicked }) { Text(if (showTicked) "Hide ticked" else "Show ticked") }
                }
                ChecklistTotalsRow(items, Modifier.padding(horizontal = 16.dp))
                LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val shown = if (showTicked) open + ticked else open
                    items(shown, key = { it.id }) { item ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (item.isChecked) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 72.dp)
                                .padding(start = (item.indentLevel * 20).dp)
                                .clickable { viewModel.toggleChecklistItem(noteId, item.id) }
                                .testTag("shopping_item"),
                        ) {
                            Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (item.isChecked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    modifier = Modifier.size(32.dp),
                                )
                                Spacer(Modifier.width(16.dp))
                                Text(
                                    item.text,
                                    fontSize = 24.sp,
                                    lineHeight = 30.sp,
                                    textDecoration = if (item.isChecked) TextDecoration.LineThrough else null,
                                )
                            }
                        }
                    }
                    if (open.isEmpty() && d != null) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                Text("All done. Everything is in the cart.", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A small colored dot for a note color key; used by the organise screens. */
@Composable
internal fun ColorDot(colorKey: String, selected: Boolean, onClick: () -> Unit) {
    val tint = com.example.ui.theme.NoteColorTint.fromKey(colorKey)
    val isDark = com.example.ui.theme.LocalIsDarkTheme.current
    Box(
        Modifier
            .size(32.dp)
            .background(tint.background(isDark), RoundedCornerShape(16.dp))
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), RoundedCornerShape(16.dp)) else Modifier)
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = "${tint.displayName} colour" }
            .testTag("color_dot_$colorKey"),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Text("✓", color = MaterialTheme.colorScheme.primary)
    }
}
