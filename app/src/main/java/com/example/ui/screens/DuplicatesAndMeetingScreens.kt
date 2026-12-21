package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteWithDetails
import com.example.domain.DuplicateFinder
import com.example.domain.MergeSuggestions
import com.example.ui.components.FormMaxWidth
import com.example.ui.components.MergeNotesDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import com.example.integrations.MeetingEvent
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
private fun SimpleTopBar(title: String, onBack: () -> Unit, backTag: String, actions: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag(backTag)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        actions()
    }
}

/**
 * Lists groups of near-identical notes. For each group the user picks which note to keep, and
 * Merge folds the others into it (they go to Trash, and the merge can be undone).
 */
@Composable
fun DuplicateFinderScreen(
    viewModel: MyKeepViewModel,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf<List<DuplicateFinder.DuplicateGroup>?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    // Group index -> id of the note to keep.
    val keepChoice = remember { mutableStateMapOf<Int, String>() }

    LaunchedEffect(refreshKey) {
        groups = null
        keepChoice.clear()
        groups = viewModel.findDuplicateNotes()
    }

    var tab by remember { mutableIntStateOf(0) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            SimpleTopBar("Duplicates & merges", onBack, "duplicates_back_button") {
                IconButton(onClick = { refreshKey++ }, modifier = Modifier.testTag("duplicates_refresh_button")) {
                    Icon(Icons.Default.Refresh, contentDescription = "Scan again")
                }
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Duplicates") }, modifier = Modifier.testTag("duplicates_tab"))
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Suggested merges") }, modifier = Modifier.testTag("merge_suggestions_tab"))
            }
            if (tab == 1) {
                MergeSuggestionsList(viewModel = viewModel, refreshKey = refreshKey, onOpenNote = onOpenNote)
                return@Column
            }
            val current = groups
            when {
                current == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                current.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No duplicate notes found.",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("duplicates_empty_label"),
                    )
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .widthIn(max = FormMaxWidth)
                        .navigationBarsPadding()
                        .testTag("duplicates_list"),
                ) {
                    item {
                        Text(
                            "${current.size} group${if (current.size == 1) "" else "s"} of similar notes. Choose the note to keep; the others are merged into it and moved to Trash.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    current.forEachIndexed { index, group ->
                        item(key = group.primary.note.id) {
                            val keepId = keepChoice[index] ?: group.primary.note.id
                            DuplicateGroupCard(
                                index = index,
                                group = group,
                                keepId = keepId,
                                onChooseKeep = { keepChoice[index] = it },
                                onOpenNote = onOpenNote,
                                onMerge = {
                                    scope.launch {
                                        val others = group.all.map { it.note.id }.filter { it != keepId }
                                        if (viewModel.mergeDuplicates(keepId, others)) refreshKey++
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Groups of notes that belong together (a shared ID number, title word or tag). The user unticks
 * notes that don't fit, names the merged note, and keeps or trashes the originals.
 */
@Composable
private fun MergeSuggestionsList(viewModel: MyKeepViewModel, refreshKey: Int, onOpenNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var suggestions by remember { mutableStateOf<List<MergeSuggestions.Suggestion>?>(null) }
    var localRefresh by remember { mutableIntStateOf(0) }
    // Suggestion index -> ids the user unticked.
    val excluded = remember { mutableStateMapOf<Int, Set<String>>() }
    var merging by remember { mutableStateOf<Pair<MergeSuggestions.Suggestion, List<String>>?>(null) }

    LaunchedEffect(refreshKey, localRefresh) {
        suggestions = null
        excluded.clear()
        suggestions = viewModel.suggestMerges()
    }

    // A Box, so the merge dialog overlays the list instead of being laid out below it.
    Box(modifier = Modifier.fillMaxSize()) {
    val current = suggestions
    when {
        current == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        current.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "No notes look like they belong together. You can also select notes on the home screen and pick Merge.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("merge_suggestions_empty_label"),
            )
        }
        else -> LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .navigationBarsPadding()
                .testTag("merge_suggestions_list"),
        ) {
            item {
                Text(
                    "Notes that share an ID number, a word in the title, or a tag. Untick any that don't belong, then merge them into one new note.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            current.forEachIndexed { index, suggestion ->
                item(key = "s$index-" + suggestion.noteIds.sorted().joinToString()) {
                    val off = excluded[index].orEmpty()
                    val chosen = suggestion.notes.map { it.note.id }.filter { it !in off }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().testTag("merge_suggestion_$index"),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(suggestion.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                suggestion.reason,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            suggestion.notes.forEach { details ->
                                val id = details.note.id
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Checkbox(
                                        checked = id !in off,
                                        onCheckedChange = { on -> excluded[index] = if (on) off - id else off + id },
                                        modifier = Modifier.testTag("merge_pick_${index}_$id"),
                                    )
                                    NotePreview(details, extra = null, onOpen = { onOpenNote(id) }, modifier = Modifier.weight(1f))
                                }
                            }
                            Button(
                                onClick = { merging = suggestion to chosen },
                                enabled = chosen.size >= 2,
                                modifier = Modifier.align(Alignment.End).testTag("merge_suggestion_button_$index"),
                            ) { Text(if (chosen.size >= 2) "Merge ${chosen.size} notes…" else "Pick 2 or more") }
                        }
                    }
                }
            }
        }
    }

    merging?.let { (suggestion, ids) ->
        MergeNotesDialog(
            noteCount = ids.size,
            defaultTitle = suggestion.defaultTitle,
            onMerge = { title, keepOriginals ->
                merging = null
                scope.launch {
                    val newId = viewModel.mergeIntoNewNote(ids, title, keepOriginals)
                    if (newId != null) {
                        localRefresh++
                        onOpenNote(newId)
                    }
                }
            },
            onDismiss = { merging = null },
        )
    }
    }
}

@Composable
private fun DuplicateGroupCard(
    index: Int,
    group: DuplicateFinder.DuplicateGroup,
    keepId: String,
    onChooseKeep: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onMerge: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("duplicate_group_$index"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "${(group.similarity * 100).toInt()}% alike · ${group.all.size} notes",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            group.all.forEach { details ->
                DuplicateRow(
                    details = details,
                    selected = details.note.id == keepId,
                    onSelect = { onChooseKeep(details.note.id) },
                    onOpen = { onOpenNote(details.note.id) },
                )
            }
            Button(
                onClick = onMerge,
                modifier = Modifier
                    .align(Alignment.End)
                    .testTag("duplicate_merge_button_$index"),
            ) { Text("Merge into kept note") }
        }
    }
}

@Composable
private fun DuplicateRow(details: NoteWithDetails, selected: Boolean, onSelect: () -> Unit, onOpen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        RadioButton(selected = selected, onClick = onSelect, modifier = Modifier.testTag("duplicate_keep_${details.note.id}"))
        NotePreview(details, extra = if (selected) "Keep" else null, onOpen = onOpen, modifier = Modifier.weight(1f))
    }
}

/** Title, two lines of content and the edit date of a note; tapping opens it. */
@Composable
private fun NotePreview(details: NoteWithDetails, extra: String?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val preview = details.note.body.ifBlank { details.sortedChecklist.joinToString(", ") { it.text } }
    val edited = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(details.note.updatedAt))
    run {
        Column(
            modifier = modifier
                .clickable(onClick = onOpen)
                .padding(vertical = 4.dp),
        ) {
            Text(
                details.note.title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                (if (extra != null) "$extra · " else "") + "edited $edited",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Shows the meetings on now and coming up from the device calendar; tapping one creates a
 * meeting-notes note filled from the event and opens it.
 */
@Composable
fun MeetingNotesScreen(
    viewModel: MyKeepViewModel,
    onBack: () -> Unit,
    onNoteCreated: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var hasPermission by remember { mutableStateOf(viewModel.hasCalendarReadPermission()) }
    var events by remember { mutableStateOf<List<MeetingEvent>?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        refreshKey++
    }

    LaunchedEffect(hasPermission, refreshKey) {
        if (hasPermission) {
            events = null
            events = viewModel.findMeetingsForNotes()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SimpleTopBar("Meeting Notes", onBack, "meeting_notes_back_button")
        when {
            !hasPermission -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "MyKeep needs to read your calendar to fill meeting notes with the event's time, place, attendees and agenda. Nothing leaves your device.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.READ_CALENDAR) },
                    modifier = Modifier.testTag("meeting_notes_grant_button"),
                ) { Text("Allow calendar access") }
            }
            events == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            events.orEmpty().isEmpty() -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("No meetings now or in the next 12 hours.", modifier = Modifier.testTag("meeting_notes_empty_label"))
                OutlinedButton(onClick = { refreshKey++ }) { Text("Check again") }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .navigationBarsPadding()
                    .testTag("meeting_notes_list"),
            ) {
                items(events.orEmpty(), key = { "${it.eventId}_${it.startMillis}" }) { event ->
                    MeetingEventCard(event) {
                        scope.launch { onNoteCreated(viewModel.createMeetingNote(event)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingEventCard(event: MeetingEvent, onClick: () -> Unit) {
    val now = System.currentTimeMillis()
    val time = DateFormat.getTimeInstance(DateFormat.SHORT)
    val status = when {
        event.startMillis <= now && event.endMillis > now -> "NOW"
        event.startMillis > now -> "UP NEXT"
        else -> "JUST ENDED"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("meeting_event_${event.eventId}"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "$status · ${time.format(Date(event.startMillis))} – ${time.format(Date(event.endMillis))}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(event.title.ifBlank { "Untitled meeting" }, style = MaterialTheme.typography.titleMedium)
            val detail = listOfNotNull(
                event.location.takeIf { it.isNotBlank() },
                event.attendees.takeIf { it.isNotEmpty() }?.let { "${it.size} attendee${if (it.size == 1) "" else "s"}" },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
