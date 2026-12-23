package com.example.ui.screens

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import com.example.ui.theme.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.remote.DriveSyncStatus
import com.example.domain.AutoSync
import com.example.domain.EditingTools
import com.example.domain.NoteSyncState
import com.example.domain.SyncConflict
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.google.drive.DriveExtras
import com.example.integrations.ReadAloudPlayer
import com.example.ui.ConflictChoice
import com.example.ui.MyKeepViewModel
import com.example.ui.components.MyKeepModalDialog
import com.example.ui.lastEditedOn
import com.example.ui.morningBriefingText
import com.example.ui.openOrCreateAgendaNote
import com.example.ui.replaceAcrossNotes
import com.example.ui.setWeeklyBackup
import com.example.ui.updateEditorPrefs
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/* Editing, privacy and reliability (backlog items 33–50): editor dialogs and the Tools screen. */

private fun shortTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/** Sync state of one note from the Drive status. */
fun noteSyncState(isDirty: Boolean, status: DriveSyncStatus): NoteSyncState = NoteSyncState.of(
    isDirty = isDirty,
    connected = status !is DriveSyncStatus.Disconnected && status !is DriveSyncStatus.SetupRequired,
    lastSyncFailed = status is DriveSyncStatus.Error,
)

fun NoteSyncState.icon(): ImageVector = when (this) {
    NoteSyncState.OFF -> Icons.Default.CloudOff
    NoteSyncState.SYNCED -> Icons.Default.CloudDone
    NoteSyncState.PENDING -> Icons.Default.CloudQueue
    NoteSyncState.FAILED -> Icons.Default.ErrorOutline
}

/** The app-wide Drive sync state as an icon: synced, syncing, waiting, offline, failed or off. */
fun AutoSync.Overview.icon(): ImageVector = when (state) {
    AutoSync.State.SYNCED -> Icons.Default.CloudDone
    AutoSync.State.SYNCING -> Icons.Default.CloudSync
    AutoSync.State.PENDING -> Icons.Default.CloudUpload
    AutoSync.State.OFFLINE, AutoSync.State.OFF -> Icons.Default.CloudOff
    AutoSync.State.FAILED, AutoSync.State.SIGN_IN -> Icons.Default.SyncProblem
}

