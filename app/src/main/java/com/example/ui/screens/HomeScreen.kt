@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package com.example.ui.screens

import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material3.SuggestionChip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import com.example.ui.components.bleedHorizontally
import com.example.ui.components.isTextCramped
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.automirrored.filled.MergeType
import com.example.ui.components.MergeNotesDialog
import com.example.domain.Recurrence
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import com.example.ui.components.OnThisDayCard
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.ViewAgenda
import com.example.ui.components.MyKeepModalDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.SelectAll
import com.example.domain.DateRange
import com.example.domain.SavedSearch
import com.example.ui.components.BulkReminderDialog
import com.example.ui.components.SaveSearchDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.ui.theme.LocalNoteTypography
import com.example.ui.theme.withNoteTypography
import androidx.compose.ui.Alignment
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.AttachmentType
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.remote.DriveSyncStatus
import com.example.domain.AutoSync
import com.example.ui.HomeUiState
import com.example.ui.NavSection
import com.example.ui.NoteTypeFilter
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.NoteColorTint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    uiState: HomeUiState,
    showMenuButton: Boolean,
    onOpenDrawer: () -> Unit,
    onSearchChange: (String) -> Unit,
    onToggleLayout: () -> Unit,
    onSelectTypeFilter: (NoteTypeFilter) -> Unit,
    onSelectColorFilter: (String?) -> Unit,
    onClearTagFilter: () -> Unit,
    onToggleIncludeSubTags: () -> Unit,
    onNoteClick: (NoteWithDetails) -> Unit,
    onNoteLongPress: (String) -> Unit,
    onCreateTextNote: () -> Unit,
    onCreateChecklistNote: () -> Unit,
    onCreateDrawingNote: () -> Unit,
    onCreateVoiceNote: () -> Unit,
    onScanDocument: (() -> Unit)? = null,
    onCreatePhotoTextNote: (() -> Unit)? = null,
    /** New note with camera: take a photo, record a short video, or pick images. */
    onCameraPhotoNote: (() -> Unit)? = null,
    onCameraVideoNote: (() -> Unit)? = null,
    onImageNote: (() -> Unit)? = null,
    onWebImageSearch: (() -> Unit)? = null,
    appendTargetNote: NoteWithDetails? = null,
    onPickAppendTarget: (() -> Unit)? = null,
    onClearAppendTarget: (() -> Unit)? = null,
    onOpenDriveSync: () -> Unit,
    onOpenDriveSyncSettings: (() -> Unit)? = null,
    onOpenTakeoutImport: () -> Unit,
    onClearSelection: () -> Unit,
    onBulkPin: () -> Unit,
    onBulkColor: (String) -> Unit,
    onBulkTag: (String) -> Unit,
    onBulkArchive: () -> Unit,
    onBulkDuplicate: () -> Unit,
    onBulkTrash: () -> Unit,
    onBulkMerge: (title: String, keepOriginals: Boolean) -> Unit = { _, _ -> },
    onEmptyTrash: () -> Unit,
    onRestoreNote: (String) -> Unit,
    onDeletePermanently: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSelectDateRange: (DateRange) -> Unit = {},
    onApplySavedSearch: (SavedSearch) -> Unit = {},
    onDeleteSavedSearch: (String) -> Unit = {},
    onClearFilters: () -> Unit = {},
    suggestSearchName: () -> String = { "My search" },
    onSaveSearch: (String) -> Unit = {},
    onOpenSwitcher: () -> Unit = {},
    onOpenDailyNote: (() -> Unit)? = null,
    onSelectAll: () -> Unit = {},
    onBulkReminder: (Long?) -> Unit = {},
    onBulkLock: (Boolean) -> Unit = {},
    recentSearches: List<String> = emptyList(),
    onRememberSearch: (String) -> Unit = {},
    onToggleCustomOrder: (() -> Unit)? = null,
    onMoveSelected: ((Int) -> Unit)? = null,
    aiConfigured: Boolean = false,
    onRunCommand: (String) -> Unit = {},
    onPullToSync: (() -> Unit)? = null,
) {
    val isDark = LocalIsDarkTheme.current
    var searchFocused by remember { mutableStateOf(false) }
    // Search everywhere: commands (screens, actions, settings) that match the search text.
    val searchText = uiState.filter.searchQuery
    val commandResults = remember(searchText, aiConfigured) {
        com.example.ui.AppCommands.search(searchText, aiConfigured, limit = if (com.example.ui.AppCommands.commandsOnly(searchText)) 50 else 5)
    }
    var commandSel by remember(searchText) { mutableStateOf(if (com.example.ui.AppCommands.commandsOnly(searchText)) 0 else -1) }
    val searchFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val runCommand: (com.example.ui.AppCommand) -> Unit = { c ->
        searchFocusManager.clearFocus()
        onRunCommand(c.id)
    }
    var showSaveSearchDialog by remember { mutableStateOf(false) }
    var showBulkReminderDialog by remember { mutableStateOf(false) }
    var showDateMenu by remember { mutableStateOf(false) }
    var savedSearchMenuFor by remember { mutableStateOf<String?>(null) }
    val swipeThresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    var showBulkColorDialog by remember { mutableStateOf(false) }
    var showBulkMergeDialog by remember { mutableStateOf(false) }
    var showBulkTagDialog by remember { mutableStateOf(false) }
    var showColorFilterStrip by remember { mutableStateOf(false) }
    var selectToMergeMode by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.filter.section) { selectToMergeMode = false }
    val inSelectionMode = uiState.selectedNoteIds.isNotEmpty() || selectToMergeMode
    var pullRequested by remember { mutableStateOf(false) }
    val isDriveSyncing = uiState.driveSyncStatus is DriveSyncStatus.Syncing || uiState.isManualSyncing
    LaunchedEffect(pullRequested, isDriveSyncing) {
        if (pullRequested && !isDriveSyncing) {
            kotlinx.coroutines.delay(1_200)
            if (!isDriveSyncing) pullRequested = false
        }
    }
    val pullSyncEligible = !inSelectionMode &&
        uiState.filter.section in setOf(NavSection.NOTES, NavSection.REMINDERS, NavSection.ARCHIVE)

    fun triggerHomePullSync() {
        val action = onPullToSync ?: return
        if (!pullSyncEligible) return
        if (uiState.preferences.signedInEmail != null) {
            pullRequested = true
        }
        action()
    }

    Box(modifier = modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    // Swipe down anywhere on the top bar / filter chips also triggers Google Drive sync.
                    .pointerInput(pullSyncEligible, onPullToSync) {
                        if (!pullSyncEligible || onPullToSync == null) return@pointerInput
                        var dragged = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = { if (dragged > swipeThresholdPx) triggerHomePullSync() },
                            onVerticalDrag = { _, dy -> dragged += dy },
                        )
                    }
                    .testTag("home_top_bar")
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                if (inSelectionMode) {
                    MultiSelectBar(
                        count = uiState.selectedNoteIds.size,
                        isArchiveSection = uiState.filter.section == NavSection.ARCHIVE,
                        onClear = {
                            selectToMergeMode = false
                            onClearSelection()
                        },
                        onPin = onBulkPin,
                        onColor = { showBulkColorDialog = true },
                        onTag = { showBulkTagDialog = true },
                        onArchive = onBulkArchive,
                        onDuplicate = onBulkDuplicate,
                        onTrash = onBulkTrash,
                        onMerge = { showBulkMergeDialog = true },
                        onSelectAll = onSelectAll,
                        onReminder = { showBulkReminderDialog = true },
                        anyReminder = (uiState.pinnedNotes + uiState.otherNotes).any { it.note.id in uiState.selectedNoteIds && it.note.reminderTimeMillis != null },
                        onClearReminders = { onBulkReminder(null) },
                        allLocked = (uiState.pinnedNotes + uiState.otherNotes).filter { it.note.id in uiState.selectedNoteIds }.let { sel -> sel.isNotEmpty() && sel.all { it.note.isLocked } },
                        onLock = onBulkLock,
                        onMove = if (uiState.filter.customOrder && uiState.selectedNoteIds.size == 1) onMoveSelected else null,
                    )
                } else {
                    EditorialSearchBar(
                        query = uiState.filter.searchQuery,
                        sectionTitle = uiState.filter.section.label,
                        isGridLayout = uiState.preferences.isGridLayout,
                        syncStatus = uiState.driveSyncStatus,
                        syncOverview = uiState.syncOverview,
                        isSyncing = isDriveSyncing,
                        showMenuButton = showMenuButton,
                        onOpenDrawer = onOpenDrawer,
                        onQueryChange = onSearchChange,
                        onToggleLayout = onToggleLayout,
                        onToggleColorFilter = { showColorFilterStrip = !showColorFilterStrip },
                        onOpenDriveSync = onOpenDriveSync,
                        onLongPressDriveSync = onOpenDriveSyncSettings ?: onOpenDriveSync,
                        onFocusChange = { focused ->
                            if (!focused && uiState.filter.searchQuery.isNotBlank() && !com.example.ui.AppCommands.commandsOnly(uiState.filter.searchQuery)) onRememberSearch(uiState.filter.searchQuery)
                            searchFocused = focused
                        },
                        onKey = { key ->
                            // ↑ ↓ move through the commands, Enter runs the highlighted one (hardware keyboard).
                            if (!searchFocused || commandResults.isEmpty()) false else when (key) {
                                androidx.compose.ui.input.key.Key.DirectionDown -> { commandSel = (commandSel + 1).coerceAtMost(commandResults.lastIndex); true }
                                androidx.compose.ui.input.key.Key.DirectionUp -> { commandSel = (commandSel - 1).coerceAtLeast(-1); true }
                                androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.Key.NumPadEnter ->
                                    if (commandSel in commandResults.indices) { runCommand(commandResults[commandSel]); true } else false
                                else -> false
                            }
                        },
                    )
                    if (searchFocused && commandResults.isNotEmpty()) {
                        com.example.ui.components.CommandResults(
                            commands = commandResults,
                            highlighted = commandSel,
                            onRun = runCommand,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (searchFocused && !com.example.ui.AppCommands.commandsOnly(searchText)) {
                        val allVisible = uiState.pinnedNotes + uiState.otherNotes
                        val suggestions = remember(uiState.filter.searchQuery, recentSearches, uiState.allTags, allVisible) {
                            com.example.domain.Insights.searchSuggestions(
                                uiState.filter.searchQuery, allVisible.map(com.example.domain.INote::from), uiState.allTags, recentSearches, limit = 6,
                            )
                        }
                        if (suggestions.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp).testTag("search_suggestions"),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                suggestions.forEach { sug ->
                                    SuggestionChip(
                                        onClick = {
                                            val text = if (sug.kind == com.example.domain.Insights.SuggestionKind.TITLE) "\"${sug.text}\"" else sug.text
                                            onSearchChange(text)
                                            onRememberSearch(text)
                                        },
                                        icon = {
                                            Icon(
                                                when (sug.kind) {
                                                    com.example.domain.Insights.SuggestionKind.RECENT -> Icons.Default.History
                                                    com.example.domain.Insights.SuggestionKind.TAG -> Icons.AutoMirrored.Filled.Label
                                                    else -> Icons.Default.Search
                                                },
                                                contentDescription = null, modifier = Modifier.size(16.dp),
                                            )
                                        },
                                        label = { Text(sug.text, maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Active Hierarchical Tag filter indicator
                uiState.filter.selectedTagId?.let { activeTagId ->
                    val crumb = uiState.tagBreadcrumbs[activeTagId] ?: "Tag"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.testTag("active_tag_filter_chip"),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Label,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = crumb,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                IconButton(
                                    onClick = onClearTagFilter,
                                    modifier = Modifier.testTag("clear_tag_filter_button"),
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear tag filter",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        FilterChip(
                            selected = uiState.filter.includeSubTags,
                            onClick = onToggleIncludeSubTags,
                            label = { Text(if (uiState.filter.includeSubTags) "Incl. sub-tags" else "Direct only") },
                            modifier = Modifier.testTag("toggle_subtags_chip"),
                        )
                    }
                }

                // Type filter chips row (scrolls edge to edge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bleedHorizontally(16.dp)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    uiState.preferences.savedSearches.forEach { saved ->
                        val active = uiState.filter.matches(saved)
                        Box {
                            FilterChip(
                                selected = active,
                                onClick = { if (active) savedSearchMenuFor = saved.id else onApplySavedSearch(saved) },
                                label = { Text(saved.name, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)) },
                                leadingIcon = { Icon(Icons.Default.Bookmark, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                modifier = Modifier.testTag("saved_search_chip"),
                            )
                            DropdownMenu(expanded = savedSearchMenuFor == saved.id, onDismissRequest = { savedSearchMenuFor = null }) {
                                DropdownMenuItem(
                                    text = { Text("Clear filters") },
                                    leadingIcon = { Icon(Icons.Default.Close, contentDescription = null) },
                                    onClick = { savedSearchMenuFor = null; onClearFilters() },
                                    modifier = Modifier.testTag("saved_search_clear"),
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete saved search") },
                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                                    onClick = { savedSearchMenuFor = null; onDeleteSavedSearch(saved.id) },
                                    modifier = Modifier.testTag("saved_search_delete"),
                                )
                            }
                        }
                    }
                    if (onToggleCustomOrder != null) {
                        FilterChip(
                            selected = uiState.filter.customOrder,
                            onClick = onToggleCustomOrder,
                            label = { Text(if (uiState.filter.customOrder) "My order" else "Recent first", maxLines = 1, softWrap = false) },
                            leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.testTag("sort_custom_chip"),
                        )
                    }
                    if (uiState.filter.section != NavSection.TRASH && (uiState.pinnedNotes.size + uiState.otherNotes.size) >= 2) {
                        FilterChip(
                            selected = selectToMergeMode,
                            onClick = {
                                if (selectToMergeMode) {
                                    selectToMergeMode = false
                                    onClearSelection()
                                } else {
                                    selectToMergeMode = true
                                }
                            },
                            label = { Text("Select to merge", maxLines = 1, softWrap = false) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.testTag("home_select_merge_chip"),
                        )
                    }
                    NoteTypeFilter.entries.forEach { typeFilter ->
                        FilterChip(
                            selected = uiState.filter.typeFilter == typeFilter,
                            onClick = { onSelectTypeFilter(typeFilter) },
                            label = { Text(typeFilter.label, maxLines = 1, softWrap = false) },
                            modifier = Modifier.testTag("filter_chip_${typeFilter.name.lowercase()}"),
                        )
                    }
                    FilterChip(
                        selected = showColorFilterStrip || uiState.filter.colorFilter != null,
                        onClick = { showColorFilterStrip = !showColorFilterStrip },
                        label = { Text("Colors", maxLines = 1, softWrap = false) },
                        leadingIcon = { Icon(Icons.Default.Palette, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("toggle_color_filter_button"),
                    )
                    Box {
                        FilterChip(
                            selected = uiState.filter.dateRange != DateRange.ANY,
                            onClick = { showDateMenu = true },
                            label = { Text(if (uiState.filter.dateRange == DateRange.ANY) "Date" else uiState.filter.dateRange.label, maxLines = 1, softWrap = false) },
                            leadingIcon = { Icon(Icons.Default.Event, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.testTag("date_filter_chip"),
                        )
                        DropdownMenu(expanded = showDateMenu, onDismissRequest = { showDateMenu = false }) {
                            DateRange.entries.forEach { range ->
                                DropdownMenuItem(
                                    text = { Text(if (range == DateRange.ANY) "Any time" else "Created ${range.label.lowercase()}") },
                                    onClick = { showDateMenu = false; onSelectDateRange(range) },
                                    modifier = Modifier.testTag("date_range_${range.name.lowercase()}"),
                                )
                            }
                        }
                    }
                    if (uiState.filter.hasFilters && uiState.preferences.savedSearches.none { uiState.filter.matches(it) }) {
                        FilterChip(
                            selected = false,
                            onClick = { showSaveSearchDialog = true },
                            label = { Text("Save search", maxLines = 1, softWrap = false) },
                            leadingIcon = { Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            modifier = Modifier.testTag("save_search_chip"),
                        )
                    }
                }

                if (showColorFilterStrip) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bleedHorizontally(16.dp)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NoteColorTint.entries.forEach { tint ->
                            val selected = uiState.filter.colorFilter == tint.key
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(tint.background(isDark))
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary else tint.border(isDark),
                                        shape = CircleShape,
                                    )
                                    .clickable { onSelectColorFilter(tint.key) }
                                    .testTag("color_filter_${tint.key.lowercase()}"),
                            )
                        }
                    }
                }

                if (uiState.filter.section == NavSection.TRASH && uiState.otherNotes.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Notes in Trash can be restored or removed.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onEmptyTrash,
                                modifier = Modifier.testTag("empty_trash_button"),
                            ) {
                                Text("Empty Trash", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (uiState.filter.section == NavSection.NOTES || uiState.filter.section == NavSection.REMINDERS) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shadowElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                    ) {
                        if (onPickAppendTarget != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 10.dp, top = 5.dp, bottom = 1.dp)
                                    .testTag("capture_target_bar"),
                            ) {
                                if (appendTargetNote != null) {
                                    Text(
                                        text = "Adding to: ${com.example.domain.CaptureAppend.targetLabel(appendTargetNote)}",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable(onClick = onPickAppendTarget)
                                            .testTag("capture_target_pill"),
                                    )
                                    Text(
                                        text = "Change",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(onClick = onPickAppendTarget)
                                            .padding(horizontal = 6.dp, vertical = 3.dp)
                                            .testTag("capture_target_change"),
                                    )
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Switch back to new note",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .clickable { onClearAppendTarget?.invoke() }
                                            .padding(3.dp)
                                            .testTag("capture_target_clear"),
                                    )
                                } else {
                                    Text(
                                        text = "New note",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("capture_target_new"),
                                    )
                                    Text(
                                        text = "+ Append to existing…",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(onClick = onPickAppendTarget)
                                            .padding(horizontal = 6.dp, vertical = 3.dp)
                                            .testTag("capture_pick_existing"),
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                        // Room left for the prompt after the capture buttons (about 270dp), in
                        // font-scaled dp: full prompt, short prompt, or just a pencil icon.
                        // The camera gets its own button when that still leaves room for the prompt;
                        // on small phones and with large text it moves into the "more" menu.
                        val hasCamera = onCameraPhotoNote != null || onCameraVideoNote != null || onImageNote != null || onWebImageSearch != null
                        val screenWidthDp = LocalConfiguration.current.screenWidthDp
                        val fontScale = LocalDensity.current.fontScale
                        val hasCameraButton = hasCamera && (screenWidthDp - 318) / fontScale >= 60f
                        val promptRoom = (screenWidthDp - (if (hasCameraButton) 318 else 270)) / fontScale
                        val cameraActions = listOfNotNull(
                            onCameraPhotoNote?.let { Triple("Take a photo", Icons.Default.PhotoCamera, it) to "quick_camera_photo" },
                            onCameraVideoNote?.let { Triple("Record a video (up to 1 min)", Icons.Default.Videocam, it) to "quick_camera_video" },
                            onImageNote?.let { Triple("Choose images", Icons.Default.PhotoLibrary, it) to "quick_image_pick" },
                            onWebImageSearch?.let { Triple("Search web images", Icons.Default.ImageSearch, it) to "quick_web_images" },
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onCreateTextNote)
                                .padding(horizontal = 10.dp, vertical = 12.dp)
                                .testTag("quick_take_note_bar"),
                        ) {
                            if (promptRoom >= 60f) {
                                Text(
                                    text = when {
                                        appendTargetNote != null && promptRoom >= 110f -> "Append text…"
                                        appendTargetNote != null -> "Append…"
                                        promptRoom >= 110f -> "Take a note…"
                                        else -> "Note…"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = if (appendTargetNote != null) "Append text" else "Take a note",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(
                            onClick = onCreateChecklistNote,
                            modifier = Modifier.testTag("quick_checklist_button"),
                        ) {
                            Icon(Icons.Default.CheckBox, contentDescription = "New checklist")
                        }
                        IconButton(
                            onClick = onCreateDrawingNote,
                            modifier = Modifier.testTag("quick_drawing_button"),
                        ) {
                            Icon(Icons.Default.Brush, contentDescription = "New drawing note")
                        }
                        IconButton(
                            onClick = onCreateVoiceNote,
                            modifier = Modifier.testTag("quick_voice_button"),
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = "New voice note")
                        }
                        if (hasCameraButton) {
                            var showCameraMenu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(
                                    onClick = { showCameraMenu = true },
                                    modifier = Modifier.testTag("quick_camera_button"),
                                ) {
                                    Icon(Icons.Default.PhotoCamera, contentDescription = "New note with camera")
                                }
                                DropdownMenu(expanded = showCameraMenu, onDismissRequest = { showCameraMenu = false }) {
                                    cameraActions.forEach { (action, tag) ->
                                        DropdownMenuItem(
                                            text = { Text(action.first) },
                                            leadingIcon = { Icon(action.second, contentDescription = null) },
                                            onClick = {
                                                showCameraMenu = false
                                                action.third()
                                            },
                                            modifier = Modifier.testTag(tag),
                                        )
                                    }
                                }
                            }
                        }
                        // Scan and text-from-photo share one "more" button so the capture bar
                        // keeps room for "Take a note…" on small phones and with large text.
                        val extraCaptures = (if (hasCameraButton) emptyList() else cameraActions) + listOfNotNull(
                            onScanDocument?.let { Triple("Scan a document", Icons.Default.DocumentScanner, it) to "quick_scan_button" },
                            onCreatePhotoTextNote?.let { Triple("Text from photo", Icons.Default.TextFields, it) to "quick_photo_text_button" },
                            onOpenDailyNote?.let {
                                val label = if (appendTargetNote != null) "Append today's daily note" else "Today's daily note"
                                Triple(label, Icons.Default.Today, it) to "quick_daily_note_button"
                            },
                        )
                        if (extraCaptures.size == 1) {
                            val (action, tag) = extraCaptures.single()
                            IconButton(onClick = action.third, modifier = Modifier.testTag(tag)) {
                                Icon(action.second, contentDescription = action.first)
                            }
                        } else if (extraCaptures.isNotEmpty()) {
                            var showMoreCaptures by remember { mutableStateOf(false) }
                            Box {
                                IconButton(
                                    onClick = { showMoreCaptures = true },
                                    modifier = Modifier.testTag("quick_more_capture_button"),
                                ) {
                                    Icon(Icons.Default.AddCircleOutline, contentDescription = "More ways to capture")
                                }
                                DropdownMenu(expanded = showMoreCaptures, onDismissRequest = { showMoreCaptures = false }) {
                                    extraCaptures.forEach { (action, tag) ->
                                        DropdownMenuItem(
                                            text = { Text(action.first) },
                                            leadingIcon = { Icon(action.second, contentDescription = null) },
                                            onClick = {
                                                showMoreCaptures = false
                                                action.third()
                                            },
                                            modifier = Modifier.testTag(tag),
                                        )
                                    }
                                }
                            }
                        }
                        // Keep-style: the create button sits in the capture bar instead of floating
                        // over the notes, so it never covers a card.
                        Spacer(modifier = Modifier.width(4.dp))
                        FloatingActionButton(
                            onClick = onCreateTextNote,
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shape = RoundedCornerShape(16.dp),
                            elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("create_note_fab"),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = if (appendTargetNote != null) "Append to note" else "Create new note")
                        }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        val allVisibleEmpty = uiState.pinnedNotes.isEmpty() && uiState.otherNotes.isEmpty()

        val mainContent: @Composable () -> Unit = {
        if (allVisibleEmpty) {
            EmptyNotesState(
                section = uiState.filter.section,
                hasFilters = uiState.filter.hasFilters,
                onCreateTextNote = onCreateTextNote,
                onOpenTakeoutImport = onOpenTakeoutImport,
                modifier = Modifier
                    .fillMaxSize(),
            )
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
            ) {
                // Columns follow the available width *and* the user's font scale, so large text gets
                // fewer, wider cards instead of one word per line.
                val fontScale = LocalDensity.current.fontScale
                val columns = when {
                    !uiState.preferences.isGridLayout -> 1
                    maxWidth < 600.dp -> (maxWidth / (150.dp * fontScale)).toInt().coerceIn(1, 2)
                    else -> (maxWidth / (230.dp * fontScale)).toInt().coerceIn(2, 5)
                }

                // "On this day": notes from this date in earlier years, on the plain notes view only.
                val showOnThisDay = uiState.filter.section == NavSection.NOTES && !uiState.filter.hasFilters && uiState.selectedNoteIds.isEmpty()
                val onThisDayNotes = uiState.pinnedNotes + uiState.otherNotes
                if (columns == 1) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("notes_list_container"),
                    ) {
                        if (showOnThisDay) item(key = "on_this_day") {
                            OnThisDayCard(notes = onThisDayNotes, onOpen = onNoteClick)
                        }
                        if (uiState.pinnedNotes.isNotEmpty()) {
                            item(key = "header_pinned") {
                                SectionLabel(if (uiState.filter.selectedTagId != null) "PINNED IN THIS TAG" else "PINNED")
                            }
                            items(uiState.pinnedNotes, key = { it.note.id }) { details ->
                                EditorialNoteCard(
                                    details = details,
                                    modifier = Modifier.animateItem(),
                                    tagBreadcrumbs = uiState.tagBreadcrumbs,
                                    isSelected = details.note.id in uiState.selectedNoteIds,
                                    inSelectionMode = inSelectionMode,
                                    vaultUnlocked = uiState.vaultSessionUnlocked,
                                    inTrash = uiState.filter.section == NavSection.TRASH,
                                    hidePreview = uiState.preferences.hidePreviews,
                                    syncState = noteSyncState(details.note.isDirty, uiState.driveSyncStatus),
                                    onClick = {
                                        if (inSelectionMode) onNoteLongPress(details.note.id) else onNoteClick(details)
                                    },
                                    onLongClick = { onNoteLongPress(details.note.id) },
                                    onRestore = { onRestoreNote(details.note.id) },
                                    onDeleteForever = { onDeletePermanently(details.note.id) },
                                )
                            }
                            if (uiState.otherNotes.isNotEmpty()) {
                                item(key = "header_others") {
                                    SectionLabel("OTHERS", modifier = Modifier.padding(top = 8.dp))
                                }
                            }
                        }
                        items(uiState.otherNotes, key = { it.note.id }) { details ->
                            EditorialNoteCard(
                                details = details,
                                modifier = Modifier.animateItem(),
                                tagBreadcrumbs = uiState.tagBreadcrumbs,
                                isSelected = details.note.id in uiState.selectedNoteIds,
                                inSelectionMode = inSelectionMode,
                                vaultUnlocked = uiState.vaultSessionUnlocked,
                                inTrash = uiState.filter.section == NavSection.TRASH,
                                hidePreview = uiState.preferences.hidePreviews,
                                syncState = noteSyncState(details.note.isDirty, uiState.driveSyncStatus),
                                onClick = {
                                    if (inSelectionMode) onNoteLongPress(details.note.id) else onNoteClick(details)
                                },
                                onLongClick = { onNoteLongPress(details.note.id) },
                                onRestore = { onRestoreNote(details.note.id) },
                                onDeleteForever = { onDeletePermanently(details.note.id) },
                            )
                        }
                    }
                } else {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(columns),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                        verticalItemSpacing = 12.dp,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("notes_grid_container"),
                    ) {
                        if (showOnThisDay) item(span = StaggeredGridItemSpan.FullLine, key = "grid_on_this_day") {
                            OnThisDayCard(notes = onThisDayNotes, onOpen = onNoteClick)
                        }
                        if (uiState.pinnedNotes.isNotEmpty()) {
                            item(span = StaggeredGridItemSpan.FullLine, key = "grid_pinned") {
                                SectionLabel(if (uiState.filter.selectedTagId != null) "PINNED IN THIS TAG" else "PINNED")
                            }
                            items(uiState.pinnedNotes, key = { it.note.id }) { details ->
                                EditorialNoteCard(
                                    details = details,
                                    modifier = Modifier.animateItem(),
                                    tagBreadcrumbs = uiState.tagBreadcrumbs,
                                    isSelected = details.note.id in uiState.selectedNoteIds,
                                    inSelectionMode = inSelectionMode,
                                    vaultUnlocked = uiState.vaultSessionUnlocked,
                                    inTrash = uiState.filter.section == NavSection.TRASH,
                                    hidePreview = uiState.preferences.hidePreviews,
                                    syncState = noteSyncState(details.note.isDirty, uiState.driveSyncStatus),
                                    onClick = {
                                        if (inSelectionMode) onNoteLongPress(details.note.id) else onNoteClick(details)
                                    },
                                    onLongClick = { onNoteLongPress(details.note.id) },
                                    onRestore = { onRestoreNote(details.note.id) },
                                    onDeleteForever = { onDeletePermanently(details.note.id) },
                                )
                            }
                            if (uiState.otherNotes.isNotEmpty()) {
                                item(span = StaggeredGridItemSpan.FullLine, key = "grid_others") {
                                    SectionLabel("OTHERS", modifier = Modifier.padding(top = 6.dp))
                                }
                            }
                        }
                        items(uiState.otherNotes, key = { it.note.id }) { details ->
                            EditorialNoteCard(
                                details = details,
                                modifier = Modifier.animateItem(),
                                tagBreadcrumbs = uiState.tagBreadcrumbs,
                                isSelected = details.note.id in uiState.selectedNoteIds,
                                inSelectionMode = inSelectionMode,
                                vaultUnlocked = uiState.vaultSessionUnlocked,
                                inTrash = uiState.filter.section == NavSection.TRASH,
                                hidePreview = uiState.preferences.hidePreviews,
                                syncState = noteSyncState(details.note.isDirty, uiState.driveSyncStatus),
                                onClick = {
                                    if (inSelectionMode) onNoteLongPress(details.note.id) else onNoteClick(details)
                                },
                                onLongClick = { onNoteLongPress(details.note.id) },
                                onRestore = { onRestoreNote(details.note.id) },
                                onDeleteForever = { onDeletePermanently(details.note.id) },
                            )
                        }
                    }
                }
            }
        }
        }

        val pullAction = onPullToSync
        if (pullSyncEligible && pullAction != null) {
            PullToRefreshBox(
                isRefreshing = isDriveSyncing || pullRequested,
                onRefresh = { triggerHomePullSync() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("home_pull_refresh"),
            ) {
                mainContent()
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                mainContent()
            }
        }
    }

    if (showSaveSearchDialog) {
        SaveSearchDialog(
            initialName = remember { suggestSearchName() },
            onSave = { name -> showSaveSearchDialog = false; onSaveSearch(name) },
            onDismiss = { showSaveSearchDialog = false },
        )
    }

    if (showBulkReminderDialog) {
        BulkReminderDialog(
            count = uiState.selectedNoteIds.size,
            onPick = { at -> showBulkReminderDialog = false; onBulkReminder(at) },
            onDismiss = { showBulkReminderDialog = false },
        )
    }

    if (showBulkMergeDialog) {
        val selected = (uiState.pinnedNotes + uiState.otherNotes)
            .filter { it.note.id in uiState.selectedNoteIds }
            .sortedBy { it.note.createdAt }
        MergeNotesDialog(
            noteCount = uiState.selectedNoteIds.size,
            defaultTitle = selected.firstOrNull { it.note.title.isNotBlank() }?.note?.title ?: "Merged note",
            onMerge = { title, keepOriginals ->
                showBulkMergeDialog = false
                selectToMergeMode = false
                onBulkMerge(title, keepOriginals)
            },
            onDismiss = { showBulkMergeDialog = false },
        )
    }

    if (showBulkColorDialog) {
        MyKeepModalDialog(
            onDismissRequest = { showBulkColorDialog = false },
            title = { Text("Apply tint") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NoteColorTint.entries.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { tint ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = tint.background(isDark),
                                    border = BorderStroke(1.dp, tint.border(isDark)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            onBulkColor(tint.key)
                                            showBulkColorDialog = false
                                        }
                                        .padding(vertical = 10.dp, horizontal = 8.dp),
                                ) {
                                    Text(
                                        text = tint.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBulkColorDialog = false }) { Text("Close") }
            }
        )
    }

    if (showBulkTagDialog) {
        MyKeepModalDialog(
            onDismissRequest = { showBulkTagDialog = false },
            title = { Text("Assign a tag") },
            text = {
                if (uiState.allTags.isEmpty()) {
                    Text("No tags created yet. Create tags from the Hierarchical Tags drawer menu.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        uiState.allTags.forEach { tag ->
                            val crumb = uiState.tagBreadcrumbs[tag.id] ?: tag.name
                            TextButton(
                                onClick = {
                                    onBulkTag(tag.id)
                                    showBulkTagDialog = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(crumb, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBulkTagDialog = false }) { Text("Close") }
            }
        )
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorialSearchBar(
    query: String,
    sectionTitle: String,
    isGridLayout: Boolean,
    syncStatus: DriveSyncStatus,
    syncOverview: AutoSync.Overview? = null,
    isSyncing: Boolean = false,
    showMenuButton: Boolean,
    onOpenDrawer: () -> Unit,
    onQueryChange: (String) -> Unit,
    onToggleLayout: () -> Unit,
    onToggleColorFilter: () -> Unit,
    onOpenDriveSync: () -> Unit,
    onLongPressDriveSync: () -> Unit = onOpenDriveSync,
    onFocusChange: (Boolean) -> Unit = {},
    onKey: (androidx.compose.ui.input.key.Key) -> Boolean = { false },
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = 840.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showMenuButton) {
                IconButton(
                    onClick = onOpenDrawer,
                    modifier = Modifier.testTag("open_drawer_button"),
                ) {
                    Icon(Icons.Default.Menu, contentDescription = "Open navigation menu")
                }
            } else {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        text = when {
                            isTextCramped(400) -> "Search"
                            sectionTitle == "Notes" -> "Search notes and commands"
                            else -> "Search $sectionTitle"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { onFocusChange(it.isFocused) }
                    .onPreviewKeyEvent { e -> e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && onKey(e.key) }
                    .testTag("home_search_input"),
            )

            IconButton(
                onClick = onToggleLayout,
                modifier = Modifier.testTag("toggle_layout_button"),
            ) {
                Icon(
                    imageVector = if (isGridLayout) Icons.Default.ViewAgenda else Icons.Default.GridView,
                    contentDescription = if (isGridLayout) "Switch to list view" else "Switch to grid view",
                )
            }

            val (syncIcon, syncTint) = if (syncOverview != null) {
                syncOverview.icon() to syncOverview.tint()
            } else when (syncStatus) {
                is DriveSyncStatus.Synced -> Icons.Default.CloudDone to MaterialTheme.colorScheme.secondary
                is DriveSyncStatus.Syncing -> Icons.Default.CloudSync to MaterialTheme.colorScheme.primary
                else -> Icons.Default.CloudOff to MaterialTheme.colorScheme.onSurfaceVariant
            }
            val spinning = isSyncing || syncStatus is DriveSyncStatus.Syncing || syncOverview?.state == AutoSync.State.SYNCING
            val spinAngle = if (spinning) {
                val infiniteTransition = rememberInfiniteTransition(label = "homeSyncSpin")
                infiniteTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 1100, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "homeSyncAngle",
                ).value
            } else {
                0f
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        onClick = onOpenDriveSync,
                        onLongClick = onLongPressDriveSync,
                        onClickLabel = "Sync with Google Drive",
                        onLongClickLabel = "Open Google Drive sync settings",
                    )
                    .testTag("home_sync_status_button"),
            ) {
                Icon(
                    syncIcon,
                    contentDescription = "Google Drive sync status" + (syncOverview?.let { ": ${it.label}" } ?: ""),
                    tint = syncTint,
                    modifier = if (spinning) Modifier.rotate(spinAngle) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun MultiSelectBar(
    count: Int,
    isArchiveSection: Boolean,
    onClear: () -> Unit,
    onPin: () -> Unit,
    onColor: () -> Unit,
    onTag: () -> Unit,
    onArchive: () -> Unit,
    onDuplicate: () -> Unit,
    onTrash: () -> Unit,
    onMerge: () -> Unit = {},
    onSelectAll: () -> Unit = {},
    onReminder: () -> Unit = {},
    anyReminder: Boolean = false,
    onClearReminders: () -> Unit = {},
    allLocked: Boolean = false,
    onLock: (Boolean) -> Unit = {},
    onMove: ((Int) -> Unit)? = null,
) {
    var overflowOpen by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("multi_select_bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClear, modifier = Modifier.testTag("clear_selection_button")) {
                Icon(Icons.Default.Close, contentDescription = "Cancel selection")
            }
            // One line only: with large text or narrow screens the label shortens to just the
            // number instead of wrapping a letter per line.
            Text(
                text = when {
                    count == 0 -> if (isTextCramped(440)) "Pick 2+" else "Tap 2+ notes to merge"
                    isTextCramped(440) -> "$count"
                    else -> "$count selected"
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
                    .testTag("multi_select_count"),
            )
            if (count >= 2) {
                IconButton(onClick = onMerge, modifier = Modifier.testTag("multi_select_merge_button")) {
                    Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = "Merge selected notes", tint = MaterialTheme.colorScheme.primary)
                }
            }
            IconButton(onClick = onPin, enabled = count > 0, modifier = Modifier.testTag("bulk_pin_button")) {
                Icon(Icons.Default.PushPin, contentDescription = "Pin selected")
            }
            IconButton(onClick = onColor, enabled = count > 0, modifier = Modifier.testTag("bulk_color_button")) {
                Icon(Icons.Default.Palette, contentDescription = "Color selected")
            }
            IconButton(onClick = onArchive, enabled = count > 0, modifier = Modifier.testTag("bulk_archive_button")) {
                Icon(
                    if (isArchiveSection) Icons.Default.Unarchive else Icons.Default.Archive,
                    contentDescription = if (isArchiveSection) "Unarchive selected" else "Archive selected",
                )
            }
            Box {
                IconButton(onClick = { overflowOpen = true }, modifier = Modifier.testTag("bulk_more_button")) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More bulk actions")
                }
                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                    if (onMove != null) {
                        DropdownMenuItem(
                            text = { Text("Move earlier") },
                            leadingIcon = { Icon(Icons.Default.ArrowUpward, contentDescription = null) },
                            onClick = { overflowOpen = false; onMove(-1) },
                            modifier = Modifier.testTag("bulk_move_earlier"),
                        )
                        DropdownMenuItem(
                            text = { Text("Move later") },
                            leadingIcon = { Icon(Icons.Default.ArrowDownward, contentDescription = null) },
                            onClick = { overflowOpen = false; onMove(1) },
                            modifier = Modifier.testTag("bulk_move_later"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Select all") },
                        leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
                        onClick = { overflowOpen = false; onSelectAll() },
                        modifier = Modifier.testTag("bulk_select_all_button"),
                    )
                    DropdownMenuItem(
                        text = { Text("Set reminder…") },
                        leadingIcon = { Icon(Icons.Default.Alarm, contentDescription = null) },
                        onClick = { overflowOpen = false; onReminder() },
                        modifier = Modifier.testTag("bulk_reminder_button"),
                    )
                    if (anyReminder) {
                        DropdownMenuItem(
                            text = { Text("Remove reminders") },
                            leadingIcon = { Icon(Icons.Default.AlarmOff, contentDescription = null) },
                            onClick = { overflowOpen = false; onClearReminders() },
                            modifier = Modifier.testTag("bulk_clear_reminders_button"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (allLocked) "Remove from vault" else "Move to vault") },
                        leadingIcon = { Icon(if (allLocked) Icons.Default.LockOpen else Icons.Default.Lock, contentDescription = null) },
                        onClick = { overflowOpen = false; onLock(!allLocked) },
                        modifier = Modifier.testTag("bulk_vault_button"),
                    )
                    DropdownMenuItem(
                        text = { Text("Add tag") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null) },
                        onClick = {
                            overflowOpen = false
                            onTag()
                        },
                        modifier = Modifier.testTag("bulk_tag_button"),
                    )
                    if (count >= 2) {
                        DropdownMenuItem(
                            text = { Text("Merge into one note") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null) },
                            onClick = {
                                overflowOpen = false
                                onMerge()
                            },
                            modifier = Modifier.testTag("bulk_merge_button"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Duplicate") },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                        onClick = {
                            overflowOpen = false
                            onDuplicate()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move to Trash") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = {
                            overflowOpen = false
                            onTrash()
                        },
                        modifier = Modifier.testTag("bulk_trash_button"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp, bottom = 2.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorialNoteCard(
    details: NoteWithDetails,
    tagBreadcrumbs: Map<String, String>,
    isSelected: Boolean,
    vaultUnlocked: Boolean,
    inTrash: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    inSelectionMode: Boolean = false,
    hidePreview: Boolean = false,
    syncState: com.example.domain.NoteSyncState? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val noteTypo = LocalNoteTypography.current
    // Note colors by rule: notes left in the default color take the first matching rule's color.
    val colorRules by com.example.power.PowerPrefs.get(androidx.compose.ui.platform.LocalContext.current).colorRules.collectAsState()
    val tint = NoteColorTint.fromKey(remember(details, colorRules) { com.example.domain.ColorRule.effectiveColor(details, colorRules) })
    val bgColor = tint.background(isDark)
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else tint.border(isDark)
    val borderWidth = if (isSelected) 2.5.dp else 1.dp
    // A sensitive note opens only on its own screen, after its password, so its card is always masked.
    val isMasked = (details.note.isLocked && !vaultUnlocked) || details.note.isSensitive

    // A card sinks a touch while pressed, with the same short ease as the web's cards.
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.98f else 1f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 120, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "cardPress",
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(borderWidth, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                interactionSource = press,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .testTag("note_card_${details.note.id}"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Optional image/drawing hero thumbnail
            val hasCover = !isMasked && !hidePreview && com.example.domain.Insights.parseCover(details.note.coverKey, details.attachments.map { it.id }) != null
            if (hasCover) {
                com.example.ui.components.NoteCover(details, height = 72, modifier = Modifier.clip(RoundedCornerShape(10.dp)))
                Spacer(modifier = Modifier.height(10.dp))
            }
            if (!isMasked && !hidePreview && !hasCover) {
                val visualAtt = details.attachments.firstOrNull {
                    it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING
                }
                if (visualAtt != null && File(visualAtt.localPath).exists()) {
                    AsyncImage(
                        model = File(visualAtt.localPath),
                        contentDescription = visualAtt.caption.ifBlank { "Note image" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(116.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                } else {
                    val video = details.attachments.firstOrNull { it.type == AttachmentType.VIDEO && File(it.localPath).isFile }
                    if (video != null) {
                        com.example.ui.components.VideoThumbnail(video, height = 116.dp, modifier = Modifier.clip(RoundedCornerShape(10.dp)))
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            }

            // Title row with selection checkbox & pin / lock indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (inSelectionMode) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                        contentDescription = if (isSelected) "Selected" else "Not selected",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(20.dp)
                            .testTag("note_card_checkbox_${details.note.id}"),
                    )
                }
                if (details.note.title.isNotBlank() || hidePreview) {
                    Text(
                        text = details.note.title.ifBlank { "Untitled" },
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp).withNoteTypography(noteTypo),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (details.note.isSensitive) {
                    Icon(
                        Icons.Default.Key,
                        contentDescription = "Sensitive note with its own password",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (details.note.isLocked) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = "Locked note",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (details.note.conflictJson != null) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.Default.ErrorOutline,
                        contentDescription = "Two versions: open to compare",
                        modifier = Modifier.size(16.dp).testTag("conflict_badge"),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                if (syncState != null && syncState != com.example.domain.NoteSyncState.OFF) {
                    Spacer(modifier = Modifier.width(4.dp))
                    SyncStateIcon(syncState)
                }
                if (details.note.isPinned) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        Icons.Default.PushPin,
                        contentDescription = "Pinned",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }

            if (isMasked) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        if (details.note.isSensitive) Icons.Default.Key else Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (details.note.isSensitive) "Sensitive note — tap and enter its password" else "Locked note — tap to unlock",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (!hidePreview) {
                if (details.note.noteType == NoteType.CHECKLIST && details.sortedChecklist.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val (done, total) = details.checklistProgress
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LinearProgressIndicator(
                            progress = { if (total == 0) 0f else done.toFloat() / total.toFloat() },
                            color = MaterialTheme.colorScheme.secondary,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            modifier = Modifier
                                .weight(1f)
                                .height(5.dp)
                                .clip(RoundedCornerShape(4.dp)),
                        )
                        Text(
                            text = "$done/$total",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    details.sortedChecklist.take(4).forEach { item ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = if (item.isChecked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = if (item.isChecked) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None
                                ).withNoteTypography(noteTypo),
                                color = if (item.isChecked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (details.sortedChecklist.size > 4) {
                        Text(
                            text = "+${details.sortedChecklist.size - 4} more items",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                } else if (details.note.body.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = details.note.body,
                        style = MaterialTheme.typography.bodyMedium.withNoteTypography(noteTypo),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Metadata pills (Reminder, GPS Location, Voice, Hierarchical Tags)
            val recurrence = Recurrence.parse(details.note.recurrenceRule)
            val whenDoneSummary = com.example.domain.WhenDone.summary(details.note)
                ?.takeIf { details.note.doneAt == null }
            val hasMeta = details.note.reminderTimeMillis != null ||
                details.note.destructAt != null ||
                whenDoneSummary != null ||
                recurrence != null ||
                details.hasLocation ||
                details.tags.isNotEmpty() ||
                details.attachments.any { it.type == AttachmentType.VOICE }

            if (hasMeta && !isMasked) {
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    details.note.reminderTimeMillis?.let { millis ->
                        val fmt = remember(millis) {
                            SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(millis))
                        }
                        MetaPill(
                            icon = Icons.Default.Alarm,
                            text = fmt,
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                    details.note.destructAt?.let { destructAt ->
                        MetaPill(
                            icon = Icons.Default.HourglassBottom,
                            text = com.example.domain.WhenDone.countdownLabel(destructAt, System.currentTimeMillis()),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.testTag("self_destruct_badge"),
                        )
                    }
                    whenDoneSummary?.let {
                        MetaPill(
                            icon = Icons.Default.HourglassBottom,
                            text = it,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    recurrence?.let {
                        MetaPill(
                            icon = Icons.Default.Repeat,
                            text = it.shortLabel(),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (details.hasLocation) {
                        val locLabel = details.note.locationName
                            ?: details.note.locationAddress
                            ?: "${details.note.locationLat}, ${details.note.locationLng}"
                        MetaPill(
                            icon = Icons.Default.LocationOn,
                            text = if (details.note.isGeofenceActive) "$locLabel • GPS" else locLabel,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (details.tags.isNotEmpty()) {
                        // Chips wrap inside the card (no nested scrolling in a tappable card). Cards
                        // show the tag's own name; the full path is in the drawer and the note.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            details.tags.take(3).forEach { tag ->
                                val crumb = tag.name
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                                ) {
                                    Text(
                                        text = crumb,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (inTrash) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    IconButton(
                        onClick = onRestore,
                        modifier = Modifier.testTag("restore_note_${details.note.id}"),
                    ) {
                        Icon(Icons.Default.RestoreFromTrash, contentDescription = "Restore note")
                    }
                    IconButton(
                        onClick = onDeleteForever,
                        modifier = Modifier.testTag("delete_forever_${details.note.id}"),
                    ) {
                        Icon(
                            Icons.Default.DeleteForever,
                            contentDescription = "Delete permanently",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = contentColor)
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private data class EmptyCopy(val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: String, val body: String)

/** What an empty list says. Kept word for word with the web app (NotesView.tsx, emptyCopy). */
private fun emptyStateCopy(section: NavSection, hasFilters: Boolean): EmptyCopy = when {
    hasFilters -> EmptyCopy(Icons.Default.Search, "No matching notes", "Try other words, or clear the filters.")
    section == NavSection.ARCHIVE -> EmptyCopy(Icons.Default.Archive, "Nothing archived", "Archive notes you want to keep but not see every day. They stay searchable.")
    section == NavSection.TRASH -> EmptyCopy(Icons.Default.Delete, "Trash is empty", "Notes you delete wait here for a while, so a slip is never final.")
    section == NavSection.REMINDERS -> EmptyCopy(Icons.Default.Alarm, "No reminders yet", "Add a time or a place to any note and MyKeep will remind you.")
    else -> EmptyCopy(Icons.Default.Add, "Your notebook is quiet", "Take a note, a checklist, a sketch or a voice note.")
}

@Composable
private fun EmptyNotesState(
    section: NavSection,
    hasFilters: Boolean,
    onCreateTextNote: () -> Unit,
    onOpenTakeoutImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 12.dp)
            .testTag("empty_notes_state"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The notebook illustration greets an empty notebook; every other empty list gets a quiet
        // icon in a soft circle, so each screen says what it is at a glance. Same copy on the web.
        val copy = emptyStateCopy(section, hasFilters)
        if (section == NavSection.NOTES && !hasFilters) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_notes_1797627019239),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 220.dp, height = 165.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp)),
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(88.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Icon(copy.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(36.dp))
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = copy.title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = copy.body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        if (section == NavSection.NOTES && !hasFilters) {
            Spacer(modifier = Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onCreateTextNote,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.testTag("empty_create_note_button"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("New note")
                }
                OutlinedButton(
                    onClick = onOpenTakeoutImport,
                    modifier = Modifier.testTag("empty_import_takeout_button"),
                ) {
                    Text("Import from Keep")
                }
            }
        }
    }
}
