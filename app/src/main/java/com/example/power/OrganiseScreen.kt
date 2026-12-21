package com.example.power

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.example.ui.theme.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.domain.ColorRule
import com.example.domain.Kanban
import com.example.domain.PackingList
import com.example.domain.SmartFolder
import com.example.domain.StorageCleanup
import com.example.domain.WeekView
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.ui.MyKeepViewModel
import com.example.ui.theme.NoteColorTint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class OrganiseTab(val label: String) {
    FOLDERS("Smart folders"), BOARD("Board"), WEEK("Week"), PACK("Packing"), CAPTURE("Capture"), CLEANUP("Clean up"), COLORS("Color rules");

    companion object { fun of(name: String?) = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: FOLDERS }
}

private fun titleOf(d: NoteWithDetails) =
    d.note.title.ifBlank { d.sortedChecklist.firstOrNull()?.text ?: d.note.body.lineSequence().firstOrNull().orEmpty() }.ifBlank { "Untitled" }

/** Organise & lists: smart folders, the Kanban board, the week view, packing lists, capture, clean up and color rules. */
@Composable
fun OrganiseScreen(
    viewModel: MyKeepViewModel,
    initialTab: String?,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    onLaunch: (android.content.Intent) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(OrganiseTab.of(initialTab)) }
    val notes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val tags by viewModel.repository.allTagsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("organise_back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text("Organise & lists", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                }
                PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 12.dp) {
                    OrganiseTab.entries.forEach { t ->
                        Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.label, maxLines = 1) }, modifier = Modifier.testTag("organise_tab_${t.name.lowercase()}"))
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).navigationBarsPadding()) {
            when (tab) {
                OrganiseTab.FOLDERS -> SmartFoldersTab(notes, tags, onOpenNote)
                OrganiseTab.BOARD -> KanbanTab(notes, viewModel, onOpenNote)
                OrganiseTab.WEEK -> WeekTab(notes, onOpenNote, viewModel, onLaunch)
                OrganiseTab.PACK -> PackingTab(viewModel, onOpenNote)
                OrganiseTab.CAPTURE -> CaptureTab(notes, viewModel, onOpenNote)
                OrganiseTab.CLEANUP -> CleanupTab(notes, tags, viewModel, onLaunch)
                OrganiseTab.COLORS -> ColorRulesTab(tags)
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun NoteRow(d: NoteWithDetails, subtitle: String? = null, onOpen: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titleOf(d), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

// ------------------------------------------------------------------ Smart folders
@Composable
private fun SmartFoldersTab(notes: List<NoteWithDetails>, tags: List<TagEntity>, onOpenNote: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { PowerPrefs.get(context) }
    val folders by prefs.smartFolders.collectAsState()
    var editing by remember { mutableStateOf<SmartFolder?>(null) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val tagNames = remember(tags) { tags.associate { it.id to it.name } }
    val closure = remember(tags) { { id: String -> NotesRepository.collectDescendantTagIds(id, tags) + id } }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Hint("A smart folder is a saved rule, like \"tag Bills and has a reminder\". It fills itself as notes match.")
        }
        items(folders, key = { it.id }) { f ->
            val matches = remember(f, notes, tags) { notes.filter { f.matches(it, closure) } }
            Surface(shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("smart_folder")) {
                Column(Modifier.padding(12.dp)) {
                    Row(Modifier.fillMaxWidth().clickable { open = if (open == f.id) null else f.id }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${f.name} (${matches.size})", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(f.describe { tagNames[it] ?: "?" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { editing = f }) { Icon(Icons.Default.Edit, "Edit ${f.name}") }
                        IconButton(onClick = { prefs.saveFolders(folders - f) }) { Icon(Icons.Default.Delete, "Delete ${f.name}") }
                    }
                    if (open == f.id) {
                        HorizontalDivider()
                        if (matches.isEmpty()) Hint("No notes match yet.")
                        matches.forEach { d -> NoteRow(d, onOpen = { onOpenNote(d.note.id) }) }
                    }
                }
            }
        }
        item {
            Button(onClick = { editing = SmartFolder(name = "") }, modifier = Modifier.testTag("new_smart_folder")) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("New smart folder")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    editing?.let { f ->
        SmartFolderDialog(f, tags, onDismiss = { editing = null }) { saved ->
            prefs.saveFolders(if (folders.any { it.id == saved.id }) folders.map { if (it.id == saved.id) saved else it } else folders + saved)
            editing = null
            open = saved.id
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartFolderDialog(initial: SmartFolder, tags: List<TagEntity>, onDismiss: () -> Unit, onSave: (SmartFolder) -> Unit) {
    var f by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isBlank()) "New smart folder" else "Edit smart folder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(f.name, { f = f.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("folder_name"))
                OutlinedTextField(f.text, { f = f.copy(text = it) }, label = { Text("Mentions these words (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (tags.isNotEmpty()) {
                    Text("Has every tag", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        tags.sortedBy { it.name.lowercase() }.forEach { t ->
                            FilterChip(selected = t.id in f.tagIds, onClick = { f = f.copy(tagIds = if (t.id in f.tagIds) f.tagIds - t.id else f.tagIds + t.id) }, label = { Text(t.name) })
                        }
                    }
                }
                Text("Only notes that", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(f.hasReminder, { f = f.copy(hasReminder = !f.hasReminder) }, label = { Text("Have a reminder") })
                    FilterChip(f.hasOpenItems, { f = f.copy(hasOpenItems = !f.hasOpenItems) }, label = { Text("Have open items") })
                    FilterChip(f.hasImages, { f = f.copy(hasImages = !f.hasImages) }, label = { Text("Have images") })
                    FilterChip(f.pinnedOnly, { f = f.copy(pinnedOnly = !f.pinnedOnly) }, label = { Text("Are pinned") })
                    FilterChip(f.noteType == NoteType.CHECKLIST, { f = f.copy(noteType = if (f.noteType == NoteType.CHECKLIST) null else NoteType.CHECKLIST) }, label = { Text("Are checklists") })
                    FilterChip(f.withinDays == 7, { f = f.copy(withinDays = if (f.withinDays == 7) 0 else 7) }, label = { Text("Changed this week") })
                    FilterChip(f.withinDays == 30, { f = f.copy(withinDays = if (f.withinDays == 30) 0 else 30) }, label = { Text("Changed in 30 days") })
                }
                Text("Color", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(f.colorKey == null, { f = f.copy(colorKey = null) }, label = { Text("Any") })
                    NoteColorTint.entries.forEach { c -> ColorDot(c.key, f.colorKey == c.key) { f = f.copy(colorKey = c.key) } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(f.copy(name = f.name.trim())) }, enabled = f.name.isNotBlank(), modifier = Modifier.testTag("folder_save")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ------------------------------------------------------------------ Kanban
private const val NOTE_MIME = "text/x-mykeep-note"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KanbanTab(notes: List<NoteWithDetails>, viewModel: MyKeepViewModel, onOpenNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val lists = remember(notes) {
        notes.filter { !it.note.isTrashed && !it.note.isArchived && !it.note.isPrivate && (it.note.noteType == NoteType.CHECKLIST || it.checklistItems.isNotEmpty()) }
    }
    fun move(id: String, target: Kanban.Column) {
        scope.launch {
            val d = viewModel.repository.getNoteOnce(id) ?: return@launch
            val items = d.sortedChecklist
            val next = Kanban.moveTo(items.map { it.isChecked }, target)
            viewModel.repository.saveNoteEdits(d.note, items.mapIndexed { i, it -> it.copy(isChecked = next[i]) }, recordVersion = true, versionLabel = "Moved to ${target.label}")
        }
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            "Checklist notes by progress. Long-press a card and drag it to another column, or use its menu. Done ticks every item; To do unticks them.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Kanban.Column.entries.forEach { col ->
                val inCol = lists.filter { Kanban.columnOf(it.sortedChecklist.map { c -> c.isChecked }, it.note.doneAt) == col }
                var hovering by remember { mutableStateOf(false) }
                val target = remember(col) {
                    object : DragAndDropTarget {
                        override fun onDrop(event: DragAndDropEvent): Boolean {
                            hovering = false
                            val id = event.toAndroidDragEvent().clipData?.getItemAt(0)?.text?.toString() ?: return false
                            move(id, col)
                            return true
                        }
                        override fun onEntered(event: DragAndDropEvent) { hovering = true }
                        override fun onExited(event: DragAndDropEvent) { hovering = false }
                        override fun onEnded(event: DragAndDropEvent) { hovering = false }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (hovering) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .width(280.dp)
                        .fillMaxSize()
                        .padding(bottom = 8.dp)
                        .dragAndDropTarget(shouldStartDragAndDrop = { e -> e.mimeTypes().contains(ClipDescription.MIMETYPE_TEXT_PLAIN) }, target = target)
                        .testTag("kanban_${col.name.lowercase()}"),
                ) {
                    LazyColumn(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Text("${col.label} · ${inCol.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(4.dp)) }
                        items(inCol, key = { it.note.id }) { d ->
                            val done = d.checklistItems.count { it.isChecked }
                            val total = d.checklistItems.size
                            var menu by remember { mutableStateOf(false) }
                            val tint = NoteColorTint.fromKey(d.note.colorKey)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tint.background(com.example.ui.theme.LocalIsDarkTheme.current),
                                border = BorderStroke(1.dp, tint.border(com.example.ui.theme.LocalIsDarkTheme.current)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .dragAndDropSource { _ -> DragAndDropTransferData(ClipData.newPlainText(NOTE_MIME, d.note.id)) }
                                    .clickable { onOpenNote(d.note.id) }
                                    .testTag("kanban_card"),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(titleOf(d), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Box {
                                            IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.MoreVert, "Move ${titleOf(d)}") }
                                            DropdownMenu(menu, { menu = false }) {
                                                Kanban.Column.entries.filter { it != col }.forEach { c ->
                                                    DropdownMenuItem(text = { Text("Move to ${c.label}") }, onClick = { menu = false; move(d.note.id, c) })
                                                }
                                            }
                                        }
                                    }
                                    LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                                    Text("$done of $total", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Week view and time-blocking
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WeekTab(notes: List<NoteWithDetails>, onOpenNote: (String) -> Unit, viewModel: MyKeepViewModel, onLaunch: (android.content.Intent) -> Unit) {
    val context = LocalContext.current
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val start = remember(offset) { WeekView.weekStart(System.currentTimeMillis(), offset) }
    val entries = remember(notes, start) { WeekView.entries(notes, start) }
    var blockNote by remember { mutableStateOf<NoteWithDetails?>(null) }
    var blockDay by remember { mutableStateOf<Long?>(null) }
    val toPlan = remember(notes) {
        notes.filter { !it.note.isTrashed && !it.note.isArchived && !it.note.isPrivate && it.note.reminderTimeMillis == null &&
            (it.checklistItems.any { c -> !c.isChecked } || it.note.isPinned) }.take(30)
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { offset-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous week") }
                Text(
                    if (offset == 0) "This week" else DateUtils.formatDateRange(context, start, WeekView.dayStart(start, 7) - 1, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                )
                if (offset != 0) TextButton(onClick = { offset = 0 }) { Text("Today") }
                IconButton(onClick = { offset++ }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next week") }
            }
            Hint("Reminders and checklist items with a date (\"pay rent friday\"). Drag a note from \"Plan your week\" onto a day, or tap its calendar button, to block time for it in Google Calendar.")
        }
        (0 until 7).forEach { day ->
            val dayStart = WeekView.dayStart(start, day)
            val dayEntries = entries.filter { it.at >= dayStart && it.at < WeekView.dayStart(start, day + 1) }
            item(key = "day$day") {
                var hovering by remember { mutableStateOf(false) }
                val target = remember(dayStart) {
                    object : DragAndDropTarget {
                        override fun onDrop(event: DragAndDropEvent): Boolean {
                            hovering = false
                            val id = event.toAndroidDragEvent().clipData?.getItemAt(0)?.text?.toString() ?: return false
                            blockNote = notes.firstOrNull { it.note.id == id } ?: return false
                            blockDay = dayStart
                            return true
                        }
                        override fun onEntered(event: DragAndDropEvent) { hovering = true }
                        override fun onExited(event: DragAndDropEvent) { hovering = false }
                        override fun onEnded(event: DragAndDropEvent) { hovering = false }
                    }
                }
                val isToday = DateUtils.isToday(dayStart)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (hovering) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(if (isToday) 2.dp else 1.dp, if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .dragAndDropTarget(shouldStartDragAndDrop = { e -> e.mimeTypes().contains(ClipDescription.MIMETYPE_TEXT_PLAIN) }, target = target)
                        .testTag("week_day"),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(DateUtils.formatDateTime(context, dayStart, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH), style = MaterialTheme.typography.titleSmall)
                        if (dayEntries.isEmpty()) Text("Nothing planned", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        dayEntries.forEach { e ->
                            Row(Modifier.fillMaxWidth().clickable { onOpenNote(e.noteId) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(DateUtils.formatDateTime(context, e.at, DateUtils.FORMAT_SHOW_TIME), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(72.dp))
                                Text(
                                    (if (e.kind == "ITEM") (if (e.checked) "☑ " else "☐ ") else "⏰ ") + e.text + (if (e.kind == "ITEM") " · ${e.noteTitle}" else ""),
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            Text("Plan your week", style = MaterialTheme.typography.titleMedium)
            Hint("Open lists and pinned notes without a reminder.")
        }
        items(toPlan, key = { "plan" + it.note.id }) { d ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth().dragAndDropSource { _ -> DragAndDropTransferData(ClipData.newPlainText(NOTE_MIME, d.note.id)) }.testTag("plan_note"),
            ) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(titleOf(d), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clickable { onOpenNote(d.note.id) }.padding(vertical = 12.dp))
                    IconButton(onClick = { blockNote = d; blockDay = null }) { Icon(Icons.Default.CalendarMonth, "Put ${titleOf(d)} on the calendar") }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
    blockNote?.let { d ->
        TimeBlockDialog(
            initialDay = blockDay,
            onDismiss = { blockNote = null },
            onPick = { s, minutes ->
                blockNote = null
                val r = CalendarBlocks.block(context, d, s, minutes)
                if (r.eventId != null) viewModel.emitMessage("Added \"${titleOf(d)}\" to your calendar")
                else r.fallback?.let(onLaunch)
            },
        )
    }
}

// ------------------------------------------------------------------ Packing lists
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackingTab(viewModel: MyKeepViewModel, onOpenNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var days by rememberSaveable { mutableIntStateOf(4) }
    var place by rememberSaveable { mutableStateOf("") }
    val weather = remember { mutableStateListOf(PackingList.Weather.MILD) }
    val activities = remember { mutableStateListOf<PackingList.Activity>() }
    val preview = remember(days, weather.toList(), activities.toList()) { PackingList.generate(days, weather.toSet(), activities.toSet()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("Trip length and weather fill in a starter checklist, grouped by section. Edit it like any list.")
        OutlinedTextField(place, { place = it }, label = { Text("Where to (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Days", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = { if (days > 1) days-- }) { Text("−") }
            Text("$days", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp).testTag("packing_days"))
            OutlinedButton(onClick = { if (days < 60) days++ }) { Text("+") }
        }
        Text("Weather", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PackingList.Weather.entries.forEach { w -> FilterChip(w in weather, { if (w in weather) weather.remove(w) else weather.add(w) }, label = { Text(w.label) }) }
        }
        Text("Plans", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PackingList.Activity.entries.forEach { a -> FilterChip(a in activities, { if (a in activities) activities.remove(a) else activities.add(a) }, label = { Text(a.label) }) }
        }
        Button(
            onClick = {
                scope.launch {
                    val items = preview.groupBy { it.section }.flatMap { (section, list) ->
                        listOf(ChecklistSnapshotItem(section, false, 0)) + list.map { ChecklistSnapshotItem(it.text, false, 1) }
                    }
                    val id = viewModel.createNewNote(title = PackingList.title(days, place), noteType = NoteType.CHECKLIST, checklistItems = items)
                    viewModel.emitMessage("Packing list ready: ${preview.size} items")
                    onOpenNote(id)
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("packing_create"),
        ) { Text("Create packing list (${preview.size} items)") }
        preview.groupBy { it.section }.forEach { (section, list) ->
            Text(section, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(list.joinToString(" · ") { it.text }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ------------------------------------------------------------------ Capture: screenshots, quick add, Gmail label
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureTab(notes: List<NoteWithDetails>, viewModel: MyKeepViewModel, onOpenNote: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PowerPrefs.get(context) }
    val inboxOn by prefs.screenshotInbox.collectAsState()
    val quickAdd by prefs.quickAddNoteId.collectAsState()
    val label by prefs.gmailLabel.collectAsState()
    var shots by remember { mutableStateOf<List<ScreenshotInbox.Shot>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    var gmailBusy by remember { mutableStateOf(false) }
    var labelDraft by remember(label) { mutableStateOf(label) }

    LaunchedEffect(inboxOn, refresh) {
        shots = if (inboxOn) withContext(Dispatchers.IO) { ScreenshotInbox.newShots(context, prefs.screenshotsSeenUntil()) } else emptyList()
    }
    val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { prefs.setScreenshotInbox(true); refresh++ } else viewModel.emitMessage("MyKeep needs access to your photos to find new screenshots")
    }
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { scope.launch { QuickAddNotification.show(context) } }

    var gmailRetry by remember { mutableStateOf(false) }
    fun importGmail(token: String) {
        scope.launch {
            val r = runCatching { GmailLabelSync.run(context, token, label) }
            gmailBusy = false
            r.onSuccess { o ->
                viewModel.emitMessage(
                    when {
                        !o.labelFound -> "No Gmail label called \"$label\" yet. Create it in Gmail and label an email."
                        o.imported == 0 -> "No new emails with the \"$label\" label"
                        else -> "Imported ${o.imported} email${if (o.imported == 1) "" else "s"} as notes"
                    },
                )
            }.onFailure { viewModel.emitMessage(it.message ?: "Couldn't read Gmail") }
        }
    }
    val gmailConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
        val token = activity?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token != null) importGmail(token) else gmailBusy = false
        gmailRetry = false
    }

    val lists = remember(notes) { notes.filter { !it.note.isTrashed && !it.note.isArchived && !it.note.isPrivate && it.note.noteType == NoteType.CHECKLIST } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard("Screenshot inbox (phone only)") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Offer new screenshots as notes, with their text read", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = inboxOn,
                    onCheckedChange = { on ->
                        if (!on) prefs.setScreenshotInbox(false)
                        else if (ScreenshotInbox.hasPermission(context)) { prefs.setScreenshotInbox(true); refresh++ }
                        else mediaPermission.launch(ScreenshotInbox.permission)
                    },
                    modifier = Modifier.testTag("screenshot_inbox_switch"),
                )
            }
            if (inboxOn) {
                if (shots.isEmpty()) Hint("No new screenshots since you last looked.")
                shots.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        AsyncImage(model = s.uri, contentDescription = s.name, modifier = Modifier.size(56.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(DateUtils.getRelativeTimeSpanString(s.takenAt).toString(), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            scope.launch {
                                val id = viewModel.captureTextFromPhoto(s.uri)
                                shots = shots - s
                                if (shots.isEmpty()) prefs.setScreenshotsSeenUntil(System.currentTimeMillis())
                                onOpenNote(id)
                            }
                        }) { Text("Save") }
                    }
                }
                if (shots.isNotEmpty()) {
                    TextButton(onClick = { prefs.setScreenshotsSeenUntil(System.currentTimeMillis()); shots = emptyList() }) { Text("Skip all") }
                }
            }
        }

        SectionCard("Quick add from a notification (phone only)") {
            Hint("A pinned notification with a reply box. Type \"milk, eggs\" there and the items land straight in the list you pick.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(quickAdd == null, { prefs.setQuickAdd(null); QuickAddNotification.hide(context) }, label = { Text("Off") })
                lists.take(20).forEach { d ->
                    FilterChip(
                        quickAdd == d.note.id,
                        {
                            prefs.setQuickAdd(d.note.id)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else scope.launch { QuickAddNotification.show(context) }
                        },
                        label = { Text(titleOf(d), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            if (lists.isEmpty()) Hint("Make a checklist first, then pick it here.")
        }

        SectionCard("Email to notes through a Gmail label") {
            Hint("In Gmail, put the label below on an email (or set a filter to do it). MyKeep turns each labelled email into a note, with a link back to the email. It checks when you open the app; already-imported emails are skipped.")
            OutlinedTextField(labelDraft, { labelDraft = it }, label = { Text("Gmail label") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("gmail_label"))
            Button(
                enabled = !gmailBusy,
                onClick = {
                    prefs.setGmailLabel(labelDraft)
                    gmailBusy = true
                    scope.launch {
                        when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.GMAIL_READONLY))) {
                            is GoogleAuthResult.Token -> importGmail(auth.accessToken)
                            is GoogleAuthResult.NeedsConsent -> { gmailRetry = true; gmailConsent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build()) }
                            is GoogleAuthResult.Failed -> { gmailBusy = false; viewModel.emitMessage(auth.message) }
                        }
                    }
                },
                modifier = Modifier.testTag("gmail_import"),
            ) { Text(if (gmailBusy) "Checking Gmail…" else "Import labelled emails now") }
            val last = prefs.gmailLastImport()
            if (last > 0) Hint("Last checked ${DateUtils.getRelativeTimeSpanString(last)}")
        }
    }
}

// ------------------------------------------------------------------ Clean up: trash, storage, PDF
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CleanupTab(notes: List<NoteWithDetails>, tags: List<TagEntity>, viewModel: MyKeepViewModel, onLaunch: (android.content.Intent) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PowerPrefs.get(context) }
    val days by prefs.trashDays.collectAsState()
    var scan by remember { mutableStateOf<List<StorageScan.Item>?>(null) }
    var pdfTag by remember { mutableStateOf<String?>(null) }
    val zipLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    val all = viewModel.repository.getAllNotesOnce()
                    context.contentResolver.openOutputStream(uri)?.use { com.example.connect.export.MarkdownZipExport.write(all, tags, it) }
                        ?: error("Couldn't write the file")
                }
            }
            r.onSuccess {
                viewModel.emitMessage("Saved ${it.notes} note${if (it.notes == 1) "" else "s"} and ${it.attachments} attachment${if (it.attachments == 1) "" else "s"}" +
                    if (it.skippedPrivate > 0) ". ${it.skippedPrivate} locked note${if (it.skippedPrivate == 1) " was" else "s were"} left out." else "")
            }.onFailure { viewModel.emitMessage(it.message ?: "Export failed") }
        }
    }
    val trashed = notes.count { it.note.isTrashed }
    val warned = remember(notes) { prefs.trashWarned().keys.count { id -> notes.any { it.note.id == id && it.note.isTrashed } } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard("Empty the trash automatically") {
            Hint("Notes left in Trash are deleted for good after this many days. You get a heads-up the day before, and nothing is deleted until a day after the heads-up.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Never", 7 to "7 days", 30 to "30 days", 60 to "60 days").forEach { (d, l) ->
                    FilterChip(days == d, { prefs.setTrashDays(d) }, label = { Text(l) }, modifier = Modifier.testTag("trash_days_$d"))
                }
            }
            Hint("$trashed note${if (trashed == 1) "" else "s"} in Trash" + if (warned > 0) ", $warned due to be deleted after the heads-up" else "")
        }

        SectionCard("Storage cleanup") {
            Hint("Find the biggest images, sketches and recordings. Compress shrinks a photo to 1600 pixels; Remove deletes the attachment.")
            Button(onClick = { scope.launch { scan = withContext(Dispatchers.IO) { StorageScan.scan(notes) } } }, modifier = Modifier.testTag("storage_scan")) { Text(if (scan == null) "Find big files" else "Scan again") }
            scan?.let { list ->
                val total = list.sumOf { it.bytes }
                Hint("${list.size} attachment${if (list.size == 1) "" else "s"}, ${StorageCleanup.humanBytes(total)} in all")
                list.take(25).forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("${StorageCleanup.humanBytes(item.bytes)} · ${item.attachment.type.lowercase().replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.bodyMedium)
                            Text(item.noteTitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (item.attachment.type == com.example.data.local.AttachmentType.IMAGE && item.bytes > StorageCleanup.COMPRESS_OVER) {
                            TextButton(onClick = {
                                scope.launch {
                                    val saved = StorageScan.compress(context, viewModel.repository, item)
                                    viewModel.emitMessage(if (saved > 0) "Saved ${StorageCleanup.humanBytes(saved)}" else "That image is already small")
                                    scan = StorageScan.scan(viewModel.repository.getAllNotesOnce())
                                }
                            }) { Text("Compress") }
                        }
                        TextButton(onClick = {
                            scope.launch {
                                StorageScan.remove(viewModel.repository, item)
                                viewModel.emitMessage("Removed ${StorageCleanup.humanBytes(item.bytes)}")
                                scan = (scan ?: emptyList()) - item
                            }
                        }) { Text("Remove") }
                    }
                }
            }
        }

        SectionCard("Export everything as Markdown") {
            Hint("Every note as a Markdown file, with its images, drawings, recordings and videos in an attachments folder, in one .zip. Plain files any app can open, so your notes outlive MyKeep. Locked notes are left out.")
            Button(onClick = { zipLauncher.launch("MyKeep notes.zip") }, modifier = Modifier.testTag("markdown_zip_export")) { Text("Save Markdown .zip") }
        }

        SectionCard("Export to PDF") {
            Hint("One printable file of all your notes, or of one tag. Locked and sensitive notes are left out.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(pdfTag == null, { pdfTag = null }, label = { Text("All notes") })
                tags.sortedBy { it.name.lowercase() }.take(30).forEach { t -> FilterChip(pdfTag == t.id, { pdfTag = t.id }, label = { Text(t.name) }) }
            }
            Button(
                onClick = {
                    scope.launch {
                        val ids = pdfTag?.let { NotesRepository.collectDescendantTagIds(it, tags) + it }
                        val chosen = notes.filter { d ->
                            !d.note.isTrashed && !d.note.isPrivate && (ids == null || d.tags.any { it.id in ids })
                        }.sortedByDescending { it.note.updatedAt }
                        if (chosen.isEmpty()) { viewModel.emitMessage("No notes to export"); return@launch }
                        val title = pdfTag?.let { id -> "MyKeep · " + (tags.firstOrNull { it.id == id }?.name ?: "Tag") } ?: "MyKeep · All notes"
                        val file = withContext(Dispatchers.IO) { PdfExport.write(context, chosen, title) }
                        onLaunch(PdfExport.shareIntent(context, file))
                    }
                },
                modifier = Modifier.testTag("pdf_export"),
            ) { Text("Make PDF") }
        }
    }
}

// ------------------------------------------------------------------ Color rules
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorRulesTab(tags: List<TagEntity>) {
    val context = LocalContext.current
    val prefs = remember { PowerPrefs.get(context) }
    val rules by prefs.colorRules.collectAsState()
    var kind by remember { mutableStateOf(ColorRule.TEXT) }
    var value by remember { mutableStateOf("") }
    var color by remember { mutableStateOf("CORAL") }
    val tagNames = remember(tags) { tags.associate { it.id to it.name } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Hint("Notes left in the default color show the color of the first rule they match. A color you pick by hand always wins.")
        rules.forEachIndexed { i, r ->
            Surface(shape = RoundedCornerShape(12.dp), color = NoteColorTint.fromKey(r.colorKey).background(com.example.ui.theme.LocalIsDarkTheme.current), modifier = Modifier.fillMaxWidth().testTag("color_rule")) {
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${i + 1}. " + when (r.kind) {
                            ColorRule.TAG -> "Tagged ${tagNames[r.value] ?: "?"}"
                            ColorRule.MENTION -> "Mentions @${r.value.removePrefix("@")}"
                            else -> "Says \"${r.value}\""
                        } + " → " + NoteColorTint.fromKey(r.colorKey).displayName,
                        modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                    )
                    IconButton(onClick = { prefs.saveRules(rules - r) }) { Icon(Icons.Default.Delete, "Delete rule") }
                }
            }
        }
        SectionCard("New rule") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(kind == ColorRule.TEXT, { kind = ColorRule.TEXT; value = "" }, label = { Text("Word or phrase") })
                FilterChip(kind == ColorRule.MENTION, { kind = ColorRule.MENTION; value = "" }, label = { Text("@person") })
                if (tags.isNotEmpty()) FilterChip(kind == ColorRule.TAG, { kind = ColorRule.TAG; value = "" }, label = { Text("Tag") })
            }
            if (kind == ColorRule.TAG) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tags.sortedBy { it.name.lowercase() }.forEach { t -> FilterChip(value == t.id, { value = t.id }, label = { Text(t.name) }) }
                }
            } else {
                OutlinedTextField(
                    value, { value = it },
                    label = { Text(if (kind == ColorRule.MENTION) "Name, e.g. Shehnaz" else "Word, e.g. urgent") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("color_rule_value"),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NoteColorTint.entries.filter { it.key != "DEFAULT" }.forEach { c -> ColorDot(c.key, color == c.key) { color = c.key } }
            }
            Button(
                enabled = value.isNotBlank(),
                onClick = { prefs.saveRules(rules + ColorRule(kind = kind, value = value.trim(), colorKey = color)); value = "" },
                modifier = Modifier.testTag("color_rule_add"),
            ) { Text("Add rule") }
        }
    }
}