@Composable
fun AutoSync.Overview.tint(): androidx.compose.ui.graphics.Color = when (state) {
    AutoSync.State.SYNCED -> MaterialTheme.colorScheme.secondary
    AutoSync.State.SYNCING, AutoSync.State.PENDING -> MaterialTheme.colorScheme.primary
    AutoSync.State.FAILED, AutoSync.State.SIGN_IN -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** A small cloud icon that says whether the note has reached Google Drive. */
@Composable
fun SyncStateIcon(state: NoteSyncState, modifier: Modifier = Modifier) {
    Icon(
        state.icon(),
        contentDescription = state.label,
        tint = when (state) {
            NoteSyncState.FAILED -> MaterialTheme.colorScheme.error
            NoteSyncState.SYNCED -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier.size(16.dp),
    )
}

/** Find (and replace in EDIT mode) inside the open note. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FindReplaceBar(
    query: String,
    onQueryChange: (String) -> Unit,
    replacement: String,
    onReplacementChange: (String) -> Unit,
    options: EditingTools.FindOptions,
    onOptionsChange: (EditingTools.FindOptions) -> Unit,
    matchCount: Int,
    onReplaceNext: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    editable: Boolean = true,
    activeIndex: Int = 0,
    onPrev: () -> Unit = {},
    onNext: () -> Unit = {},
) {
    val safeActive = if (matchCount > 0) activeIndex.coerceIn(0, matchCount - 1) else 0
    val countLabel = when {
        query.isEmpty() -> ""
        matchCount == 0 -> "0"
        else -> "${safeActive + 1} / $matchCount"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.fillMaxWidth().testTag("find_replace_bar"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text("Find in note") },
                    modifier = Modifier.weight(1f).testTag("find_input"),
                )
                if (countLabel.isNotEmpty()) {
                    Text(
                        countLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (matchCount == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp).testTag("find_count"),
                    )
                }
                IconButton(onClick = onPrev, enabled = matchCount > 0, modifier = Modifier.testTag("find_prev")) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match")
                }
                IconButton(onClick = onNext, enabled = matchCount > 0, modifier = Modifier.testTag("find_next")) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match")
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("find_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Close find")
                }
            }
            if (editable) {
                OutlinedTextField(
                    value = replacement,
                    onValueChange = onReplacementChange,
                    singleLine = true,
                    placeholder = { Text("Replace with") },
                    modifier = Modifier.fillMaxWidth().testTag("replace_input"),
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FilterChip(
                    selected = options.caseSensitive,
                    onClick = { onOptionsChange(options.copy(caseSensitive = !options.caseSensitive)) },
                    label = { Text("Aa") },
                    modifier = Modifier.testTag("find_case_chip"),
                )
                FilterChip(
                    selected = options.wholeWord,
                    onClick = { onOptionsChange(options.copy(wholeWord = !options.wholeWord)) },
                    label = { Text("Whole word") },
                    modifier = Modifier.testTag("find_word_chip"),
                )
                if (editable) {
                    TextButton(onClick = onReplaceNext, enabled = matchCount > 0, modifier = Modifier.testTag("replace_one")) { Text("Replace") }
                    TextButton(onClick = onReplaceAll, enabled = matchCount > 0, modifier = Modifier.testTag("replace_all")) { Text("Replace all") }
                } else if (query.isNotEmpty()) {
                    Text(
                        "Switch to EDIT to replace",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 8.dp).testTag("find_readonly_hint"),
                    )
                }
            }
        }
    }
}

/** Edits a Markdown table as a grid of cells. */
@Composable
fun TableEditorDialog(
    initial: List<List<String>>,
    isNew: Boolean,
    onSave: (List<List<String>>) -> Unit,
    onDismiss: () -> Unit,
) {
    val rows = remember { mutableStateListOf<List<String>>().apply { addAll(initial) } }
    val cols = rows.maxOfOrNull { it.size } ?: 0
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Insert table" else "Edit table") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rows.forEachIndexed { r, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            (0 until cols).forEach { c ->
                                OutlinedTextField(
                                    value = row.getOrElse(c) { "" },
                                    onValueChange = { v ->
                                        rows[r] = (0 until cols).map { i -> if (i == c) v else row.getOrElse(i) { "" } }
                                    },
                                    singleLine = true,
                                    placeholder = { Text(if (r == 0) "Heading" else "") },
                                    textStyle = if (r == 0) MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.width(120.dp).testTag("table_cell_${r}_$c"),
                                )
                            }
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(onClick = { rows.add(List(cols) { "" }) }, label = { Text("+ Row") }, modifier = Modifier.testTag("table_add_row"))
                    AssistChip(onClick = { for (i in rows.indices) rows[i] = rows[i] + "" }, label = { Text("+ Column") }, modifier = Modifier.testTag("table_add_col"))
                    AssistChip(onClick = { if (rows.size > 2) rows.removeAt(rows.lastIndex) }, label = { Text("− Row") })
                    AssistChip(onClick = { if (cols > 1) for (i in rows.indices) rows[i] = rows[i].take(cols - 1) }, label = { Text("− Column") })
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(rows.toList()) }, modifier = Modifier.testTag("table_save")) { Text(if (isNew) "Insert" else "Save") } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("table_cancel")) { Text("Cancel") } },
    )
}

