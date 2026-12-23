package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.domain.DuplicateFinder
import com.example.domain.MergeSuggestions
import com.example.ui.components.FormMaxWidth
import com.example.ui.components.MergeNotesDialog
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
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Duplicates", maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.testTag("duplicates_tab"))
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Suggested merges", maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.testTag("merge_suggestions_tab"))
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Pick notes", maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.testTag("pick_merge_tab"))
            }
            if (tab == 1) {
                MergeSuggestionsList(viewModel = viewModel, refreshKey = refreshKey, onOpenNote = onOpenNote)
                return@Column
            }
            if (tab == 2) {
                PickNotesToMergeList(viewModel = viewModel, onOpenNote = onOpenNote)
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

/** Case-insensitive multi-word AND matching across title, body, checklist items, and tag names. */
internal fun matchesPickNotesQuery(details: NoteWithDetails, query: String): Boolean {
    val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return true
    val haystack = buildString {
        append(details.note.title).append('\n')
        append(details.note.body).append('\n')
        details.checklistItems.forEach { append(it.text).append('\n') }
        details.tags.forEach { append(it.name).append(' ') }
    }.lowercase()
    return terms.all { haystack.contains(it) }
}

/**
 * Browsable & searchable list of all active non-private notes with checkboxes so the user can
 * browse, filter, or run multiple consecutive keyword searches while keeping earlier picks selected.
 */
@Composable
private fun PickNotesToMergeList(
    viewModel: MyKeepViewModel,
    onOpenNote: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val activeNotes = remember(allNotes) {
        allNotes.filter { !it.note.isTrashed && !it.note.isPrivate }
    }
    PickNotesToMergeContent(
        activeNotes = activeNotes,
        onMergeNotes = { chosen, title, keepOriginals, onSuccess ->
            scope.launch {
                val newId = viewModel.mergeIntoNewNote(chosen, title, keepOriginals)
                if (newId != null) {
                    onSuccess()
                    onOpenNote(newId)
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PickNotesToMergeContent(
    activeNotes: List<NoteWithDetails>,
    onMergeNotes: (chosenIds: List<String>, title: String, keepOriginals: Boolean, onSuccess: () -> Unit) -> Unit,
) {
    val selectedIds = remember { mutableStateListOf<String>() }
    var searchQuery by remember { mutableStateOf("") }
    var kindFilter by remember { mutableStateOf("ALL") } // ALL, SELECTED, PINNED, CHECKLIST, or tag:<id>
    var sortAlpha by remember { mutableStateOf(false) }
    var showMergeDialog by remember { mutableStateOf(false) }

    val byId = remember(activeNotes) { activeNotes.associateBy { it.note.id } }
    val topTags = remember(activeNotes) {
        activeNotes
            .flatMap { it.tags }
            .groupingBy { it.id }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(8)
            .mapNotNull { entry -> activeNotes.firstNotNullOfOrNull { n -> n.tags.firstOrNull { it.id == entry.key } } }
    }
    val selectedSnapshot = selectedIds.toList()
    val selectedSet = remember(selectedSnapshot) { selectedSnapshot.toHashSet() }
    val filtered = remember(activeNotes, kindFilter, sortAlpha, searchQuery, selectedSet) {
        val list = activeNotes.filter { n ->
            val kindOk = when {
                kindFilter == "SELECTED" -> n.note.id in selectedSet
                kindFilter == "PINNED" -> n.note.isPinned
                kindFilter == "CHECKLIST" -> n.note.noteType == NoteType.CHECKLIST || n.checklistItems.isNotEmpty()
                kindFilter.startsWith("tag:") -> {
                    val tid = kindFilter.removePrefix("tag:")
                    n.tags.any { it.id == tid }
                }
                else -> true
            }
            kindOk && matchesPickNotesQuery(n, searchQuery)
        }
        if (sortAlpha) {
            list.sortedBy { it.note.title.ifBlank { it.note.body }.lowercase() }
        } else {
            list.sortedByDescending { it.note.updatedAt }
        }
    }

    // Drop stale selections if a note disappeared, and reset SELECTED filter when empty.
    LaunchedEffect(activeNotes) {
        val valid = activeNotes.mapTo(HashSet()) { it.note.id }
        selectedIds.removeAll { it !in valid }
    }
    LaunchedEffect(selectedIds.size) {
        if (selectedIds.isEmpty() && kindFilter == "SELECTED") kindFilter = "ALL"
    }

    val hasActiveFilterOrQuery = searchQuery.isNotBlank() || kindFilter != "ALL"
    val allVisibleSelected = filtered.isNotEmpty() && filtered.all { it.note.id in selectedSet }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Inline keyword search box + 1-tap Select all / Deselect matches button (preserving prior picks).
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            "Search notes to pick (title, text, tags)…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("pick_merge_search_clear"),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    } else null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pick_merge_search"),
                )
                if (hasActiveFilterOrQuery && filtered.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (allVisibleSelected) {
                                    val vis = filtered.mapTo(HashSet()) { it.note.id }
                                    selectedIds.removeAll { it in vis }
                                } else {
                                    filtered.forEach { n -> if (n.note.id !in selectedIds) selectedIds.add(n.note.id) }
                                }
                            },
                            modifier = Modifier.testTag("pick_merge_select_matches"),
                        ) {
                            Text(if (allVisibleSelected) "Deselect matches (${filtered.size})" else "Select all (${filtered.size})")
                        }
                    }
                }
            }

            // Quick clickable filter & sort chips.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = kindFilter == "ALL",
                    onClick = { kindFilter = "ALL" },
                    label = { Text("All (${activeNotes.size})", maxLines = 1, softWrap = false) },
                    modifier = Modifier.testTag("pick_merge_filter_all"),
                )
                if (selectedIds.isNotEmpty()) {
                    FilterChip(
                        selected = kindFilter == "SELECTED",
                        onClick = { kindFilter = if (kindFilter == "SELECTED") "ALL" else "SELECTED" },
                        label = { Text("Selected (${selectedIds.size})", maxLines = 1, softWrap = false) },
                        modifier = Modifier.testTag("pick_merge_filter_selected"),
                    )
                }
                FilterChip(
                    selected = kindFilter == "PINNED",
                    onClick = { kindFilter = if (kindFilter == "PINNED") "ALL" else "PINNED" },
                    label = { Text("Pinned", maxLines = 1, softWrap = false) },
                    modifier = Modifier.testTag("pick_merge_filter_pinned"),
                )
                FilterChip(
                    selected = kindFilter == "CHECKLIST",
                    onClick = { kindFilter = if (kindFilter == "CHECKLIST") "ALL" else "CHECKLIST" },
                    label = { Text("Checklists", maxLines = 1, softWrap = false) },
                    modifier = Modifier.testTag("pick_merge_filter_checklists"),
                )
                FilterChip(
                    selected = sortAlpha,
                    onClick = { sortAlpha = !sortAlpha },
                    label = { Text(if (sortAlpha) "A–Z" else "Recent", maxLines = 1, softWrap = false) },
                    leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("pick_merge_sort"),
                )
                topTags.forEach { tag ->
                    val key = "tag:${tag.id}"
                    FilterChip(
                        selected = kindFilter == key,
                        onClick = { kindFilter = if (kindFilter == key) "ALL" else key },
                        label = { Text(tag.name, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag("pick_merge_filter_tag_${tag.id}"),
                    )
                }
            }

            // Persistent removable chips tray so notes picked from earlier searches always stay visible.
            if (selectedIds.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .testTag("pick_merge_selected_tray"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    selectedSnapshot.forEach { id ->
                        val label = byId[id]?.note?.title?.trim().orEmpty().ifEmpty { "Untitled" }
                        InputChip(
                            selected = true,
                            onClick = { selectedIds.remove(id) },
                            label = { Text(label.take(28), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove $label", modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("pick_merge_selected_chip_$id"),
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        when {
                            activeNotes.isEmpty() -> "No notes available to merge."
                            searchQuery.isNotBlank() -> "No notes match “${searchQuery.trim()}”."
                            else -> "No notes match this filter."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("pick_merge_empty"),
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .wrapContentWidth(Alignment.CenterHorizontally)
                        .widthIn(max = FormMaxWidth)
                        .testTag("pick_merge_list"),
                ) {
                    item {
                        Text(
                            "Tick any 2 or more notes to merge — browse, filter, or run multiple keyword searches while keeping your picks.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(filtered, key = { it.note.id }) { details ->
                        val id = details.note.id
                        val checked = id in selectedIds
                        val toggle = {
                            if (checked) selectedIds.remove(id) else selectedIds.add(id)
                            Unit
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                width = if (checked) 2.dp else 1.dp,
                                color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = toggle)
                                .testTag("pick_merge_row_$id"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { toggle() },
                                    modifier = Modifier.testTag("pick_merge_check_$id"),
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                ) {
                                    Text(
                                        text = details.note.title.ifBlank { "Untitled" },
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val snippet = (listOf(details.note.body) + details.sortedChecklist.map { it.text })
                                        .joinToString(" ")
                                        .replace(Regex("\\s+"), " ")
                                        .trim()
                                    if (snippet.isNotEmpty()) {
                                        Text(
                                            text = snippet,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val metaParts = buildList {
                                        add(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(details.note.updatedAt)))
                                        if (details.note.isArchived) add("Archived")
                                        details.tags.take(2).forEach { add("#${it.name}") }
                                    }
                                    Text(
                                        text = metaParts.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .testTag("pick_merge_bar"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = if (selectedIds.isEmpty()) "Pick 2+ notes" else "${selectedIds.size} selected",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedIds.isNotEmpty()) {
                        TextButton(
                            onClick = { selectedIds.clear() },
                            modifier = Modifier.testTag("pick_merge_clear"),
                        ) {
                            Text("Clear")
                        }
                    }
                    Button(
                        onClick = { showMergeDialog = true },
                        enabled = selectedIds.size >= 2,
                        modifier = Modifier.testTag("pick_merge_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (selectedIds.size >= 2) "Merge ${selectedIds.size}…" else "Merge…")
                    }
                }
            }
        }

        if (showMergeDialog && selectedIds.size >= 2) {
            val chosen = selectedIds.toList()
            val ordered = chosen.mapNotNull { byId[it] }
            val defaultTitle = ordered.firstOrNull { it.note.title.isNotBlank() }?.note?.title ?: "Merged note"
            MergeNotesDialog(
                noteCount = chosen.size,
                defaultTitle = defaultTitle,
                onMerge = { title, keepOriginals ->
                    showMergeDialog = false
                    onMergeNotes(chosen, title, keepOriginals) {
                        selectedIds.clear()
                    }
                },
                onDismiss = { showMergeDialog = false },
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
