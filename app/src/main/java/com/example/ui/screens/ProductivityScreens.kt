package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.ProductivityTools
import com.example.ui.components.FormMaxWidth
import com.example.ui.theme.MonoText

// =============================================================================
// 1. All Open Tasks Inbox Screen
// =============================================================================

@Composable
fun OpenTasksScreen(
    notes: List<NoteWithDetails>,
    tags: List<TagEntity>,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    onTickTask: (ProductivityTools.OpenTask) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedTagId by rememberSaveable { mutableStateOf<String?>(null) }

    val allTasks = remember(notes) { ProductivityTools.extractOpenTasks(notes) }
    val activeTagIds = remember(allTasks) { allTasks.flatMap { it.tagIds }.toSet() }
    val filterTags = remember(tags, activeTagIds) { tags.filter { it.id in activeTagIds }.sortedBy { it.name.lowercase() } }
    val tagScope = remember(selectedTagId, tags) {
        val root = selectedTagId ?: return@remember null
        val ids = mutableSetOf<String>()
        fun collect(id: String) {
            if (ids.add(id)) tags.filter { it.parentId == id }.forEach { collect(it.id) }
        }
        collect(root)
        ids
    }
    val visibleTasks = remember(allTasks, query, tagScope) {
        ProductivityTools.filterOpenTasks(allTasks, query, tagScope)
    }
    val groups = remember(visibleTasks) { ProductivityTools.groupTasksByNote(visibleTasks) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("open_tasks_screen"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("open_tasks_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Open tasks", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (visibleTasks.isEmpty()) "All caught up"
                    else "${visibleTasks.size} open task${if (visibleTasks.size == 1) "" else "s"} across ${groups.size} note${if (groups.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("open_tasks_count"),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Filter open tasks…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("open_tasks_search"),
            )
        }

        if (filterTags.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .testTag("open_tasks_tag_bar"),
            ) {
                item(key = "all") {
                    FilterChip(
                        selected = selectedTagId == null,
                        onClick = { selectedTagId = null },
                        label = { Text("All (${allTasks.size})") },
                        modifier = Modifier.testTag("open_tasks_tag_all"),
                    )
                }
                items(filterTags, key = { it.id }) { tag ->
                    FilterChip(
                        selected = selectedTagId == tag.id,
                        onClick = { selectedTagId = if (selectedTagId == tag.id) null else tag.id },
                        label = { Text(tag.name) },
                        modifier = Modifier.testTag("open_tasks_tag_${tag.id}"),
                    )
                }
            }
        }

        if (groups.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Default.CheckCircleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        if (allTasks.isEmpty()) "No open tasks" else "No matching tasks",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("open_tasks_empty"),
                    )
                    Text(
                        if (allTasks.isEmpty()) "Unticked items from your checklists and Markdown notes appear here."
                        else "Try clearing your search or picking another tag.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .navigationBarsPadding()
                    .testTag("open_tasks_list"),
            ) {
                items(groups, key = { it.noteId }) { group ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().testTag("open_tasks_group_${group.noteId}"),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenNote(group.noteId) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    group.noteTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "${group.tasks.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = "Open ${group.noteTitle}",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            group.tasks.forEach { task ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onTickTask(task) }
                                        .padding(vertical = 2.dp)
                                        .testTag("open_task_row_${task.key}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = false,
                                        onCheckedChange = { onTickTask(task) },
                                        modifier = Modifier.testTag("open_task_check_${task.key}"),
                                    )
                                    Text(
                                        task.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 2. Inline Quick Calculator Suggestion Banner
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickMathBanner(
    result: ProductivityTools.MathResult,
    onInsert: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth().testTag("quick_math_banner"),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    "${result.expression} = ${result.formattedValue}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("quick_math_preview"),
                )
            }
            TextButton(onClick = onInsert, modifier = Modifier.testTag("quick_math_insert")) { Text("Insert") }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp).testTag("quick_math_dismiss")) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss calculation", modifier = Modifier.size(18.dp))
            }
        }
    }
}

// =============================================================================
// 3. Inline Focus / Pomodoro Timer Bar
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FocusTimerBar(
    presetMinutes: Int,
    remainingSeconds: Int,
    running: Boolean,
    completed: Boolean,
    onPickPreset: (Int) -> Unit,
    onToggleRun: () -> Unit,
    onReset: () -> Unit,
    onLogSession: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth().testTag("focus_timer_bar"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        if (completed) "Done! (${presetMinutes} min)" else ProductivityTools.formatCountdown(remainingSeconds),
                        style = MonoText.code,
                        color = if (completed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("focus_timer_readout"),
                    )
                }
                OutlinedButton(onClick = onToggleRun, modifier = Modifier.testTag("focus_timer_toggle")) {
                    Icon(if (running) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (running) "Pause" else if (completed) "Restart" else "Start")
                }
                IconButton(onClick = onReset, modifier = Modifier.testTag("focus_timer_reset")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reset timer")
                }
                TextButton(onClick = onLogSession, modifier = Modifier.testTag("focus_timer_log")) { Text("Log session") }
                IconButton(onClick = onClose, modifier = Modifier.testTag("focus_timer_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Close focus timer")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ProductivityTools.FOCUS_PRESETS.forEach { mins ->
                    FilterChip(
                        selected = presetMinutes == mins,
                        onClick = { onPickPreset(mins) },
                        label = { Text("${mins}m") },
                        modifier = Modifier.testTag("focus_preset_$mins"),
                    )
                }
            }
        }
    }
}