/** The note's headings; tapping one jumps there. */
@Composable
fun OutlineDialog(entries: List<EditingTools.OutlineEntry>, onPick: (EditingTools.OutlineEntry) -> Unit, onDismiss: () -> Unit) {
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Outline") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("outline_list")) {
                if (entries.isEmpty()) Text("No headings yet. Start a line with # or ## to add one.")
                entries.forEach { e ->
                    Text(
                        e.text,
                        style = if (e.level <= 1) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(e) }
                            .padding(start = ((e.level - 1).coerceIn(0, 4) * 14).dp, top = 8.dp, bottom = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Banner on a note that two devices changed at the same time. */
@Composable
fun ConflictBanner(otherDevice: String, onCompare: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth().testTag("conflict_banner"),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(10.dp))
            Text(
                "Changed on this device and on $otherDevice at the same time.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCompare, modifier = Modifier.testTag("conflict_compare")) { Text("Compare") }
        }
    }
}

/** Both versions side by side; keep one, keep both, or merge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConflictDialog(
    mine: SyncConflict.Snapshot,
    other: SyncConflict.Snapshot,
    onChoose: (ConflictChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    val rows = remember(mine, other) {
        SyncConflict.sideBySide(
            SyncConflict.comparableText(mine.title, mine.body, mine.checklist),
            SyncConflict.comparableText(other.title, other.body, other.checklist),
        )
    }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Two versions") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text("This device\n${shortTime(mine.updatedAt)}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("${other.device}\n${shortTime(other.updatedAt)}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                }
                Column(Modifier.testTag("conflict_rows")) {
                    rows.forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            listOf(row.left, row.right).forEach { cell ->
                                Text(
                                    cell ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(1.dp)
                                        .background(
                                            if (row.same || cell == null) androidx.compose.ui.graphics.Color.Transparent
                                            else MaterialTheme.colorScheme.tertiaryContainer,
                                        )
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { onChoose(ConflictChoice.MINE) }, modifier = Modifier.testTag("conflict_mine")) { Text("Keep this") }
                    OutlinedButton(onClick = { onChoose(ConflictChoice.THEIRS) }, modifier = Modifier.testTag("conflict_theirs")) { Text("Use other") }
                    OutlinedButton(onClick = { onChoose(ConflictChoice.BOTH) }, modifier = Modifier.testTag("conflict_both")) { Text("Keep both") }
                    Button(onClick = { onChoose(ConflictChoice.MERGE) }, modifier = Modifier.testTag("conflict_merge")) { Text("Merge") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Later") } },
    )
}

/** Editing tools for one note: find and replace, outline, table, pin in a tag, Sheets and CSV. */
@Composable
fun NoteEditingToolsDialog(
    tags: List<TagEntity>,
    pinnedTagIds: Set<String>,
    isTextNote: Boolean,
    onFind: () -> Unit,
    onOutline: () -> Unit,
    onTable: () -> Unit,
    tableLabels: List<String>,
    onEditTable: (Int) -> Unit,
    onCodeBlock: () -> Unit,
    onTogglePinInTag: (TagEntity) -> Unit,
    onSheets: () -> Unit,
    onCsv: () -> Unit,
    onDismiss: () -> Unit,
) {
    @Composable
    fun Item(label: String, tag: String, onClick: () -> Unit) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp).testTag(tag),
        )
    }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Editing tools") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Item("Find and replace", "tools_find") { onFind() }
                if (isTextNote) {
                    Item("Outline", "tools_outline") { onOutline() }
                    Item("Insert table", "tools_table") { onTable() }
                    tableLabels.forEachIndexed { i, label -> Item("Edit table: $label", "tools_edit_table_$i") { onEditTable(i) } }
                    Item("Insert code block", "tools_code") { onCodeBlock() }
                }
                tags.forEach { t ->
                    val pinned = t.id in pinnedTagIds
                    Item(if (pinned) "Unpin from “${t.name}”" else "Pin in “${t.name}”", "tools_pin_${t.id}") { onTogglePinInTag(t) }
                }
                Item("Export to Google Sheets", "tools_sheets") { onSheets() }
                Item("Share as CSV", "tools_csv") { onCsv() }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Reads the morning briefing aloud and shows it. */
@Composable
fun MorningBriefingDialog(text: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ReadAloudPlayer(context) }
    LaunchedEffect(text) { player.start(listOf(text)) }
    DisposableEffect(Unit) { onDispose { player.shutdown() } }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Good morning") },
        text = { Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState()).testTag("briefing_text")) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { player.start(listOf(text)) }) { Text("Read again") } },
    )
}

enum class ToolsTab(val label: String) {
    RECENT("Recent"), REPLACE("Find & replace"), ACTIVITY("Activity"), TODAY("Today"), SETTINGS("Writing & privacy");

    companion object {
        fun of(key: String?): ToolsTab = entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: RECENT
    }
}

/** Recent notes, find & replace across notes, activity log, today's briefing/agenda and the settings. */
@Composable
fun ToolsScreen(
    viewModel: MyKeepViewModel,
    initialTab: String?,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(ToolsTab.of(initialTab)) }
    val notes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val home by viewModel.homeUiState.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("tools_back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text("Notes tools", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                }
                ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 12.dp) {
                    ToolsTab.entries.forEach { t ->
                        Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.label, maxLines = 1) }, modifier = Modifier.testTag("tools_tab_${t.name.lowercase()}"))
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                ToolsTab.RECENT -> RecentTab(notes, home.vaultSessionUnlocked, onOpenNote)
                ToolsTab.REPLACE -> ReplaceTab(notes, viewModel, onOpenNote)
                ToolsTab.ACTIVITY -> ActivityTab(notes, home.driveSyncStatus, onOpenNote)
                ToolsTab.TODAY -> TodayTab(viewModel, onOpenNote)
                ToolsTab.SETTINGS -> SettingsTab(viewModel)
            }
        }
    }
}

@Composable
private fun ToolsHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ToolsNoteRow(title: String, subtitle: String, testTag: String, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(testTag),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            trailing()
        }
    }
}

private fun NoteWithDetails.displayTitle(vaultOpen: Boolean): String = when {
    note.isPrivate && !vaultOpen -> "Locked note"
    else -> note.title.ifBlank { note.body.lineSequence().firstOrNull { it.isNotBlank() }?.take(60) ?: "Untitled" }
}