// =============================================================================
// 4. Side-by-Side Reference Note Picker & Pane
// =============================================================================

@Composable
fun ReferenceNotePickerDialog(
    notes: List<NoteWithDetails>,
    currentNoteId: String,
    onSelect: (NoteWithDetails) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val candidates = remember(notes, currentNoteId, query) {
        val q = query.trim().lowercase()
        notes.filter { d ->
            val n = d.note
            n.id != currentNoteId && !n.isTrashed && !n.isPrivate &&
                (q.isEmpty() || n.title.lowercase().contains(q) || n.body.lowercase().contains(q))
        }.sortedByDescending { it.note.updatedAt }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open reference note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().testTag("reference_picker_dialog")) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search notes…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("reference_picker_search"),
                )
                if (candidates.isEmpty()) {
                    Text("No other notes available.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(candidates.take(40), key = { it.note.id }) { d ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(d) }
                                    .testTag("reference_pick_${d.note.id}"),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(d.note.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val preview = d.note.body.ifBlank { d.sortedChecklist.joinToString(", ") { it.text } }
                                    if (preview.isNotBlank()) {
                                        Text(preview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
fun ReferenceNotePane(
    details: NoteWithDetails,
    onOpenFull: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.testTag("reference_note_pane"),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Reference", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                IconButton(onClick = onOpenFull, modifier = Modifier.size(32.dp).testTag("reference_open_full")) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open reference note", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp).testTag("reference_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Close reference note", modifier = Modifier.size(18.dp))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(details.note.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleLarge)
                if (details.note.body.isNotBlank()) {
                    Text(details.note.body, style = MaterialTheme.typography.bodyMedium)
                }
                if (details.note.noteType == NoteType.CHECKLIST || details.checklistItems.isNotEmpty()) {
                    details.sortedChecklist.filter { it.text.isNotBlank() }.forEach { item ->
                        Text(
                            "${if (item.isChecked) "☑" else "☐"} ${item.text}",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None,
                            ),
                            color = if (item.isChecked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

// =============================================================================
// 5. One-Tap Text Cleanup Dialog
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextCleanupDialog(
    initialText: String,
    onApply: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var preview by remember(initialText) { mutableStateOf(initialText) }
    var lastAction by remember { mutableStateOf("Text cleanup") }

    val actions: List<Triple<String, String, (String) -> String>> = remember {
        listOf(
            Triple("sort_az", "Sort A–Z") { ProductivityTools.sortLines(it, descending = false) },
            Triple("sort_za", "Sort Z–A") { ProductivityTools.sortLines(it, descending = true) },
            Triple("dedupe", "Remove duplicates") { ProductivityTools.deduplicateLines(it) },
            Triple("blank", "Clean blank lines") { ProductivityTools.cleanBlankLines(it) },
            Triple("bullets", "Bullets") { ProductivityTools.convertListStyle(it, ProductivityTools.ListStyle.BULLETS) },
            Triple("numbered", "Numbered") { ProductivityTools.convertListStyle(it, ProductivityTools.ListStyle.NUMBERED) },
            Triple("tasks", "Tasks") { ProductivityTools.convertListStyle(it, ProductivityTools.ListStyle.TASKS) },
            Triple("plain", "Plain lines") { ProductivityTools.convertListStyle(it, ProductivityTools.ListStyle.PLAIN) },
            Triple("sentence", "Sentence case") { ProductivityTools.changeCase(it, ProductivityTools.TextCase.SENTENCE) },
            Triple("title", "Title Case") { ProductivityTools.changeCase(it, ProductivityTools.TextCase.TITLE) },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Text cleanup") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("text_cleanup_dialog"),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    actions.forEach { (id, label, transform) ->
                        OutlinedButton(
                            onClick = { preview = transform(preview); lastAction = label },
                            modifier = Modifier.testTag("cleanup_$id"),
                        ) { Text(label) }
                    }
                }
                Text("Preview", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 200.dp),
                ) {
                    Text(
                        preview.ifBlank { "(Empty)" },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp).testTag("text_cleanup_preview"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = preview != initialText,
                onClick = { onApply(preview, lastAction) },
                modifier = Modifier.testTag("text_cleanup_apply"),
            ) { Text("Apply") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (preview != initialText) {
                    TextButton(onClick = { preview = initialText }) { Text("Reset") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