@Composable
private fun RecentTab(notes: List<NoteWithDetails>, vaultOpen: Boolean, onOpenNote: (String) -> Unit) {
    val recent = remember(notes) {
        EditingTools.recent(notes, 10, isTrashed = { it.note.isTrashed }, lastTouched = { maxOf(it.note.lastOpenedAt, it.note.updatedAt) })
    }
    ToolsHint("The last 10 notes you opened or changed.")
    if (recent.isEmpty()) ToolsHint("Nothing yet.")
    recent.forEach { n ->
        ToolsNoteRow(
            title = n.displayTitle(vaultOpen),
            subtitle = "Opened or edited ${shortTime(maxOf(n.note.lastOpenedAt, n.note.updatedAt))}",
            testTag = "recent_${n.note.id}",
            onClick = { onOpenNote(n.note.id) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplaceTab(notes: List<NoteWithDetails>, viewModel: MyKeepViewModel, onOpenNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var replacement by rememberSaveable { mutableStateOf("") }
    var options by remember { mutableStateOf(EditingTools.FindOptions()) }
    val searchable = remember(notes) { notes.filter { !it.note.isTrashed && !it.note.isPrivate } }
    val hits = remember(searchable, query, options) {
        if (query.isEmpty()) emptyList() else searchable.mapNotNull { n ->
            val c = EditingTools.countIn(listOf(n.note.title, n.note.body) + n.sortedChecklist.map { it.text }, query, options)
            if (c > 0) n to c else null
        }
    }
    ToolsHint("Find text in every note and replace it in one go. Locked and trashed notes are left alone; you can undo.")
    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Find") }, modifier = Modifier.fillMaxWidth().testTag("across_find"))
    OutlinedTextField(replacement, { replacement = it }, singleLine = true, label = { Text("Replace with") }, modifier = Modifier.fillMaxWidth().testTag("across_replace"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(options.caseSensitive, { options = options.copy(caseSensitive = !options.caseSensitive) }, label = { Text("Match case") })
        FilterChip(options.wholeWord, { options = options.copy(wholeWord = !options.wholeWord) }, label = { Text("Whole word") })
    }
    val total = hits.sumOf { it.second }
    Button(
        onClick = { scope.launch { viewModel.replaceAcrossNotes(query, replacement, options) } },
        enabled = total > 0,
        modifier = Modifier.testTag("across_replace_all"),
    ) { Text(if (total > 0) "Replace $total in ${hits.size} note${if (hits.size == 1) "" else "s"}" else "Replace all") }
    hits.forEach { (n, c) ->
        ToolsNoteRow(n.displayTitle(true), "$c match${if (c == 1) "" else "es"}", "across_hit_${n.note.id}", { onOpenNote(n.note.id) })
    }
}

@Composable
private fun ActivityTab(notes: List<NoteWithDetails>, status: DriveSyncStatus, onOpenNote: (String) -> Unit) {
    val rows = remember(notes) { notes.filter { !it.note.isTrashed }.sortedByDescending { it.note.updatedAt }.take(100) }
    ToolsHint("Which device last changed each note, and whether it has reached Google Drive.")
    rows.forEach { n ->
        val state = noteSyncState(n.note.isDirty, status)
        ToolsNoteRow(
            title = n.displayTitle(!n.note.isPrivate),
            subtitle = "Edited ${shortTime(n.note.updatedAt)}" + (n.lastEditedOn()?.let { " on $it" } ?: "") + " · ${state.label}",
            testTag = "activity_${n.note.id}",
            onClick = { onOpenNote(n.note.id) },
            trailing = { SyncStateIcon(state) },
        )
    }
}

@Composable
private fun TodayTab(viewModel: MyKeepViewModel, onOpenNote: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var briefing by remember { mutableStateOf<String?>(null) }
    fun openAgenda() {
        scope.launch {
            val id = viewModel.openOrCreateAgendaNote(context)
            if (id != null) onOpenNote(id) else viewModel.emitMessage("MyKeep needs calendar access to make the agenda")
        }
    }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openAgenda() else viewModel.emitMessage("Calendar access wasn't granted")
    }
    ToolsHint("Say “Hey Google, good morning briefing in MyKeep”, or add MyKeep's Good morning shortcut to your Google Assistant morning routine, to hear today's reminders and today's checklist.")
    Button(onClick = { scope.launch { briefing = viewModel.morningBriefingText() } }, modifier = Modifier.testTag("today_briefing")) { Text("Good morning briefing") }
    ToolsHint("Today's agenda: a note with today's events from your calendars, with room for notes under each one. Opening it again adds new events.")
    Button(
        onClick = { if (viewModel.hasCalendarReadPermission()) openAgenda() else calendarPermission.launch(Manifest.permission.READ_CALENDAR) },
        modifier = Modifier.testTag("today_agenda"),
    ) { Text("Today's agenda") }
    briefing?.let { MorningBriefingDialog(it, onDismiss = { briefing = null }) }
}

@Composable
private fun SettingRow(title: String, subtitle: String, checked: Boolean, testTag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(testTag))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTab(viewModel: MyKeepViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val home by viewModel.homeUiState.collectAsStateWithLifecycle()
    val prefs = home.preferences
    var folder by rememberSaveable(prefs.backupFolder) { mutableStateOf(prefs.backupFolder) }
    var backingUp by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    fun runVerify(token: String) {
        checking = true
        scope.launch {
            val r = runCatching { DriveExtras.verifyWithToken(context, token) }
            checking = false
            r.onSuccess { viewModel.emitMessage(it.message) }.onFailure { viewModel.emitMessage(it.message ?: "Couldn't check the backup") }
        }
    }
    val verifyConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = context.findHostActivity()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token.isNullOrBlank()) viewModel.emitMessage("Google Drive access wasn't granted") else runVerify(token)
    }
    fun verifyNow() {
        scope.launch {
            when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.DRIVE_FILE))) {
                is GoogleAuthResult.Token -> runVerify(auth.accessToken)
                is GoogleAuthResult.NeedsConsent -> verifyConsent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                is GoogleAuthResult.Failed -> viewModel.emitMessage(auth.message)
            }
        }
    }
    fun runBackup(token: String) {
        backingUp = true
        scope.launch {
            val removed = runCatching { DriveExtras.backupWithToken(context, token) }
            backingUp = false
            removed.onSuccess { viewModel.emitMessage("Backed up to “${prefs.backupFolder}” in Google Drive") }
                .onFailure { viewModel.emitMessage(it.message ?: "Backup failed") }
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = context.findHostActivity()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token.isNullOrBlank()) viewModel.emitMessage("Google Drive access wasn't granted") else runBackup(token)
    }
    fun backupNow() {
        scope.launch {
            when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.DRIVE_FILE))) {
                is GoogleAuthResult.Token -> runBackup(auth.accessToken)
                is GoogleAuthResult.NeedsConsent -> consent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                is GoogleAuthResult.Failed -> viewModel.emitMessage(auth.message)
            }
        }
    }

    Text("Appearance & note text", style = MaterialTheme.typography.titleMedium)
    com.example.ui.components.NoteTypographySettingsSection(
        fontScale = prefs.noteFontScale,
        fontWeight = prefs.noteFontWeight,
        onScaleChange = { viewModel.updateEditorPrefs(noteFontScale = it) },
        onWeightChange = { viewModel.updateEditorPrefs(noteFontWeight = it) },
    )
    HorizontalDivider()
    Text("Writing", style = MaterialTheme.typography.titleMedium)
    SettingRow("Spell check", "Underline misspelt words and suggest fixes", prefs.spellCheck, "setting_spell_check") { viewModel.updateEditorPrefs(spellCheck = it) }
    SettingRow("Auto-capitalise", "Start each sentence with a capital letter", prefs.autoCapitalize, "setting_auto_capitalize") { viewModel.updateEditorPrefs(autoCapitalize = it) }
    HorizontalDivider()
    Text("Privacy", style = MaterialTheme.typography.titleMedium)
    SettingRow("Hide note previews", "Cards show only titles, for using MyKeep in public", prefs.hidePreviews, "setting_hide_previews") { viewModel.updateEditorPrefs(hidePreviews = it) }
    Text("Auto-lock the vault and password notes after", style = MaterialTheme.typography.bodyLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0, 1, 2, 5, 15, 30).forEach { m ->
            FilterChip(
                selected = prefs.autoLockMinutes == m,
                onClick = { viewModel.updateEditorPrefs(autoLockMinutes = m) },
                label = { Text(if (m == 0) "Never" else "$m min") },
                modifier = Modifier.testTag("autolock_$m"),
            )
        }
    }
    ToolsHint("Counts time without touching the app, including time it's in the background.")
    HorizontalDivider()
    Text("Weekly backup to Google Drive", style = MaterialTheme.typography.titleMedium)
    SettingRow("Back up every week", "A JSON copy of all notes; the newest ${com.example.domain.BackupSchedule.KEEP} are kept", prefs.backupWeekly, "setting_backup_weekly") {
        viewModel.setWeeklyBackup(context, it, folder)
    }
    OutlinedTextField(
        value = folder,
        onValueChange = { folder = it },
        singleLine = true,
        label = { Text("Drive folder") },
        modifier = Modifier.fillMaxWidth().testTag("backup_folder"),
        trailingIcon = {
            if (folder != prefs.backupFolder && folder.isNotBlank()) TextButton(onClick = { viewModel.setWeeklyBackup(context, prefs.backupWeekly, folder) }) { Text("Save") }
        },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = ::backupNow, enabled = !backingUp, modifier = Modifier.testTag("backup_now")) { Text(if (backingUp) "Backing up…" else "Back up now") }
        Spacer(Modifier.width(12.dp))
        Text(
            when {
                prefs.lastBackupError.isNotBlank() -> "Last try failed: ${prefs.lastBackupError}"
                prefs.lastBackupAt > 0 -> "Last backup ${shortTime(prefs.lastBackupAt)}"
                else -> "No backup yet"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (prefs.lastBackupError.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
    Text("Backup health check", style = MaterialTheme.typography.titleSmall)
    ToolsHint("Once a month MyKeep downloads the newest backup and test-restores it, without changing your notes, to make sure it could really bring them back.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = ::verifyNow, enabled = !checking && prefs.lastBackupAt > 0, modifier = Modifier.testTag("backup_verify")) {
            Text(if (checking) "Checking…" else "Check backup")
        }
        Spacer(Modifier.width(12.dp))
        Text(
            if (prefs.lastBackupVerifiedAt > 0) "Last verified ${shortTime(prefs.lastBackupVerifiedAt)}: ${prefs.lastBackupVerifyMessage}" else "Not verified yet",
            style = MaterialTheme.typography.bodySmall,
            color = if (prefs.lastBackupVerifiedAt > 0 && !prefs.lastBackupVerifyOk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag("backup_verify_status"),
        )
    }
    Spacer(Modifier.height(24.dp))
}
