package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.capture.CaptureOptions
import com.example.capture.ClipCandidate
import com.example.capture.ClipboardOfferPolicy
import com.example.capture.LinkPreviewParser
import com.example.capture.MlKitImageTextRecognizer
import com.example.capture.OkHttpLinkPreviewFetcher
import com.example.capture.QuickCaptureController
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.CrossAppSyncLogEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteTemplateEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteVersionEntity
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.local.SharedChecklistEntity
import com.example.data.sharing.SharedChecklistSync
import com.example.data.sharing.SharedListAuth
import com.example.integrations.LockScreenNotes
import com.example.integrations.VoiceTranscriber
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.DriveSyncStatus
import com.example.data.remote.DriveAutoSync
import com.example.data.remote.ManualSyncOutcome
import com.example.data.remote.runManualDriveSync
import com.example.domain.AutoSync
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.repository.TagTreeNode
import com.example.domain.AutoArchive
import com.example.domain.WhenDone
import com.example.integrations.WhenDoneRunner
import com.example.domain.DuplicateFinder
import com.example.domain.Recurrence
import com.example.domain.TakeoutImportEngine
import com.example.domain.TakeoutImportSummary
import com.example.integrations.CrossAppPushResult
import com.example.integrations.CrossAppSyncModule
import com.example.integrations.LocationReminderManager
import com.example.integrations.MeetingEvent
import com.example.integrations.MeetingNotesFromCalendar
import com.example.integrations.ResolvedLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import com.example.data.preferences.VaultKeyMismatchException
import com.example.data.vault.VaultSession
import com.example.data.vault.SensitiveNotes
import com.example.data.preferences.PinLockoutPolicy
import javax.crypto.SecretKey
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import com.example.domain.TakeoutSource
import java.io.InputStream
import java.util.UUID

enum class NavSection(val label: String) {
    NOTES("Notes"),
    REMINDERS("Reminders"),
    ARCHIVE("Archive"),
    TRASH("Trash"),
}

enum class NoteTypeFilter(val label: String) {
    ALL("All"),
    CHECKLISTS("Checklists"),
    REMINDERS("Reminders"),
    LOCATIONS("Locations"),
    IMAGES("Images"),
    DRAWINGS("Drawings"),
    VOICE("Voice"),
    LINKS("Links"),
    LOCKED("Locked"),
    FILES("Files"),
}

data class HomeFilterState(
    val section: NavSection = NavSection.NOTES,
    val searchQuery: String = "",
    val typeFilter: NoteTypeFilter = NoteTypeFilter.ALL,
    val colorFilter: String? = null,
    val selectedTagId: String? = null,
    val includeSubTags: Boolean = true,
    /** Only notes created in this range. */
    val dateRange: com.example.domain.DateRange = com.example.domain.DateRange.ANY,
    /** Notes in the order the user arranged them, instead of last edited first. */
    val customOrder: Boolean = false,
) {
    val hasFilters: Boolean
        get() = searchQuery.isNotBlank() || typeFilter != NoteTypeFilter.ALL || colorFilter != null ||
            selectedTagId != null || dateRange != com.example.domain.DateRange.ANY

    /** True when this filter is exactly the saved search [s]. */
    fun matches(s: com.example.domain.SavedSearch): Boolean =
        s.query == searchQuery.trim() && s.type == typeFilter.name && s.color == colorFilter &&
            s.tagId == selectedTagId && s.date == dateRange
}

data class HomeUiState(
    val filter: HomeFilterState = HomeFilterState(),
    val pinnedNotes: List<NoteWithDetails> = emptyList(),
    val otherNotes: List<NoteWithDetails> = emptyList(),
    val allTags: List<TagEntity> = emptyList(),
    val tagTree: List<TagTreeNode> = emptyList(),
    val tagBreadcrumbs: Map<String, String> = emptyMap(),
    val selectedNoteIds: Set<String> = emptySet(),
    val preferences: UserPreferences = UserPreferences(),
    val driveSyncStatus: DriveSyncStatus = DriveSyncStatus.Disconnected,
    val totalActiveNotes: Int = 0,
    val dirtyNotesCount: Int = 0,
    val vaultSessionUnlocked: Boolean = false,
    /** Synced, syncing, waiting, offline…, for the sync button and the sync screen. */
    val syncOverview: AutoSync.Overview = AutoSync.overview(
        connected = false, syncing = false, online = true, pending = 0, failed = false,
    ),
    /** True while a manual sync (pull-to-sync or top-right tap) is refreshing the token or syncing. */
    val isManualSyncing: Boolean = false,
)

sealed class TakeoutUiState {
    data object Idle : TakeoutUiState()
    data object Importing : TakeoutUiState()
    /** Downloading a Takeout archive from Google Drive; [total] is 0 when unknown. */
    data class Downloading(val name: String, val done: Long, val total: Long) : TakeoutUiState()
    data class Success(val summary: TakeoutImportSummary) : TakeoutUiState()
    data class Error(val message: String) : TakeoutUiState()
}

data class UiEvent(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

/** Text spoken in a note's voice recordings, for search. */
fun voiceTranscriptText(details: NoteWithDetails): String =
    details.attachments
        .filter { it.type == AttachmentType.VOICE && it.transcript.isNotBlank() }
        .joinToString(" ") { it.transcript }

private const val SHARED_LIST_POLL_MS = 30_000L


class MyKeepViewModel(
    val repository: NotesRepository,
    val preferencesRepository: UserPreferencesRepository,
    val driveSyncManager: GoogleDriveSyncManager,
    val takeoutEngine: TakeoutImportEngine,
    val locationManager: LocationReminderManager,
    private val appContext: Context,
    val quickCapture: QuickCaptureController = QuickCaptureController(
        repository = repository,
        appContext = appContext,
        linkPreviewFetcher = OkHttpLinkPreviewFetcher(),
        textRecognizer = MlKitImageTextRecognizer(appContext),
    ),
) : ViewModel() {

    private val _filterState = MutableStateFlow(HomeFilterState())
    val filterState: StateFlow<HomeFilterState> = _filterState.asStateFlow()

    private val _selectedNoteIds = MutableStateFlow<Set<String>>(emptySet())
    /** Whether the vault is open. Shared with the notes repository, which decrypts while it is. */
    private val _vaultUnlocked: StateFlow<Boolean> = VaultSession.state
        .map { it.unlocked }
        .stateIn(viewModelScope, SharingStarted.Eagerly, VaultSession.isUnlocked)

    private val _takeoutState = MutableStateFlow<TakeoutUiState>(TakeoutUiState.Idle)
    val takeoutState: StateFlow<TakeoutUiState> = _takeoutState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val _noteToOpen = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Notes the app should navigate to (e.g. the original when a duplicate was rejected). */
    val noteToOpen: SharedFlow<String> = _noteToOpen.asSharedFlow()

    fun requestOpenNote(noteId: String) {
        _noteToOpen.tryEmit(noteId)
    }

    /**
     * Rejects a newly created note whose content is identical (same SHA-256) to an existing note:
     * the new copy is deleted and the user is warned, with a button to open the original.
     * Returns the original's id when the note was rejected.
     */
    suspend fun rejectIfDuplicate(noteId: String): String? {
        val wasSynced = repository.getNoteOnce(noteId)?.note?.isDirty == false
        val existing = repository.rejectIfExactDuplicate(noteId) ?: return null
        if (wasSynced) preferencesRepository.addSyncTombstones(listOf(noteId))
        val name = existing.note.title.ifBlank { existing.note.body.lineSequence().firstOrNull().orEmpty().take(40) }
            .ifBlank { "an existing note" }
        emitMessage(
            message = "Not saved: identical to \u201c$name\u201d",
            actionLabel = "Open",
            onAction = { requestOpenNote(existing.note.id) },
        )
        return existing.note.id
    }

    /** Saves a new note's edits, then rejects it if it duplicates an existing note. Survives leaving the screen. */
    fun saveNewNoteAndCheckDuplicate(
        note: NoteEntity,
        checklistItems: List<ChecklistItemEntity>,
        label: String,
        forceVersion: Boolean = false,
        previousTitleForLinks: String? = null,
        onRejected: () -> Unit = {},
    ) {
        viewModelScope.launch {
            repository.saveNoteEdits(
                note = note,
                checklistItems = checklistItems,
                recordVersion = true,
                versionLabel = label,
                forceVersion = forceVersion,
                rewriteLinks = true,
                previousTitleForLinks = previousTitleForLinks,
            )
            if (rejectIfDuplicate(note.id) != null) onRejected()
        }
    }

    /** Persists edits safely in [viewModelScope] when exiting a note so navigation never cancels the save. */
    fun saveEditsOnExit(
        note: NoteEntity,
        checklistItems: List<ChecklistItemEntity>,
        label: String = "Saved on exit",
        forceVersion: Boolean = false,
        previousTitleForLinks: String? = null,
    ) {
        viewModelScope.launch {
            repository.saveNoteEdits(
                note = note,
                checklistItems = checklistItems,
                recordVersion = true,
                versionLabel = label,
                forceVersion = forceVersion,
                rewriteLinks = true,
                previousTitleForLinks = previousTitleForLinks,
            )
        }
    }

    /** Flushes an in-progress EDIT draft safely in [viewModelScope] when needed. */
    fun saveDraftInBackground(note: NoteEntity, checklistItems: List<ChecklistItemEntity>) {
        viewModelScope.launch {
            repository.saveNoteEdits(
                note = note,
                checklistItems = checklistItems,
                recordVersion = false,
                rewriteLinks = false,
            )
            autoSync.flushIfBackgrounded()
        }
    }

    val templatesFlow: StateFlow<List<NoteTemplateEntity>> = repository.templatesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val snippetsFlow: StateFlow<List<com.example.domain.KnowledgeTools.TextSnippet>> =
        preferencesRepository.snippetsFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            com.example.domain.KnowledgeTools.BUILT_IN_SNIPPETS,
        )

    fun saveSnippet(snippet: com.example.domain.KnowledgeTools.TextSnippet) {
        viewModelScope.launch {
            preferencesRepository.saveSnippet(snippet)
            emitMessage("Snippet saved")
        }
    }

    fun deleteSnippet(id: String) {
        viewModelScope.launch {
            preferencesRepository.deleteSnippet(id)
            emitMessage("Snippet deleted")
        }
    }

    val syncLogsFlow: StateFlow<List<CrossAppSyncLogEntity>> = repository.syncLogsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Keeps notes in step with Drive on its own: a few seconds after each edit, when the app comes
     * to the front, every couple of minutes while it's open, when the phone is back online, with
     * retries after a failure, and in the background with WorkManager.
     */
    val autoSync = DriveAutoSync(viewModelScope, appContext, driveSyncManager, repository, preferencesRepository)
    private val _isManualSyncing = MutableStateFlow(false)

    val homeUiState: StateFlow<HomeUiState> = combine(
        repository.allNotesFlow,
        repository.allTagsFlow,
        _filterState,
        _selectedNoteIds,
        preferencesRepository.preferencesFlow,
    ) { notes, tags, filter, selectedIds, prefs ->
        buildHomeState(
            notes = notes,
            tags = tags,
            filter = filter,
            selectedIds = selectedIds,
            prefs = prefs,
            syncStatus = driveSyncManager.syncStatus.value,
            vaultUnlocked = VaultSession.isUnlocked,
        )
    }.combine(driveSyncManager.syncStatus) { state, syncStatus ->
        state.copy(driveSyncStatus = syncStatus)
    }.combine(_vaultUnlocked) { state, unlocked ->
        state.copy(vaultSessionUnlocked = unlocked)
    }.combine(combine(autoSync.online, autoSync.needsSignIn, _isManualSyncing) { online, signIn, manual -> Triple(online, signIn, manual) }) { state, (online, needsSignIn, manualSyncing) ->
        val status = state.driveSyncStatus
        state.copy(
            isManualSyncing = manualSyncing,
            syncOverview = AutoSync.overview(
                connected = state.preferences.signedInEmail != null ||
                    (status !is DriveSyncStatus.Disconnected && status !is DriveSyncStatus.SetupRequired),
                syncing = status is DriveSyncStatus.Syncing || manualSyncing,
                online = online,
                pending = state.dirtyNotesCount,
                failed = status is DriveSyncStatus.Error,
                needsSignIn = needsSignIn,
            ),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        viewModelScope.launch {
            repository.ensureBuiltInTemplatesSeeded()
        }
        autoSync.start()
        viewModelScope.launch {
            runAutoArchiveIfDue()
        }
        WhenDoneRunner.schedule(appContext)
        viewModelScope.launch {
            // Any change that finishes a note (last item ticked, expiry passed) runs its when-done action.
            repository.allNotesFlow.collect { notes ->
                val now = System.currentTimeMillis()
                val anyDue = notes.any { d ->
                    WhenDone.isDue(d, now) || (!d.note.isTrashed && (d.note.destructAt ?: Long.MAX_VALUE) <= now)
                }
                if (anyDue) runWhenDoneSweep(now)
            }
        }
    }

    // When done: keep, archive or self-destruct
    private val whenDoneRunner by lazy { WhenDoneRunner(appContext, repository.rawDao) }
    private val whenDoneMutex = Mutex()

    suspend fun runWhenDoneSweep(nowMillis: Long = System.currentTimeMillis()) {
        val events = whenDoneMutex.withLock { whenDoneRunner.sweep(nowMillis) }
        events.forEach(::announceWhenDone)
    }

    private fun announceWhenDone(event: WhenDoneRunner.Event) {
        val note = event.note
        val name = if (note.isPrivate) "A protected note" else "“${note.title.ifBlank { "Untitled note" }}”"
        when (event) {
            is WhenDoneRunner.Event.Archived -> emitMessage("$name is done and archived", "Undo") {
                viewModelScope.launch { repository.rawDao.setArchivedKeepingEditDate(listOf(note.id), false) }
            }
            is WhenDoneRunner.Event.CountdownStarted -> emitMessage("$name is done. It self-destructs in 24 h", "Keep") {
                keepNote(note.id)
            }
            is WhenDoneRunner.Event.AskedFirst -> emitMessage("$name is done. Move it to Trash?", "Move to Trash") {
                viewModelScope.launch { whenDoneRunner.confirmTrash(note.id) }
            }
            is WhenDoneRunner.Event.Trashed -> emitMessage("$name self-destructed and is in Trash", "Restore") {
                restoreFromTrash(note.id)
            }
        }
    }

    /** Sets what happens when the note is done, and optionally a date after which it counts as done. */
    fun setWhenDone(noteId: String, choice: WhenDone.Choice, expiresAt: Long?) {
        viewModelScope.launch {
            repository.rawDao.setWhenDone(noteId, choice.storedValue, expiresAt.takeIf { choice != WhenDone.Choice.KEEP })
            emitMessage(
                when (choice) {
                    WhenDone.Choice.KEEP -> "When done: keep the note"
                    WhenDone.Choice.ARCHIVE -> "Archives when done"
                    WhenDone.Choice.SELF_DESTRUCT -> "Self-destructs when done (moves to Trash after 24 h)"
                }
            )
        }
    }

    /** Marks a note done now, as the reminder's Done button does. */
    fun markNoteDone(noteId: String) {
        viewModelScope.launch {
            val event = whenDoneMutex.withLock { whenDoneRunner.markDone(noteId) }
            if (event != null) announceWhenDone(event) else emitMessage("Marked done")
        }
    }

    /** Cancels a self-destruct countdown. */
    fun keepNote(noteId: String) {
        viewModelScope.launch {
            whenDoneRunner.keep(noteId)
            emitMessage("Kept. It won't self-destruct")
        }
    }

    /**
     * Archives notes that haven't been opened for the chosen number of months. Runs at most once
     * a day, when the app starts, and offers Undo.
     */
    suspend fun runAutoArchiveIfDue(nowMillis: Long = System.currentTimeMillis()) {
        val prefs = preferencesRepository.preferencesFlow.first()
        if (prefs.autoArchiveMonths <= 0) return
        if (nowMillis - prefs.autoArchiveLastRunAt < AutoArchive.DAY_MILLIS) return
        preferencesRepository.setAutoArchiveLastRunAt(nowMillis)
        val archived = repository.autoArchiveStaleNotes(prefs.autoArchiveMonths, nowMillis)
        if (archived.isNotEmpty()) {
            // At app start the snackbar host may not be listening yet; wait briefly so the
            // message and its Undo aren't dropped.
            withTimeoutOrNull(10_000) { _events.subscriptionCount.first { it > 0 } }
            emitMessage(
                message = "Archived ${archived.size} note(s) you haven't opened in ${prefs.autoArchiveMonths} months",
                actionLabel = "Undo",
                onAction = { viewModelScope.launch { repository.undoAutoArchive(archived) } },
            )
        }
    }

    fun setAutoArchiveMonths(months: Int) {
        viewModelScope.launch {
            preferencesRepository.setAutoArchiveMonths(months)
            // Run straight away so the setting visibly takes effect.
            preferencesRepository.setAutoArchiveLastRunAt(0L)
            if (months > 0) {
                runAutoArchiveIfDue()
            }
        }
    }

    fun markNoteOpened(noteId: String) {
        viewModelScope.launch { repository.markNoteOpened(noteId) }
    }

    private val recurringResetMutex = Mutex()

    /** Resets recurring notes whose time has come. Called whenever the app comes to the foreground. */
    fun runDueRecurringResets() {
        viewModelScope.launch {
            recurringResetMutex.withLock {
                val reset = repository.processDueRecurringResets()
                if (reset.isNotEmpty()) {
                    emitMessage(if (reset.size == 1) "1 recurring note was reset" else "${reset.size} recurring notes were reset")
                }
            }
        }
    }

    fun setRecurrence(noteId: String, recurrence: Recurrence?) {
        viewModelScope.launch {
            repository.setRecurrence(noteId, recurrence)
            emitMessage(recurrence?.describe() ?: "This note no longer repeats")
        }
    }

    fun resetRecurringNoteNow(noteId: String) {
        viewModelScope.launch {
            repository.resetRecurringNoteNow(noteId)
            emitMessage("Note reset")
        }
    }

    fun setMoveCheckedToBottom(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setMoveCheckedToBottom(enabled) }
    }

    fun toggleChecklistItem(noteId: String, itemId: String) {
        viewModelScope.launch {
            repository.toggleChecklistItem(noteId, itemId, homeUiState.value.preferences.moveCheckedToBottom)
        }
    }

    fun sortChecklistByAisle(noteId: String) {
        viewModelScope.launch {
            val previous = repository.sortByAisle(noteId)
            emitMessage("Sorted by aisle", actionLabel = "Undo") {
                viewModelScope.launch { repository.restoreChecklistSnapshot(noteId, previous) }
            }
        }
    }

    suspend fun findDuplicateNotes(): List<DuplicateFinder.DuplicateGroup> =
        withContext(Dispatchers.Default) { repository.findDuplicateNotes() }

    suspend fun mergeDuplicates(primaryId: String, duplicateIds: List<String>): Boolean {
        val undo = repository.mergeNotes(primaryId, duplicateIds) ?: return false
        val count = undo.trashedNoteIds.size
        emitMessage(
            message = if (count == 1) "Merged 1 note, the copy is in Trash" else "Merged $count notes, the copies are in Trash",
            actionLabel = "Undo",
        ) { viewModelScope.launch { repository.undoMerge(undo) } }
        return true
    }

    suspend fun suggestMerges(): List<com.example.domain.MergeSuggestions.Suggestion> =
        withContext(Dispatchers.Default) { repository.suggestMerges() }

    /** Smart merge: one new note from [noteIds]; returns its id, or null if fewer than two notes remain. */
    suspend fun mergeIntoNewNote(noteIds: List<String>, title: String, keepOriginals: Boolean): String? {
        val undo = repository.mergeIntoNewNote(noteIds, title, keepOriginals) ?: return null
        val count = noteIds.distinct().size
        emitMessage(
            message = if (keepOriginals) "Merged $count notes into a new note" else "Merged $count notes; the originals are in Trash",
            actionLabel = "Undo",
        ) {
            viewModelScope.launch {
                repository.undoSmartMerge(undo)
                preferencesRepository.addSyncTombstones(listOf(undo.mergedNoteId))
            }
        }
        return undo.mergedNoteId
    }

    /** Merges the notes selected on the home screen (see the selection bar's menu). */
    fun mergeSelected(title: String, keepOriginals: Boolean) {
        val ids = _selectedNoteIds.value.toList()
        if (ids.size < 2) return
        viewModelScope.launch {
            if (ids.any { repository.getNoteOnce(it)?.note?.isPrivate == true }) {
                emitMessage("Locked and password-protected notes can't be merged")
                return@launch
            }
            val newId = mergeIntoNewNote(ids, title, keepOriginals) ?: return@launch
            _selectedNoteIds.value = emptySet()
            requestOpenNote(newId)
        }
    }

    fun hasCalendarReadPermission(): Boolean = MeetingNotesFromCalendar.hasReadPermission(appContext)

    suspend fun findMeetingsForNotes(): List<MeetingEvent> =
        withContext(Dispatchers.IO) { MeetingNotesFromCalendar.findRelevantEvents(appContext) }

    suspend fun createMeetingNote(event: MeetingEvent): String =
        repository.createMeetingNote(MeetingNotesFromCalendar.buildDraft(event))

    /** Ticks an open checklist item or Markdown task directly from the Open Tasks inbox, with Undo. */
    fun tickOpenTask(task: com.example.domain.ProductivityTools.OpenTask) {
        viewModelScope.launch {
            val d = repository.getNoteOnce(task.noteId) ?: return@launch
            if (d.note.isTrashed || d.note.isPrivate) return@launch
            val beforeNote = d.note
            val beforeItems = d.sortedChecklist
            when (task.kind) {
                com.example.domain.ProductivityTools.TaskKind.CHECKLIST -> {
                    val itemId = task.itemId ?: return@launch
                    val nextItems = beforeItems.map { if (it.id == itemId) it.copy(isChecked = true) else it }
                    repository.saveNoteEdits(beforeNote, nextItems, recordVersion = true, versionLabel = "Ticked task from Open tasks")
                }
                com.example.domain.ProductivityTools.TaskKind.MARKDOWN -> {
                    val idx = task.lineIndex ?: return@launch
                    val nextBody = com.example.domain.ProductivityTools.tickMarkdownTaskLine(beforeNote.body, idx)
                    if (nextBody == beforeNote.body) return@launch
                    repository.saveNoteEdits(beforeNote.copy(body = nextBody), beforeItems, recordVersion = true, versionLabel = "Ticked task from Open tasks")
                }
            }
            emitMessage("Done: ${task.text.take(60)}", "Undo") {
                viewModelScope.launch {
                    repository.saveNoteEdits(beforeNote, beforeItems, recordVersion = true, versionLabel = "Undid ticked task")
                }
            }
        }
    }

    private fun buildHomeState(
        notes: List<NoteWithDetails>,
        tags: List<TagEntity>,
        filter: HomeFilterState,
        selectedIds: Set<String>,
        prefs: UserPreferences,
        syncStatus: DriveSyncStatus,
        vaultUnlocked: Boolean,
    ): HomeUiState {
        val activeNotes = notes.filter { !it.note.isTrashed && !it.note.isArchived }
        val tagMap = tags.associateBy { it.id }
        val breadcrumbs = tags.associate { it.id to NotesRepository.breadcrumbForTag(it.id, tagMap) }
        val tagTree = NotesRepository.buildTagTree(tags, activeNotes)

        val matchingTagIds: Set<String>? = filter.selectedTagId?.let { rootId ->
            if (filter.includeSubTags) NotesRepository.collectDescendantTagIds(rootId, tags) else setOf(rootId)
        }

        // "> theme" searches commands only (search everywhere), so it filters no notes.
        val searchText = if (com.example.ui.AppCommands.commandsOnly(filter.searchQuery)) "" else filter.searchQuery
        val parsedSearch = com.example.domain.Insights.parseSearch(searchText)
        val sectionFiltered = if (parsedSearch.everywhere && !parsedSearch.isEmpty) notes else when (filter.section) {
            NavSection.NOTES -> notes.filter { !it.note.isTrashed && !it.note.isArchived }
            NavSection.REMINDERS -> notes.filter {
                !it.note.isTrashed && (it.note.reminderTimeMillis != null || it.hasLocation)
            }
            NavSection.ARCHIVE -> notes.filter { !it.note.isTrashed && it.note.isArchived }
            NavSection.TRASH -> notes.filter { it.note.isTrashed }
        }

        val query = searchText.trim().lowercase()
        val filtered = sectionFiltered.filter { details ->
            val tagMatch = matchingTagIds == null || details.tags.any { it.id in matchingTagIds }
            val colorMatch = filter.colorFilter == null || details.note.colorKey == filter.colorFilter
            val typeMatch = when (filter.typeFilter) {
                NoteTypeFilter.ALL -> true
                NoteTypeFilter.CHECKLISTS -> details.note.noteType == NoteType.CHECKLIST || details.checklistItems.isNotEmpty()
                NoteTypeFilter.REMINDERS -> details.note.reminderTimeMillis != null || details.hasLocation
                NoteTypeFilter.LOCATIONS -> details.hasLocation
                NoteTypeFilter.IMAGES -> details.attachments.any { it.type == AttachmentType.IMAGE }
                NoteTypeFilter.DRAWINGS -> details.attachments.any { it.type == AttachmentType.DRAWING }
                NoteTypeFilter.VOICE -> details.attachments.any { it.type == AttachmentType.VOICE }
                NoteTypeFilter.LINKS -> details.attachments.any { it.type == AttachmentType.LINK_PREVIEW }
                NoteTypeFilter.LOCKED -> details.note.isLocked
                NoteTypeFilter.FILES -> details.attachments.any { it.type == AttachmentType.DOCUMENT }
            }
            val dateMatch = filter.dateRange.contains(details.note.createdAt)
            val queryMatch = if (query.isEmpty()) {
                true
            } else {
                // Every word must appear somewhere; "quoted phrases" must appear as written; in:all searches Archive and Trash too.
                val hidden = details.note.isLocked && !vaultUnlocked
                val tagText = details.tags.joinToString(" ") { breadcrumbs[it.id] ?: it.name }
                val searchable = if (hidden) {
                    com.example.domain.INote(id = details.note.id, title = details.note.title)
                } else {
                    com.example.domain.INote.from(details)
                }
                parsedSearch.isEmpty || com.example.domain.Insights.matchesSearch(searchable, parsedSearch, tagText)
            }
            tagMatch && colorMatch && typeMatch && dateMatch && queryMatch
        }

        val ordered = if (filter.customOrder) {
            filtered.sortedWith(compareBy<NoteWithDetails> { it.note.manualOrder }.thenByDescending { it.note.updatedAt })
        } else {
            filtered
        }
        val tagId = filter.selectedTagId
        val (pinned, others) = if (filter.section == NavSection.NOTES && tagId != null) {
            // Inside a tag, its own pins come first (a note can be pinned in one tag and not another).
            ordered.partition { tagId in it.note.pinnedTagIds }
        } else if (filter.section == NavSection.NOTES) {
            ordered.partition { it.note.isPinned }
        } else {
            emptyList<NoteWithDetails>() to ordered
        }

        return HomeUiState(
            filter = filter,
            pinnedNotes = pinned,
            otherNotes = others,
            allTags = tags,
            tagTree = tagTree,
            tagBreadcrumbs = breadcrumbs,
            selectedNoteIds = selectedIds.filter { id -> notes.any { it.note.id == id } }.toSet(),
            preferences = prefs,
            driveSyncStatus = syncStatus,
            totalActiveNotes = activeNotes.size,
            dirtyNotesCount = notes.count { it.note.isDirty },
            vaultSessionUnlocked = vaultUnlocked,
        )
    }

    fun emitMessage(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        _events.tryEmit(UiEvent(message, actionLabel, onAction))
    }

    // Filters & layout
    fun setSection(section: NavSection) {
        _selectedNoteIds.value = emptySet()
        _filterState.value = _filterState.value.copy(
            section = section,
            selectedTagId = if (section != NavSection.NOTES) null else _filterState.value.selectedTagId,
        )
    }

    fun setSearchQuery(query: String) {
        _filterState.value = _filterState.value.copy(searchQuery = query)
    }

    fun setTypeFilter(typeFilter: NoteTypeFilter) {
        _filterState.value = _filterState.value.copy(typeFilter = typeFilter)
    }

    fun setColorFilter(colorKey: String?) {
        _filterState.value = _filterState.value.copy(
            colorFilter = if (_filterState.value.colorFilter == colorKey) null else colorKey
        )
    }

    /** Sets the home colour filter directly without toggling (used by the AI assistant). */
    fun applyColorFilter(colorKey: String?) {
        _filterState.value = _filterState.value.copy(
            section = NavSection.NOTES,
            colorFilter = colorKey,
        )
    }

    fun selectTagFilter(tagId: String?) {
        _filterState.value = _filterState.value.copy(
            section = NavSection.NOTES,
            selectedTagId = tagId,
        )
    }

    fun toggleIncludeSubTags() {
        _filterState.value = _filterState.value.copy(includeSubTags = !_filterState.value.includeSubTags)
    }

    fun toggleLayoutMode() {
        viewModelScope.launch {
            preferencesRepository.setGridLayout(!homeUiState.value.preferences.isGridLayout)
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setLockCheckboxesInReadMode(locked: Boolean) {
        viewModelScope.launch { preferencesRepository.setLockCheckboxesInReadMode(locked) }
    }

    fun setAutoSyncCalendar(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoSyncCalendar(enabled) }
    }

    fun setAutoSyncTasks(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setAutoSyncTasks(enabled) }
    }

    private val _keyboardCommands = MutableSharedFlow<Char>(extraBufferCapacity = 4)
    /** Ctrl+K / N / L / T from a hardware keyboard: switcher, new note, new list, today's note. */
    val keyboardCommands: SharedFlow<Char> = _keyboardCommands.asSharedFlow()
    fun keyboardCommand(key: Char) { _keyboardCommands.tryEmit(key) }

    // Time savers: saved searches, daily note, quick switcher, bulk reminders and vault
    /** Every note (all sections), for the quick switcher. */
    val allNotes: StateFlow<List<NoteWithDetails>> = repository.allNotesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setDateRange(range: com.example.domain.DateRange) {
        _filterState.value = _filterState.value.copy(dateRange = range)
    }

    fun clearFilters() {
        _filterState.value = _filterState.value.copy(
            searchQuery = "", typeFilter = NoteTypeFilter.ALL, colorFilter = null, selectedTagId = null,
            dateRange = com.example.domain.DateRange.ANY,
        )
    }

    /** A name for the current filters, offered when saving them. */
    fun suggestSearchName(): String {
        val f = _filterState.value
        val state = homeUiState.value
        return com.example.domain.SavedSearch.suggestName(
            query = f.searchQuery,
            typeLabel = f.typeFilter.takeIf { it != NoteTypeFilter.ALL }?.label,
            colorLabel = f.colorFilter?.let { key -> com.example.ui.theme.NoteColorTint.entries.firstOrNull { it.key == key }?.displayName ?: key },
            tagLabel = f.selectedTagId?.let { state.tagBreadcrumbs[it] },
            date = f.dateRange,
        )
    }

    fun saveCurrentSearch(name: String) {
        val f = _filterState.value
        viewModelScope.launch {
            val list = preferencesRepository.preferencesFlow.first().savedSearches
            preferencesRepository.setSavedSearches(
                list + com.example.domain.SavedSearch(
                    name = name.trim().take(60).ifBlank { "My search" },
                    query = f.searchQuery.trim(), type = f.typeFilter.name, color = f.colorFilter,
                    tagId = f.selectedTagId, date = f.dateRange,
                ),
            )
            emitMessage("Search saved. It appears first in the filter bar.")
        }
    }

    fun applySavedSearch(s: com.example.domain.SavedSearch) {
        val tags = homeUiState.value.allTags
        _filterState.value = _filterState.value.copy(
            section = if (_filterState.value.section == NavSection.TRASH) NavSection.NOTES else _filterState.value.section,
            searchQuery = s.query,
            typeFilter = NoteTypeFilter.entries.firstOrNull { it.name == s.type } ?: NoteTypeFilter.ALL,
            colorFilter = s.color,
            selectedTagId = s.tagId?.takeIf { id -> tags.any { it.id == id } },
            dateRange = s.date,
        )
    }

    fun deleteSavedSearch(id: String) {
        viewModelScope.launch {
            val list = preferencesRepository.preferencesFlow.first().savedSearches
            preferencesRepository.setSavedSearches(list.filterNot { it.id == id })
        }
    }

    /**
     * Today's daily note: opens it when it exists, otherwise creates a checklist titled with the
     * date that starts with the unticked items of the latest earlier daily note. Returns its id.
     */
    suspend fun openOrCreateDailyNote(now: Long = System.currentTimeMillis()): String {
        val all = repository.getAllNotesOnce()
        com.example.domain.DailyNote.findToday(all, now)?.let { return it.note.id }
        val carried = com.example.domain.DailyNote.carryOver(com.example.domain.DailyNote.previous(all, now), "")
        val id = repository.createNote(
            title = com.example.domain.DailyNote.title(now),
            noteType = NoteType.CHECKLIST,
            checklistItems = carried.map { ChecklistSnapshotItem(it.text, false, it.indentLevel) },
            sourceFingerprint = com.example.domain.DailyNote.key(now),
        )
        if (carried.isNotEmpty()) {
            emitMessage("Carried over ${carried.size} unticked item${if (carried.size == 1) "" else "s"} from your last daily note")
        }
        return id
    }

    fun selectAllVisible() {
        val state = homeUiState.value
        _selectedNoteIds.value = (state.pinnedNotes + state.otherNotes).map { it.note.id }.toSet()
    }

    /** Sets (or clears, with null) the same reminder on every selected note. */
    fun bulkSetReminder(triggerAtMillis: Long?) {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            val changed = repository.setReminderTime(ids, triggerAtMillis)
            changed.forEach { n ->
                if (triggerAtMillis != null) {
                    locationManager.scheduleTimeReminder(n.id, n.title, n.body.take(120), triggerAtMillis)
                } else {
                    locationManager.cancelTimeReminder(n.id)
                }
            }
            clearSelection()
            emitMessage(
                if (triggerAtMillis == null) "Reminders removed from ${changed.size} note(s)" else "Reminder set on ${changed.size} note(s)",
            )
        }
    }

    /** Moves the selected notes into the vault, or out of it. */
    fun bulkLockSelected(locked: Boolean) {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            val prefs = preferencesRepository.preferencesFlow.first()
            if (locked && !prefs.hasVaultPin) {
                emitMessage("Set up the Private Vault first (menu › Private vault)")
                return@launch
            }
            val notes = repository.getAllNotesOnce().filter { it.note.id in ids && !it.note.isSensitive && it.note.isLocked != locked }
            val applied = repository.updateNoteFlags(notes.map { it.note.id }, isLocked = locked, isPinned = if (locked) false else null)
            clearSelection()
            emitMessage(
                when {
                    !applied -> "Unlock the vault first to take notes out of it."
                    locked -> "${notes.size} note(s) moved to the Private Vault"
                    else -> "${notes.size} note(s) removed from the vault"
                }
            )
        }
    }

    // Multi-select bulk actions
    fun toggleNoteSelection(noteId: String) {
        val current = _selectedNoteIds.value
        _selectedNoteIds.value = if (noteId in current) current - noteId else current + noteId
    }

    fun clearSelection() {
        _selectedNoteIds.value = emptySet()
    }

    fun bulkPinSelected() {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            val anyUnpinned = (homeUiState.value.pinnedNotes + homeUiState.value.otherNotes)
                .filter { it.note.id in ids }
                .any { !it.note.isPinned }
            repository.updateNoteFlags(ids, isPinned = anyUnpinned)
            clearSelection()
            emitMessage(if (anyUnpinned) "Pinned ${ids.size} note(s)" else "Unpinned ${ids.size} note(s)")
        }
    }

    fun bulkColorSelected(colorKey: String) {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            repository.updateNoteFlags(ids, colorKey = colorKey)
            clearSelection()
            emitMessage("Updated color for ${ids.size} note(s)")
        }
    }

    fun bulkArchiveSelected() {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        val archiving = _filterState.value.section != NavSection.ARCHIVE
        viewModelScope.launch {
            repository.updateNoteFlags(ids, isArchived = archiving, isPinned = if (archiving) false else null)
            clearSelection()
            emitMessage(
                message = if (archiving) "Archived ${ids.size} note(s)" else "Unarchived ${ids.size} note(s)",
                actionLabel = "Undo",
                onAction = {
                    viewModelScope.launch { repository.updateNoteFlags(ids, isArchived = !archiving) }
                }
            )
        }
    }

    fun bulkTrashSelected() {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            repository.updateNoteFlags(ids, isTrashed = true, isPinned = false)
            clearSelection()
            emitMessage(
                message = "Moved ${ids.size} note(s) to Trash",
                actionLabel = "Undo",
                onAction = {
                    viewModelScope.launch { repository.updateNoteFlags(ids, isTrashed = false) }
                }
            )
        }
    }

    fun bulkTagSelected(tagId: String) {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            repository.attachTagToNotes(ids, tagId)
            clearSelection()
            emitMessage("Applied tag to ${ids.size} note(s)")
        }
    }

    fun bulkDuplicateSelected() {
        val ids = _selectedNoteIds.value.ifEmpty { return }
        viewModelScope.launch {
            ids.forEach { repository.duplicateNote(it) }
            clearSelection()
            emitMessage("Duplicated ${ids.size} note(s)")
        }
    }

    // Note creation & lifecycle
    suspend fun createNewNote(
        title: String = "",
        body: String = "",
        noteType: String = NoteType.TEXT,
        colorKey: String = "DEFAULT",
        checklistItems: List<ChecklistSnapshotItem> = emptyList(),
    ): String {
        val activeTag = _filterState.value.selectedTagId
        return repository.createNote(
            title = title,
            body = body,
            noteType = noteType,
            colorKey = colorKey,
            checklistItems = checklistItems,
            tagIds = listOfNotNull(activeTag),
        )
    }

    suspend fun createNoteFromTemplate(template: NoteTemplateEntity): String =
        repository.createNoteFromTemplate(template)

    suspend fun captureSharedContent(
        sharedTitle: String?,
        sharedText: String?,
        sharedImageUris: List<Uri>,
    ): String {
        val options = currentCaptureOptions()
        if (options.fetchLinkPreviews && LinkPreviewParser.extractFirstUrl(sharedText) != null) {
            emitMessage("Saving link with its preview…")
        }
        val noteId = quickCapture.captureShared(
            sharedTitle = sharedTitle,
            sharedText = sharedText,
            sharedImageUris = sharedImageUris,
            options = options,
        )
        rejectIfDuplicate(noteId)?.let { return it }
        emitMessage("Saved shared content to MyKeep")
        return noteId
    }

    suspend fun copyUriToAttachment(
        noteId: String,
        uri: Uri,
        type: String,
        caption: String? = null,
    ): AttachmentEntity? =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(appContext.filesDir, "attachments").apply { mkdirs() }
                val file = File(dir, "${type.lowercase()}_${UUID.randomUUID().toString().take(8)}.jpg")
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                val att = AttachmentEntity(
                    noteId = noteId,
                    type = type,
                    localPath = file.absolutePath,
                    caption = caption ?: uri.lastPathSegment ?: "Attachment",
                    mimeType = appContext.contentResolver.getType(uri) ?: "image/jpeg",
                )
                repository.addAttachment(att)
                att
            }.getOrNull()
        }

    /** Generates a crisp square 1024x1024 QR PNG for [payload] and attaches it to [noteId]. */
    suspend fun insertReconstructedQr(noteId: String, payload: String): AttachmentEntity? =
        withContext(Dispatchers.IO) {
            val clean = payload.trim()
            if (clean.isEmpty()) return@withContext null
            val existing = repository.getNoteOnce(noteId)?.attachments.orEmpty()
            if (com.example.capture.QrPhotoTools.hasMatchingCleanQr(existing, clean)) {
                emitMessage("Clean square QR is already in this note")
                return@withContext null
            }
            val summary = com.example.capture.QrPhotoTools.describePayload(clean)
            val dir = File(appContext.filesDir, "attachments").apply { mkdirs() }
            val file = File(dir, "qr_${UUID.randomUUID().toString().take(8)}.png")
            val ok = runCatching {
                com.example.capture.QrPhotoTools.writeCleanSquareQrPng(clean, file, sizePx = 1024)
            }.getOrDefault(false)
            if (!ok || !file.exists()) {
                emitMessage("Couldn't generate clean QR image")
                return@withContext null
            }
            val att = AttachmentEntity(
                noteId = noteId,
                type = AttachmentType.IMAGE,
                localPath = file.absolutePath,
                caption = summary.caption,
                mimeType = "image/png",
                transcript = clean,
            )
            repository.addAttachment(att)
            emitMessage("Clean square QR added to note")
            att
        }

    /** A file in the attachments folder for the camera to write a new photo into. */
    fun newCameraPhotoFile(): File {
        val dir = File(appContext.filesDir, "attachments").apply { mkdirs() }
        return File(dir, "photo_${UUID.randomUUID().toString().take(8)}.jpg")
    }

    /** Attaches a photo the camera saved to [file]; deletes the file if the camera saved nothing. */
    fun attachCameraPhoto(noteId: String, file: File, saved: Boolean) {
        viewModelScope.launch {
            if (!saved || !file.isFile || file.length() == 0L) {
                file.delete()
                return@launch
            }
            repository.addAttachment(
                AttachmentEntity(
                    noteId = noteId,
                    type = AttachmentType.IMAGE,
                    localPath = file.absolutePath,
                    caption = "Photo",
                    mimeType = "image/jpeg",
                )
            )
            emitMessage("Photo attached")
        }
    }

    /** A file in the attachments folder for the camera to record a new video into. */
    fun newCameraVideoFile(): File {
        val dir = File(appContext.filesDir, "attachments").apply { mkdirs() }
        return File(dir, "video_${UUID.randomUUID().toString().take(8)}.mp4")
    }

    /**
     * Shrinks a video the camera recorded into [file] (720p, at most a minute) and attaches it to
     * [noteId], or to a new note when [noteId] is null. Returns the note's id, or null when the
     * camera saved nothing or the video is still too big to keep.
     */
    suspend fun attachCameraVideo(noteId: String?, file: File): String? {
        if (!file.isFile || file.length() == 0L) {
            file.delete()
            return null
        }
        emitMessage("Preparing video…")
        val kept = com.example.capture.compressVideo(appContext, file)
        if (kept.length() > com.example.domain.VideoLimits.MAX_BYTES) {
            kept.delete()
            emitMessage("That video is too big to keep. Try a shorter one (up to a minute).")
            return null
        }
        val info = com.example.capture.readVideoInfo(kept)
        val id = if (noteId != null) {
            val d = repository.getNoteOnce(noteId)
            if (d == null || d.note.isTrashed || d.note.isPrivate) {
                kept.delete()
                return null
            }
            repository.saveNoteEdits(d.note, d.sortedChecklist, recordVersion = true, versionLabel = "Video added", forceVersion = true)
            noteId
        } else {
            createNewNote(title = "")
        }
        repository.addAttachment(
            AttachmentEntity(
                noteId = id,
                type = AttachmentType.VIDEO,
                localPath = kept.absolutePath,
                caption = "Video",
                mimeType = "video/mp4",
                durationMs = info?.durationMs ?: 0L,
            )
        )
        emitMessage("Video attached")
        return id
    }

    /** A new note (or existing [noteId]) holding the photo the camera saved to [file]; null when it saved nothing. */
    suspend fun newNoteFromCameraPhoto(file: File, saved: Boolean, noteId: String? = null): String? {
        if (!saved || !file.isFile || file.length() == 0L) {
            file.delete()
            return null
        }
        val id = noteId ?: createNewNote(title = "")
        if (noteId != null) {
            val d = repository.getNoteOnce(noteId)
            if (d == null || d.note.isTrashed || d.note.isPrivate) {
                file.delete()
                return null
            }
            repository.saveNoteEdits(d.note, d.sortedChecklist, recordVersion = true, versionLabel = "Photo added", forceVersion = true)
        }
        repository.addAttachment(
            AttachmentEntity(
                noteId = id,
                type = AttachmentType.IMAGE,
                localPath = file.absolutePath,
                caption = "Photo",
                mimeType = "image/jpeg",
            )
        )
        if (noteId != null) emitMessage("Photo added to note")
        return id
    }

    // Quick capture: clipboard catcher, text from photos, settings
    private suspend fun currentCaptureOptions(): CaptureOptions {
        val prefs = preferencesRepository.preferencesFlow.first()
        return CaptureOptions(
            fetchLinkPreviews = prefs.linkPreviewsEnabled,
            grabImageText = prefs.grabImageTextOnShare,
        )
    }

    /**
     * Called when MyKeep gains focus. If something new was copied, offers to save it as a note.
     * [readClip] reads the clipboard only when its timestamp is newer than the one passed in.
     */
    fun checkClipboard(readClip: (lastSeenTimestamp: Long) -> ClipCandidate?, onSaved: (String) -> Unit) {
        viewModelScope.launch {
            val catcherOn = preferencesRepository.preferencesFlow.first().clipboardCatcherEnabled
            if (!catcherOn) return@launch
            val (lastFingerprint, lastTimestamp) = preferencesRepository.lastClipboardSeen()
            val clip = runCatching { readClip(lastTimestamp) }.getOrNull() ?: return@launch
            val alreadySaved = withContext(Dispatchers.Default) {
                repository.getAllNotesOnce().any { details ->
                    !details.note.isTrashed && (
                        details.note.body.trim() == clip.text ||
                            details.note.title.trim() == clip.text ||
                            details.attachments.any { it.localPath == clip.text }
                        )
                }
            }
            val offer = ClipboardOfferPolicy.shouldOffer(
                text = clip.text,
                isSensitive = false,
                lastOfferedFingerprint = lastFingerprint,
                alreadySaved = alreadySaved,
            )
            preferencesRepository.markClipboardSeen(clip.fingerprint, clip.timestamp)
            if (!offer) return@launch
            emitMessage(
                message = "Save copied text? \u201c${ClipboardOfferPolicy.preview(clip.text)}\u201d",
                actionLabel = "Save",
                onAction = {
                    viewModelScope.launch {
                        val id = quickCapture.captureClipboardText(clip.text, currentCaptureOptions())
                        val original = rejectIfDuplicate(id)
                        if (original == null) emitMessage("Saved copied text as a note")
                        onSaved(original ?: id)
                    }
                },
            )
        }
    }

    /** Makes a note (or appends to [targetNoteId]) from a photo, with the photo attached and its OCR text appended. */
    suspend fun captureTextFromPhoto(uri: Uri, targetNoteId: String? = null): String {
        if (targetNoteId != null) {
            val d = repository.getNoteOnce(targetNoteId)
            if (d != null && !d.note.isTrashed && !d.note.isPrivate) {
                val att = copyUriToAttachment(targetNoteId, uri, AttachmentType.IMAGE, caption = "Photo")
                val found = att?.let { quickCapture.recognizeAttachment(it) }
                if (!found.isNullOrBlank()) {
                    val res = com.example.domain.CaptureAppend.appendText(d, found)
                    repository.saveNoteEdits(
                        note = d.note.copy(body = res.body),
                        checklistItems = res.checklist,
                        recordVersion = true,
                        versionLabel = "Added text from photo",
                        forceVersion = true,
                    )
                    emitMessage("Added text from photo to note")
                } else {
                    emitMessage("Photo added; no text found in it")
                }
                return targetNoteId
            }
        }
        val (noteId, foundText) = quickCapture.captureTextFromPhoto(uri)
        rejectIfDuplicate(noteId)?.let { return it }
        emitMessage(if (foundText) "Copied the text from your photo" else "No text found in that photo")
        return noteId
    }

    /** Runs on-device OCR on an image attachment. Shows a message when nothing is found. */
    suspend fun recognizeAttachmentText(attachment: AttachmentEntity): String? {
        val text = quickCapture.recognizeAttachment(attachment)
        if (text == null) emitMessage("No text found in that image")
        return text
    }

    suspend fun appendImageTextToNote(noteId: String, text: String) {
        quickCapture.appendImageTextToNote(noteId, text)
        emitMessage("Added the image's text to the note")
    }

    fun setClipboardCatcherEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setClipboardCatcherEnabled(enabled) }
    }

    fun setLinkPreviewsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setLinkPreviewsEnabled(enabled) }
    }

    fun setGrabImageTextOnShare(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setGrabImageTextOnShare(enabled) }
    }

    fun restoreFromTrash(noteId: String) {
        viewModelScope.launch {
            repository.updateNoteFlags(listOf(noteId), isTrashed = false)
            emitMessage("Note restored from Trash")
        }
    }

    fun deletePermanently(noteId: String) {
        viewModelScope.launch {
            locationManager.removeArrivalGeofence(noteId)
            locationManager.cancelTimeReminder(noteId)
            repository.deleteNotePermanently(noteId)
            com.example.ai.AiDeepInsights.clearThread(appContext, noteId)
            com.example.ai.AiDeepInsights.resetSeenHistory(appContext, noteId)
            preferencesRepository.addSyncTombstones(listOf(noteId))
            emitMessage("Note permanently deleted")
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            val trashed = repository.getAllNotesOnce().filter { it.note.isTrashed }.map { it.note.id }
            repository.emptyTrash()
            trashed.forEach {
                com.example.ai.AiDeepInsights.clearThread(appContext, it)
                com.example.ai.AiDeepInsights.resetSeenHistory(appContext, it)
            }
            preferencesRepository.addSyncTombstones(trashed)
            emitMessage("Trash emptied")
        }
    }

    // Hierarchical Tags
    fun createTag(name: String, parentId: String? = null, colorHex: Long = 0xFF3E6B5C) {
        if (name.isBlank()) return
        viewModelScope.launch {
            if (name.contains("/") || name.contains(">") || name.contains("›")) {
                repository.ensureTagPath(name, colorHex)
            } else {
                repository.createTag(name, parentId, colorHex)
            }
            emitMessage("Tag \"$name\" saved")
        }
    }

    fun updateTag(tagId: String, newName: String, newParentId: String?, colorHex: Long) {
        viewModelScope.launch {
            repository.renameOrReparentTag(tagId, newName, newParentId, colorHex)
            emitMessage("Updated tag \"$newName\"")
        }
    }

    fun deleteTag(tagId: String) {
        viewModelScope.launch {
            if (_filterState.value.selectedTagId == tagId) {
                _filterState.value = _filterState.value.copy(selectedTagId = null)
            }
            repository.deleteTagSafely(tagId)
            emitMessage("Tag removed (child tags preserved)")
        }
    }

    // Location & GPS Geofence Reminder
    suspend fun resolveLocationInput(input: String): ResolvedLocation? =
        locationManager.resolveAddressOrCoordinates(input)

    suspend fun fetchCurrentGpsLocation(): ResolvedLocation? =
        locationManager.fetchCurrentLocation()

    fun attachLocationAndActivateGeofence(
        noteId: String,
        locationName: String,
        locationAddress: String,
        lat: Double?,
        lng: Double?,
        radiusMeters: Float,
        enableArrivalAlert: Boolean,
    ) {
        viewModelScope.launch {
            val details = repository.getNoteOnce(noteId) ?: return@launch
            var geofenceActive = false
            if (enableArrivalAlert && lat != null && lng != null) {
                val res = locationManager.registerArrivalGeofence(
                    noteId = noteId,
                    noteTitle = details.note.title.ifBlank { "Location Note" },
                    placeName = locationName.ifBlank { locationAddress },
                    latitude = lat,
                    longitude = lng,
                    radiusMeters = radiusMeters,
                )
                geofenceActive = res.isSuccess
                emitMessage(
                    res.getOrElse {
                        "Location saved. Grant location permission to activate GPS arrival alert."
                    }
                )
            } else {
                locationManager.removeArrivalGeofence(noteId)
                emitMessage("Location attached to note")
            }

            val updated = details.note.copy(
                locationName = locationName.ifBlank { null },
                locationAddress = locationAddress.ifBlank { null },
                locationLat = lat,
                locationLng = lng,
                locationRadiusMeters = radiusMeters,
                isGeofenceActive = geofenceActive,
            )
            repository.saveNoteEdits(updated, details.sortedChecklist, recordVersion = false)
        }
    }

    fun clearLocationFromNote(noteId: String) {
        viewModelScope.launch {
            val details = repository.getNoteOnce(noteId) ?: return@launch
            locationManager.removeArrivalGeofence(noteId)
            val updated = details.note.copy(
                locationName = null,
                locationAddress = null,
                locationLat = null,
                locationLng = null,
                isGeofenceActive = false,
            )
            repository.saveNoteEdits(updated, details.sortedChecklist, recordVersion = false)
            emitMessage("Location reminder removed")
        }
    }

    // Time Reminder & Cross-App Sync (Calendar + Task Manager)
    fun setTimeReminder(
        noteId: String,
        triggerAtMillis: Long?,
        autoPushCalendar: Boolean = homeUiState.value.preferences.autoSyncCalendar,
    ) {
        viewModelScope.launch {
            val details = repository.getNoteOnce(noteId) ?: return@launch
            val updatedNote = details.note.copy(
                reminderTimeMillis = triggerAtMillis,
                autoSyncCalendar = autoPushCalendar,
            )
            repository.saveNoteEdits(updatedNote, details.sortedChecklist, recordVersion = false)
            if (triggerAtMillis != null) {
                locationManager.scheduleTimeReminder(
                    noteId = noteId,
                    noteTitle = updatedNote.title,
                    bodyPreview = updatedNote.body.take(120),
                    triggerAtMillis = triggerAtMillis,
                )
                if (autoPushCalendar && CrossAppSyncModule.hasCalendarPermissions(appContext)) {
                    val refreshed = repository.getNoteOnce(noteId) ?: return@launch
                    pushToGoogleCalendar(refreshed)
                } else {
                    emitMessage("Reminder scheduled")
                }
            } else {
                locationManager.cancelTimeReminder(noteId)
                emitMessage("Reminder cleared")
            }
        }
    }

    fun pushToGoogleCalendar(
        details: NoteWithDetails,
        onFallbackIntent: ((Intent) -> Unit)? = null,
    ) {
        viewModelScope.launch {
            val result: CrossAppPushResult = withContext(Dispatchers.IO) {
                CrossAppSyncModule.syncNoteReminderToCalendar(appContext, details)
            }
            if (result.calendarEventId != null) {
                repository.saveNoteEdits(
                    details.note.copy(calendarEventId = result.calendarEventId),
                    details.sortedChecklist,
                    recordVersion = false,
                )
            }
            repository.logCrossAppSync(
                noteId = details.note.id,
                noteTitle = details.note.title,
                targetApp = "Google Calendar",
                status = if (result.success) "Synced" else "Dispatched",
                details = result.message,
            )
            if (result.fallbackIntent != null && onFallbackIntent != null) {
                onFallbackIntent(result.fallbackIntent)
            }
            emitMessage(result.message)
        }
    }

    fun logTaskManagerDispatch(details: NoteWithDetails) {
        viewModelScope.launch {
            val pending = details.sortedChecklist.count { !it.isChecked }
            val info = if (pending > 0) "Pushed $pending actionable checklist item(s)" else "Pushed note reminder"
            repository.logCrossAppSync(
                noteId = details.note.id,
                noteTitle = details.note.title,
                targetApp = "Device Task Manager",
                status = "Dispatched",
                details = info,
            )
            emitMessage("$info to task manager")
        }
    }

    fun runAutoCrossAppSyncBatch() {
        viewModelScope.launch {
            val notes = repository.getAllNotesOnce().filter { !it.note.isTrashed }
            val reminderNotes = notes.filter { it.note.reminderTimeMillis != null }
            var syncedCount = 0
            reminderNotes.forEach { details ->
                val result = withContext(Dispatchers.IO) {
                    CrossAppSyncModule.syncNoteReminderToCalendar(appContext, details)
                }
                if (result.success) {
                    syncedCount++
                    if (result.calendarEventId != null) {
                        repository.saveNoteEdits(
                            details.note.copy(calendarEventId = result.calendarEventId),
                            details.sortedChecklist,
                            recordVersion = false,
                        )
                    }
                    repository.logCrossAppSync(
                        noteId = details.note.id,
                        noteTitle = details.note.title,
                        targetApp = "Google Calendar",
                        status = "Synced",
                        details = result.message,
                    )
                }
            }
            if (reminderNotes.isEmpty()) {
                emitMessage("No notes with active time reminders to sync.")
            } else if (syncedCount > 0) {
                emitMessage("Synced $syncedCount reminder(s) to Google Calendar.")
            } else {
                emitMessage("Grant Calendar permission to enable automatic background Calendar sync.")
            }
        }
    }

    // Takeout Import
    fun importTakeoutUri(uri: Uri) {
        viewModelScope.launch {
            _takeoutState.value = TakeoutUiState.Importing
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // Copy to a local file first: Drive streams can fail mid-way ("Cello error").
                    val copy = TakeoutSource.copyToCache(appContext.contentResolver, uri, appContext.cacheDir)
                    try {
                        copy.file.inputStream().buffered().use { stream ->
                            if (copy.isJson) {
                                takeoutEngine.importSingleJson(stream.bufferedReader().readText(), copy.displayName)
                            } else {
                                takeoutEngine.importZipStream(stream)
                            }
                        }
                    } finally {
                        copy.file.delete()
                    }
                }
            }
            result.onSuccess { summary ->
                _takeoutState.value = TakeoutUiState.Success(summary)
                emitMessage("Imported ${summary.importedNotes} Google Keep note(s)")
            }.onFailure { err ->
                _takeoutState.value = TakeoutUiState.Error(err.localizedMessage ?: "Import failed")
            }
        }
    }

    val driveTakeout = com.example.google.drive.DriveTakeoutImport()

    /** Lists Takeout archives in Google Drive. */
    suspend fun listDriveTakeoutFiles(token: String, search: String = ""): Result<List<com.example.google.drive.DriveTakeoutFile>> =
        runCatching { driveTakeout.list(token, search) }

    /** Downloads [file] from Google Drive with progress, then imports it like a picked file. */
    fun importTakeoutFromDrive(token: String, file: com.example.google.drive.DriveTakeoutFile) {
        viewModelScope.launch {
            _takeoutState.value = TakeoutUiState.Downloading(file.name, 0, file.size)
            val dest = File(appContext.cacheDir, "drive_takeout_${System.currentTimeMillis()}${if (file.isJson) ".json" else ".zip"}")
            val result = runCatching {
                driveTakeout.download(token, file, dest) { done, total ->
                    _takeoutState.value = TakeoutUiState.Downloading(file.name, done, total)
                }
                _takeoutState.value = TakeoutUiState.Importing
                withContext(Dispatchers.IO) {
                    dest.inputStream().buffered().use { stream ->
                        if (file.isJson) takeoutEngine.importSingleJson(stream.bufferedReader().readText(), file.name)
                        else takeoutEngine.importZipStream(stream)
                    }
                }
            }
            dest.delete()
            result.onSuccess { summary ->
                _takeoutState.value = TakeoutUiState.Success(summary)
                emitMessage("Imported ${summary.importedNotes} Google Keep note(s)")
            }.onFailure { err ->
                _takeoutState.value = TakeoutUiState.Error(err.localizedMessage ?: "Import failed")
            }
        }
    }

    fun importTakeoutStreamDirect(stream: InputStream, isJson: Boolean = false) {
        viewModelScope.launch {
            _takeoutState.value = TakeoutUiState.Importing
            val summary = if (isJson) {
                takeoutEngine.importSingleJson(stream.bufferedReader().readText())
            } else {
                takeoutEngine.importZipStream(stream)
            }
            _takeoutState.value = TakeoutUiState.Success(summary)
        }
    }

    fun resetTakeoutState() {
        _takeoutState.value = TakeoutUiState.Idle
    }

    // Google sign-in and Drive AppData Sync

    /** True while the first-launch Google sign-in screen should show; null until settings load. */
    val showSignInScreen: StateFlow<Boolean?> = preferencesRepository.preferencesFlow
        .map { it.needsSignInPrompt }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Signs in with Google. [chooseAccount] opens Google's account picker so the user decides
     * which account MyKeep uses; otherwise the account signed in before is used.
     */
    fun connectGoogleDrive(
        activity: Activity,
        onResolutionRequired: (IntentSenderRequest) -> Unit,
        chooseAccount: Boolean = true,
    ) {
        driveSyncManager.requestDriveAuthorization(
            activity = activity,
            onResolutionRequired = onResolutionRequired,
            onAuthorized = { token -> onGoogleSignedIn(token) },
            onError = { err -> emitMessage(err) },
            chooseAccount = chooseAccount,
        )
    }

    fun handleDriveAuthResult(activity: Activity, data: Intent?) {
        driveSyncManager.handleAuthorizationIntent(
            activity = activity,
            data = data,
            onAuthorized = { token -> onGoogleSignedIn(token) },
            onError = { emitMessage(it) }
        )
    }

    private fun onGoogleSignedIn(token: String) {
        viewModelScope.launch {
            // Remember the account before syncing, so a failed first sync doesn't sign the user out.
            val email = driveSyncManager.signedInEmail
            preferencesRepository.updateDriveAccount(email = email ?: "Google Drive AppData Connected")
            preferencesRepository.setSignInPromptDone()
            val status = driveSyncManager.syncWithGoogleDrive(token)
            when (status) {
                is DriveSyncStatus.Synced -> emitMessage(
                    if (email != null) "Signed in as $email and synced ${status.uploadedNotes} notes"
                    else "Connected & synced ${status.uploadedNotes} notes to Google Drive"
                )
                is DriveSyncStatus.Error -> emitMessage(status.message)
                else -> Unit
            }
        }
    }

    /** The user chose to use MyKeep without a Google account; they can sign in later in Settings. */
    fun skipGoogleSignIn() {
        viewModelScope.launch { preferencesRepository.setSignInPromptDone() }
    }

    /**
     * On app start, quietly gets a fresh Drive token for the account the user signed in with
     * and syncs. Shows nothing if Google wants the user to sign in again.
     */
    fun restoreGoogleSession() {
        viewModelScope.launch {
            if (driveSyncManager.hasActiveSession()) return@launch
            val email = preferencesRepository.preferencesFlow.first().signedInEmail ?: return@launch
            val token = driveSyncManager.restoreSession(appContext, email)
            if (token == null) {
                emitMessage("Sign in to Google again in Settings to keep your notes backed up.")
                return@launch
            }
            autoSync.request()
        }
    }

    /** MyKeep came to the front: pull other devices' changes now and keep pulling while open. */
    fun onAppForeground() = autoSync.onForeground()

    /** MyKeep went to the background: unsynced changes are handed to a background sync. */
    fun onAppBackground() = autoSync.onBackground()

    fun triggerDriveSyncNow(onOpenSyncScreen: (() -> Unit)? = null) {
        if (_isManualSyncing.value) return
        viewModelScope.launch {
            _isManualSyncing.value = true
            try {
                val email = preferencesRepository.preferencesFlow.first().signedInEmail
                val outcome = runManualDriveSync(
                    online = autoSync.online.value,
                    signedInEmail = email,
                    hasActiveSession = { driveSyncManager.hasActiveSession() },
                    restoreSession = { acct -> driveSyncManager.restoreSession(appContext, acct) },
                    syncOnce = { driveSyncManager.syncWithGoogleDrive() },
                    onNeedsSignIn = { autoSync.markNeedsSignIn() },
                    onSessionRestored = { autoSync.clearNeedsSignIn() },
                )
                when (outcome) {
                    is ManualSyncOutcome.Synced -> emitMessage(
                        "Synced ${outcome.uploadedNotes} notes (${outcome.downloadedNotes} pulled)",
                    )
                    is ManualSyncOutcome.Offline -> emitMessage(
                        "You're offline. Changes will sync when back online.",
                    )
                    is ManualSyncOutcome.SignedOut -> emitMessage(
                        "Sign in to Google Drive to sync",
                        if (onOpenSyncScreen != null) "Sync" else null,
                    ) { onOpenSyncScreen?.invoke() }
                    is ManualSyncOutcome.NeedsSignIn -> emitMessage(
                        "Google Drive session expired — sign in to sync",
                        if (onOpenSyncScreen != null) "Sign in" else null,
                    ) { onOpenSyncScreen?.invoke() }
                    is ManualSyncOutcome.Error -> emitMessage(
                        outcome.message,
                        if (onOpenSyncScreen != null) "Sync" else null,
                    ) { onOpenSyncScreen?.invoke() }
                }
            } finally {
                _isManualSyncing.value = false
            }
        }
    }

    /** Signs out of Google. Notes stay on this phone. */
    fun disconnectGoogleDrive() {
        viewModelScope.launch {
            if (driveSyncManager.signedInEmail == null) {
                driveSyncManager.setSignedInAccount(preferencesRepository.preferencesFlow.first().signedInEmail)
            }
            driveSyncManager.signOut(appContext)
            preferencesRepository.updateDriveAccount(email = null)
            emitMessage("Signed out of Google. Your notes stay on this phone.")
        }
    }

    override fun onCleared() {
        // The vault key never outlives the screen that opened it.
        VaultSession.lock()
        super.onCleared()
    }

    // Vault Lock / PIN
    fun setupVaultPin(pin: String) {
        viewModelScope.launch {
            val key = try {
                preferencesRepository.setVaultPin(pin)
            } catch (e: VaultKeyMismatchException) {
                emitMessage("Your locked notes came from another device. Enter the vault PIN you use there.")
                return@launch
            }
            openVault(key)
            emitMessage("Vault PIN configured")
        }
    }

    suspend fun verifyAndUnlockVault(pin: String): Boolean {
        val wait = preferencesRepository.vaultLockoutRemainingMillis()
        if (wait > 0) {
            emitMessage("Too many wrong PINs. Try again in ${(wait + 999) / 1000}s.")
            return false
        }
        val ok = preferencesRepository.verifyVaultPin(pin)
        if (!ok) {
            val lockout = preferencesRepository.vaultLockoutRemainingMillis()
            if (lockout > 0) emitMessage("Too many wrong PINs. Vault locked for ${(lockout + 999) / 1000}s.")
            return false
        }
        val key = preferencesRepository.openVaultKey(pin)
        openVault(key)
        if (key == null) {
            emitMessage("Notes locked on another device need the vault PIN from that device.")
        }
        return true
    }

    /** Opens the vault with [key], encrypts locked notes still stored in the clear, and refreshes fingerprint unlock. */
    private suspend fun openVault(key: SecretKey?) {
        VaultSession.unlock(key)
        if (key == null) return
        repository.sealLockedNotes()
        if (preferencesRepository.preferencesFlow.first().biometricEnabled) {
            preferencesRepository.storeBiometricVaultKey(key)
        }
    }

    /** Makes a new vault recovery kit (the vault must be open) and returns its code to show once. */
    suspend fun createVaultRecoveryKit(): String? {
        val key = VaultSession.key ?: run { emitMessage("Unlock the vault first"); return null }
        return preferencesRepository.createVaultRecovery(key)
    }

    /** Opens the vault with a recovery kit code and sets [newPin]. False when the code is wrong. */
    suspend fun recoverVaultWithCode(code: String, newPin: String): Boolean {
        val key = preferencesRepository.recoverVault(code, newPin) ?: return false
        openVault(key)
        emitMessage("Vault opened. Your new PIN is set.")
        return true
    }

    fun unlockVaultViaBiometric() {
        viewModelScope.launch {
            val key = preferencesRepository.biometricVaultKey()
            if (key == null) {
                emitMessage("Enter your PIN once on this device to finish setting up fingerprint unlock.")
                return@launch
            }
            openVault(key)
            emitMessage("Vault unlocked")
        }
    }

    fun lockVaultSession() {
        VaultSession.lock()
        emitMessage("Vault locked")
    }

    fun clearVaultPin() {
        viewModelScope.launch {
            // Removing the PIN removes the key, so encrypted notes are stored readable (and still locked) first.
            if (!repository.unsealAllNotes()) {
                emitMessage("Unlock the vault first: locked notes are encrypted with your PIN.")
                return@launch
            }
            preferencesRepository.clearVaultPin()
            VaultSession.lock()
            emitMessage("Vault PIN removed")
        }
    }

    /** Locks a note in the vault (encrypting it) or takes it out (decrypting it). */
    fun setNoteLocked(noteId: String, locked: Boolean) {
        viewModelScope.launch {
            val applied = repository.updateNoteFlags(listOf(noteId), isLocked = locked)
            if (applied && locked) {
                com.example.ai.AiDeepInsights.clearThread(appContext, noteId)
                com.example.ai.AiDeepInsights.resetSeenHistory(appContext, noteId)
            }
            emitMessage(
                when {
                    !applied -> "Unlock the vault first to take this note out of it."
                    locked && VaultSession.key != null -> "Note locked and encrypted in the Private Vault"
                    locked -> "Note locked. It's encrypted the next time you unlock the vault."
                    else -> "Removed vault lock from note"
                }
            )
        }
    }

    // Sensitive notes (each with its own password)
    private val sensitiveFailures = mutableMapOf<String, Pair<Int, Long>>()

    /**
     * Opens a sensitive note with its own [password] until the note is closed. Wrong passwords
     * count towards the same back-off as the vault PIN, per note.
     */
    suspend fun openSensitiveNote(noteId: String, password: String, now: Long = System.currentTimeMillis()): Boolean {
        val (failed, until) = sensitiveFailures[noteId] ?: (0 to 0L)
        if (until > now) {
            emitMessage("Too many wrong passwords. Try again in ${(until - now + 999) / 1000}s.")
            return false
        }
        val key = repository.openSensitiveNote(noteId, password)
        if (key == null) {
            val count = failed + 1
            val lockout = PinLockoutPolicy.lockoutMillisAfter(count)
            sensitiveFailures[noteId] = count to (if (lockout > 0) now + lockout else 0L)
            if (lockout > 0) emitMessage("Too many wrong passwords. Note locked for ${(lockout + 999) / 1000}s.")
            return false
        }
        sensitiveFailures.remove(noteId)
        VaultSession.openNote(noteId, key)
        return true
    }

    fun closeSensitiveNote(noteId: String) = VaultSession.closeNote(noteId)

    // AI assistant, bring your own key (see com.example.ai). Optional: nothing shows until a key is saved.
    val aiKeys: com.example.ai.AiKeyStore = com.example.ai.AiKeyStore.get(appContext)
    val webImageKeys: com.example.capture.WebImageKeyStore = com.example.capture.WebImageKeyStore.create(appContext)

    /** Seals the unlocked AI key (+ backup key, model, efforts, Serper key) and pushes it to Google Drive appDataFolder. */
    suspend fun pushSyncedAiKey(passphrase: String): Pair<Boolean, String> {
        val payload = aiKeys.buildSyncPayload(webImageKeys.getGoogleImagesKey())
            ?: return false to "Unlock your AI key first."
        if (passphrase.length < com.example.ai.AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH) {
            return false to "Use at least ${com.example.ai.AiKeySyncCrypto.MIN_PASSPHRASE_LENGTH} characters for your AI sync passphrase."
        }
        val nextAt = maxOf(System.currentTimeMillis(), (aiKeys.state.value.remoteSyncEnvelope?.updatedAt ?: 0L) + 1L)
        val env = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.example.ai.AiKeySyncCrypto.seal(
                payload = payload,
                passphrase = passphrase,
                updatedBy = com.example.domain.DeviceName.current,
                updatedAt = nextAt,
            )
        }
        aiKeys.stageSyncUpload(env)
        val uploaded = if (driveSyncManager.hasActiveSession()) driveSyncManager.syncAiKeyFile() else false
        return true to if (uploaded) {
            "Synced encrypted AI key to Google Drive"
        } else {
            "Encrypted AI key queued — it will upload on your next Google Drive sync"
        }
    }

    /** Turns off encrypted AI key sync and removes `mykeep_ai_key.enc.json` from Google Drive appDataFolder. */
    suspend fun deleteSyncedAiKeyFromDrive(): Pair<Boolean, String> {
        aiKeys.stageRemoteDelete()
        val deleted = if (driveSyncManager.hasActiveSession()) driveSyncManager.syncAiKeyFile() else false
        return true to if (deleted) {
            "Synced AI key removed from Google Drive"
        } else {
            "Queued removal from Google Drive on your next sync"
        }
    }

    /** Applies an imported Serper Google Images key from a decrypted AI key sync payload. */
    fun applySyncedSerperKey(serperKey: String?) {
        if (serperKey != null) webImageKeys.setGoogleImagesKey(serperKey)
    }
    fun attachmentsDir(): File = File(appContext.filesDir, "attachments").apply { mkdirs() }
    private val aiPort = com.example.ai.RepositoryAiPort(
        repository,
        scheduleReminder = { noteId, at -> scheduleAiReminder(noteId, at) },
        markDone = { id -> whenDoneMutex.withLock { whenDoneRunner.markDone(id) }?.let { announceWhenDone(it) } },
        loadSearches = { preferencesRepository.preferencesFlow.first().savedSearches },
        storeSearches = { list -> preferencesRepository.setSavedSearches(list) },
        loadSettings = { aiSettings() },
        placeChanged = { id -> refreshArrivalAlert(id) },
        stopShare = { id ->
            sharedListSync.getShared(id)?.let { preferencesRepository.addStoppedSharedList(it.driveFileId) }
            sharedListSync.stopSharing(id)
        },
        syncShare = { id ->
            syncSharedLists(id)
            val failed = _sharedListErrors.value.filterKeys { id == null || it == id }.values.firstOrNull()
            if (failed != null) "Sync failed: $failed" else if (id != null) "Synced the shared list" else "Synced shared lists"
        },
        storeSetting = { name, value -> setAiSetting(name, value) },
        sync = {
            when (val status = driveSyncManager.syncWithGoogleDrive()) {
                is DriveSyncStatus.Synced -> "Synced with Google Drive"
                is DriveSyncStatus.Error -> "Sync failed: ${status.message}"
                else -> "Sync needs you to sign in with Google first (Sync screen)"
            }
        },
        onExportNotes = { format ->
            _exportToRun.tryEmit(format)
            when (format) {
                "json_backup" -> "Choose where to save your JSON backup"
                "markdown_zip" -> "Choose where to save your Markdown .zip"
                else -> "Export started"
            }
        },
        lockScreenSupported = true,
        onSetLockScreen = { noteId, pinned ->
            val d = repository.getNoteOnce(noteId)
            if (d != null && (!pinned || !d.note.isPrivate)) {
                repository.setPinnedToLockScreen(noteId, pinned)
                if (!pinned) {
                    LockScreenNotes.cancel(appContext, noteId)
                    lockScreenRendered.remove(noteId)
                }
            }
        },
        onDeleteForever = { ids -> preferencesRepository.addSyncTombstones(ids) },
    )

    /** Registers the arrival alert for a note's place when it has coordinates, or removes it. */
    private suspend fun refreshArrivalAlert(noteId: String) {
        val n = repository.getNoteOnce(noteId)?.note ?: return
        val lat = n.locationLat
        val lng = n.locationLng
        if (lat == null || lng == null) { locationManager.removeArrivalGeofence(noteId); return }
        val ok = locationManager.registerArrivalGeofence(
            noteId = noteId, noteTitle = n.title.ifBlank { "Location Note" },
            placeName = (n.locationName ?: n.locationAddress).orEmpty(), latitude = lat, longitude = lng, radiusMeters = n.locationRadiusMeters,
        ).isSuccess
        if (ok) repository.updateNote(noteId, touch = false) { it.copy(isGeofenceActive = true) }
    }

    /** The settings the assistant may change (see [com.example.ai.AiTools.SETTINGS]), as text. */
    private suspend fun aiSettings(): Map<String, String> {
        val p = preferencesRepository.preferencesFlow.first()
        fun onOff(b: Boolean) = if (b) "on" else "off"
        return linkedMapOf(
            "theme" to p.themeMode.lowercase(), "layout" to if (p.isGridLayout) "grid" else "list",
            "move_checked_to_bottom" to onOff(p.moveCheckedToBottom), "hide_previews" to onOff(p.hidePreviews),
            "spell_check" to onOff(p.spellCheck), "auto_capitalize" to onOff(p.autoCapitalize),
            "weekly_backup" to onOff(p.backupWeekly), "auto_archive_months" to p.autoArchiveMonths.toString(),
        )
    }

    /** Changes one setting from the search bar ("Theme: Dark"), by its AI settings name and value. */
    fun applySetting(name: String, value: String) {
        viewModelScope.launch {
            setAiSetting(name, value)
            emitMessage("Setting changed")
        }
    }

    /** Opens the assistant with [prompt] typed in, ready to send (search bar "Ask AI" rows). */
    fun openAiWith(prompt: String) = aiAssistant.setContext(null, prompt)

    private suspend fun setAiSetting(name: String, value: String) {
        val on = value == "on"
        when (name) {
            "theme" -> preferencesRepository.setThemeMode(value.uppercase())
            "layout" -> preferencesRepository.setGridLayout(value == "grid")
            "move_checked_to_bottom" -> preferencesRepository.setMoveCheckedToBottom(on)
            "hide_previews" -> preferencesRepository.setHidePreviews(on)
            "spell_check" -> preferencesRepository.setSpellCheck(on)
            "auto_capitalize" -> preferencesRepository.setAutoCapitalize(on)
            "weekly_backup" -> {
                preferencesRepository.setBackupWeekly(on)
                com.example.google.drive.DriveExtras.scheduleWeeklyBackup(appContext, on)
            }
            "auto_archive_months" -> setAutoArchiveMonths(value.toIntOrNull() ?: 0)
        }
    }
    val aiAssistant = com.example.ai.AiAssistantController(
        aiKeys, aiPort, viewModelScope,
        lockNote = { id -> preferencesRepository.preferencesFlow.first().hasVaultPin && repository.updateNoteFlags(listOf(id), isLocked = true) },
        onMessage = { text, noteId -> if (noteId == null) emitMessage(text) else emitMessage(text, "Open") { requestOpenNote(noteId) } },
        openScreen = { screen ->
            when (screen) {
                "notes" -> setSection(NavSection.NOTES)
                "reminders" -> setSection(NavSection.REMINDERS)
                "archive" -> setSection(NavSection.ARCHIVE)
                "trash" -> setSection(NavSection.TRASH)
            }
            _screenToOpen.tryEmit(screen)
        },
        applyColorFilter = { colorKey -> applyColorFilter(colorKey) },
        openCapture = { action -> _captureToOpen.tryEmit(action) },
    ) { requestOpenNote(it) }

    private val _screenToOpen = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** App screens the assistant asked to show (names from AiTools.SCREENS). */
    val screenToOpen: SharedFlow<String> = _screenToOpen.asSharedFlow()

    private val _captureToOpen = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Capture flows the assistant asked to open (names from AiTools.CAPTURE_ACTIONS). */
    val captureToOpen: SharedFlow<String> = _captureToOpen.asSharedFlow()

    private val _exportToRun = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Export save pickers the assistant asked to open ("json_backup" or "markdown_zip"). */
    val exportToRun: SharedFlow<String> = _exportToRun.asSharedFlow()

    private suspend fun scheduleAiReminder(noteId: String, at: Long?) {
        if (at == null) {
            locationManager.cancelTimeReminder(noteId)
            return
        }
        val n = repository.getNoteOnce(noteId)?.note ?: return
        locationManager.scheduleTimeReminder(noteId = noteId, noteTitle = n.title, bodyPreview = n.body.take(120), triggerAtMillis = at)
    }

    /** Opens the assistant about one note ("this note"), with an optional prompt ready to send. */
    fun askAiAbout(noteId: String, title: String, prompt: String = "") =
        aiAssistant.setContext(com.example.ai.AiAgent.Context(noteId, title.ifBlank { "this note" }), prompt)

    /** Keeps the note as it is now in its history, before ✨ changes it. */
    suspend fun snapshotBeforeAi(noteId: String) = repository.recordSnapshot(noteId, "Before AI")

    /** Adds tags (Parent/Child paths, created when new) to a note, for ✨ "Suggest title & tags". */
    suspend fun addTagPathsToNote(noteId: String, paths: List<String>) {
        val existing = repository.getNoteOnce(noteId)?.tags?.map { it.id }?.toSet() ?: return
        paths.mapNotNull { repository.ensureTagPath(it)?.id }.distinct().filter { it !in existing }
            .forEach { repository.toggleTagOnNote(noteId, it, attach = true) }
    }

    /** Saves a ✨ result as a new note with the same tags as the one it came from. */
    fun createNoteFromAi(title: String, body: String, items: List<String>, tagIds: List<String>) {
        viewModelScope.launch {
            val id = repository.createNote(
                title = title,
                body = body,
                noteType = if (items.isNotEmpty()) NoteType.CHECKLIST else NoteType.TEXT,
                checklistItems = items.map { com.example.data.repository.ChecklistSnapshotItem(it, false) },
                tagIds = tagIds,
            )
            repository.recordSnapshot(id, "Created by AI")
            emitMessage("Saved as a new note", actionLabel = "Open") { requestOpenNote(id) }
        }
    }

    /** Prompted journaling: a "Journal · 20 Dec 2026" note, tagged Journal, starting with today's question. */
    fun createJournalNote(question: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val tagIds = listOfNotNull(repository.ensureTagPath("Journal")?.id)
            val day = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date())
            val id = repository.createNote(title = "Journal · $day", body = "**$question**\n\n", noteType = NoteType.TEXT, tagIds = tagIds)
            onCreated(id)
        }
    }

    /** ✨ helpers (bills, medicines, services): one note per found date, each with its own reminder. */
    fun createReminderNotesFromAi(reminders: List<Pair<String, Long>>, sourceTitle: String, tagIds: List<String>) {
        viewModelScope.launch {
            reminders.forEach { (what, at) ->
                val id = repository.createNote(
                    title = what,
                    body = sourceTitle.trim().takeIf { it.isNotEmpty() }?.let { "From “$it”" }.orEmpty(),
                    noteType = NoteType.TEXT,
                    checklistItems = emptyList(),
                    tagIds = tagIds,
                )
                repository.recordSnapshot(id, "Created by AI")
                repository.setReminderTime(listOf(id), at)
                scheduleAiReminder(id, at)
            }
            emitMessage(if (reminders.size == 1) "Added 1 reminder note" else "Added ${reminders.size} reminder notes")
        }
    }

    fun setAiReminder(noteId: String, at: Long) {
        viewModelScope.launch {
            repository.setReminderTime(listOf(noteId), at)
            scheduleAiReminder(noteId, at)
            emitMessage("Reminder set")
        }
    }

    /** Makes a note sensitive: it gets its own [password] and is encrypted with its own key. */
    fun setNotePassword(noteId: String, password: String) {
        viewModelScope.launch {
            if (password.length < SensitiveNotes.MIN_PASSWORD_LENGTH) {
                emitMessage("Use at least ${SensitiveNotes.MIN_PASSWORD_LENGTH} characters.")
                return@launch
            }
            val protection = SensitiveNotes.protect(password)
            // Keep the note open on screen while its text is re-encrypted with the new key.
            VaultSession.openNote(noteId, protection.key)
            if (repository.setSensitivePassword(noteId, protection)) {
                emitMessage("Note is now sensitive. It opens only with its password.")
            } else {
                VaultSession.closeNote(noteId)
                emitMessage("Unlock the vault first to give this note a password.")
            }
        }
    }

    /** Turns a sensitive note back into an ordinary note. */
    fun removeNotePassword(noteId: String) {
        viewModelScope.launch {
            if (repository.removeSensitivePassword(noteId)) {
                VaultSession.closeNote(noteId)
                emitMessage("Password removed. This is an ordinary note again.")
            } else {
                emitMessage("Open the note with its password first.")
            }
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setBiometricEnabled(enabled)
            val key = VaultSession.key
            if (enabled && key != null) preferencesRepository.storeBiometricVaultKey(key)
        }
    }

    fun saveCustomTemplate(template: NoteTemplateEntity) {
        viewModelScope.launch {
            repository.saveCustomTemplate(template)
            emitMessage("Saved template \"${template.name}\"")
        }
    }

    fun deleteTemplate(templateId: String) {
        viewModelScope.launch {
            repository.deleteTemplate(templateId)
            emitMessage("Template removed")
        }
    }


    // ---- Pin to lock screen ----

    /** Last text posted per pinned note, so a notification is only re-posted when it changes. */
    private val lockScreenRendered = mutableMapOf<String, String>()

    private suspend fun refreshLockScreenNotes(notes: List<NoteWithDetails>) {
        val pinned = notes.filter { it.note.pinnedToLockScreen && !it.note.isTrashed }
        val pinnedIds = pinned.map { it.note.id }.toSet()
        (lockScreenRendered.keys - pinnedIds).forEach { id ->
            LockScreenNotes.cancel(appContext, id)
            lockScreenRendered.remove(id)
        }
        pinned.forEach { details ->
            val signature = details.note.title + "\u0000" + details.note.isLocked + "\u0000" +
                LockScreenNotes.renderLines(details).joinToString("\n")
            if (lockScreenRendered[details.note.id] != signature) {
                LockScreenNotes.show(appContext, details)
                lockScreenRendered[details.note.id] = signature
            }
        }
    }

    fun setPinnedToLockScreen(details: NoteWithDetails, pinned: Boolean) {
        viewModelScope.launch {
            if (pinned && details.note.isPrivate) {
                emitMessage("Vault and sensitive notes can't be shown on the lock screen.")
                return@launch
            }
            repository.setPinnedToLockScreen(details.note.id, pinned)
            if (!pinned) {
                LockScreenNotes.cancel(appContext, details.note.id)
                lockScreenRendered.remove(details.note.id)
                emitMessage("Removed from the lock screen")
            } else if (!LockScreenNotes.canPostNotifications(appContext)) {
                emitMessage("Allow notifications for MyKeep to see this note on the lock screen.")
            } else {
                emitMessage("Pinned to the lock screen")
            }
        }
    }

    // ---- Document scanning ----

    /** Attaches scanned pages to a note in page order. Returns how many were saved. */
    suspend fun addScannedPages(noteId: String, pages: List<Uri>): Int {
        var saved = 0
        pages.forEachIndexed { index, uri ->
            val att = copyUriToAttachment(
                noteId = noteId,
                uri = uri,
                type = AttachmentType.IMAGE,
                caption = "Scanned page ${index + 1}",
            )
            if (att != null) saved++
        }
        return saved
    }

    suspend fun createNoteFromScan(pages: List<Uri>, targetNoteId: String? = null): String {
        if (targetNoteId != null) {
            val d = repository.getNoteOnce(targetNoteId)
            if (d != null && !d.note.isTrashed && !d.note.isPrivate) {
                val saved = addScannedPages(targetNoteId, pages)
                repository.saveNoteEdits(
                    d.note,
                    d.sortedChecklist,
                    recordVersion = true,
                    versionLabel = if (saved == 1) "Added 1 scanned page" else "Added $saved scanned pages",
                    forceVersion = true,
                )
                emitMessage(if (saved == 1) "Added 1 scanned page" else "Added $saved scanned pages")
                return targetNoteId
            }
        }
        val stamp = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
            .format(java.util.Date())
        val noteId = createNewNote(title = "Scan · $stamp")
        val saved = addScannedPages(noteId, pages)
        emitMessage(if (saved == 1) "Scanned 1 page" else "Scanned $saved pages")
        return noteId
    }

    // ---- Voice note transcripts ----

    private val _transcribingAttachmentIds = MutableStateFlow<Set<String>>(emptySet())
    val transcribingAttachmentIds: StateFlow<Set<String>> = _transcribingAttachmentIds.asStateFlow()

    fun canTranscribeRecordings(): Boolean = VoiceTranscriber.isSupported(appContext)

    /** Transcribes a voice recording so search can find what was said in it. */
    fun transcribeVoiceAttachment(attachment: AttachmentEntity, quiet: Boolean = false) {
        if (attachment.id in _transcribingAttachmentIds.value) return
        _transcribingAttachmentIds.value = _transcribingAttachmentIds.value + attachment.id
        viewModelScope.launch {
            try {
                when (val outcome = VoiceTranscriber.transcribe(appContext, File(attachment.localPath), attachment.durationMs)) {
                    is VoiceTranscriber.Outcome.Text -> {
                        repository.setAttachmentTranscript(attachment.id, outcome.transcript)
                        if (!quiet) emitMessage("Transcribed. Search now finds words in this recording.")
                    }
                    is VoiceTranscriber.Outcome.Unavailable -> if (!quiet) emitMessage(outcome.reason)
                }
            } finally {
                _transcribingAttachmentIds.value = _transcribingAttachmentIds.value - attachment.id
            }
        }
    }

    // ---- Live shared checklists (Google Drive) ----

    val sharedListSync: SharedChecklistSync = repository.createSharedChecklistSync()

    val sharedLists: StateFlow<Map<String, SharedChecklistEntity>> = sharedListSync.sharedListsFlow
        .map { list -> list.associateBy { it.noteId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _sharedListErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val sharedListErrors: StateFlow<Map<String, String>> = _sharedListErrors.asStateFlow()

    /** The shared note open in EDIT mode; remote changes wait until editing ends. */
    @Volatile
    private var editingSharedNoteId: String? = null

    private var pendingSharedListAction: (suspend (String) -> Unit)? = null

    fun setEditingNote(noteId: String?) {
        editingSharedNoteId = noteId
    }

    private fun runWithDriveToken(
        needsJoinScope: Boolean,
        onNeedsConsent: (IntentSenderRequest) -> Unit,
        action: suspend (String) -> Unit,
    ) {
        viewModelScope.launch {
            when (val auth = SharedListAuth.request(appContext, needsJoinScope)) {
                is SharedListAuth.Token -> action(auth.accessToken)
                is SharedListAuth.NeedsConsent -> {
                    pendingSharedListAction = action
                    onNeedsConsent(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                }
                is SharedListAuth.Failed -> emitMessage(auth.message)
            }
        }
    }

    /** Call with the result of the Google consent screen opened by a shared-list action. */
    fun onSharedListConsentResult(activity: Activity, data: Intent?) {
        val action = pendingSharedListAction ?: return
        pendingSharedListAction = null
        val token = SharedListAuth.tokenFromConsentResult(activity, data)
        if (token.isNullOrBlank()) {
            emitMessage("Google Drive access wasn't granted.")
            return
        }
        viewModelScope.launch { action(token) }
    }

    fun shareChecklistLive(
        noteId: String,
        emails: List<String>,
        onNeedsConsent: (IntentSenderRequest) -> Unit,
    ) {
        runWithDriveToken(needsJoinScope = false, onNeedsConsent = onNeedsConsent) { token ->
            sharedListSync.startSharing(noteId, emails, token)
                .onSuccess {
                    val who = emails.filter { it.contains("@") }
                    emitMessage(if (who.isEmpty()) "Live list is on. Invite people to edit it." else "Shared live with ${who.joinToString()}")
                }
                .onFailure { emitMessage(it.message ?: "Couldn't share the list.") }
        }
    }

    fun joinSharedChecklist(
        linkOrId: String,
        onNeedsConsent: (IntentSenderRequest) -> Unit,
        onJoined: (String) -> Unit,
    ) {
        runWithDriveToken(needsJoinScope = true, onNeedsConsent = onNeedsConsent) { token ->
            sharedListSync.join(linkOrId, token)
                .onSuccess { noteId ->
                    emitMessage("Joined the shared list")
                    withContext(Dispatchers.Main.immediate) { onJoined(noteId) }
                }
                .onFailure { emitMessage(it.message ?: "Couldn't open that shared list.") }
        }
    }

    fun stopSharingChecklist(noteId: String) {
        viewModelScope.launch {
            sharedListSync.getShared(noteId)?.let { preferencesRepository.addStoppedSharedList(it.driveFileId) }
            sharedListSync.stopSharing(noteId)
            emitMessage("Stopped syncing the list on your devices. The note stays here.")
        }
    }

    /** Syncs shared lists without showing any Google screens; lists needing consent are skipped. */
    fun syncSharedListsNow(onlyNoteId: String? = null, reportResult: Boolean = false) {
        viewModelScope.launch { syncSharedLists(onlyNoteId, reportResult) }
    }

    private suspend fun syncSharedLists(onlyNoteId: String? = null, reportResult: Boolean = false) {
        val lists = sharedListSync.allShared().filter { onlyNoteId == null || it.noteId == onlyNoteId }
        for (entity in lists) {
            if (entity.noteId == editingSharedNoteId) continue
            val auth = SharedListAuth.request(appContext, needsJoinScope = !entity.isOwner)
            if (auth !is SharedListAuth.Token) {
                val msg = (auth as? SharedListAuth.Failed)?.message ?: "Open the list and tap Sync to reconnect Google Drive."
                _sharedListErrors.value = _sharedListErrors.value + (entity.noteId to msg)
                if (reportResult) emitMessage(msg)
                continue
            }
            sharedListSync.sync(entity, auth.accessToken)
                .onSuccess {
                    _sharedListErrors.value = _sharedListErrors.value - entity.noteId
                    if (reportResult) emitMessage("List is up to date")
                }
                .onFailure { err ->
                    val msg = err.message ?: "Sync failed"
                    _sharedListErrors.value = _sharedListErrors.value + (entity.noteId to msg)
                    if (reportResult) emitMessage(msg)
                }
        }
    }

    /** Pull from Drive while the app is open, and push soon after this phone edits a shared list. */
    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun startSharedListSyncLoops() {
        viewModelScope.launch {
            sharedListSync.sharedListsFlow
                .map { it.isNotEmpty() }
                .distinctUntilChanged()
                .collectLatest { hasLists ->
                    while (hasLists) {
                        syncSharedLists()
                        delay(SHARED_LIST_POLL_MS)
                    }
                }
        }
        viewModelScope.launch {
            repository.allNotesFlow
                .debounce(1_500)
                .collect {
                    val changed = sharedListSync.allShared().filter {
                        it.noteId != editingSharedNoteId && sharedListSync.hasLocalChanges(it)
                    }
                    changed.forEach { syncSharedLists(onlyNoteId = it.noteId) }
                }
        }
    }

    // Declared after the properties it uses, which Kotlin initializes in order.
    init {
        viewModelScope.launch {
            repository.allNotesFlow.collect { refreshLockScreenNotes(it) }
        }
        startSharedListSyncLoops()
    }

    // ---------------- Knowledge, insights and privacy (see com.example.insights) ----------------
    val insights: com.example.insights.InsightsController by lazy {
        com.example.insights.InsightsController(
            repository = repository,
            prefs = com.example.data.preferences.InsightPrefs(appContext),
            appContext = appContext,
            driveSync = driveSyncManager,
            ocr = MlKitImageTextRecognizer(appContext),
        )
    }

    val insightSettings: StateFlow<com.example.data.preferences.InsightSettings> by lazy {
        insights.prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, com.example.data.preferences.InsightSettings())
    }

    init {
        viewModelScope.launch {
            insights.prefs.settings.map { it.customOrder }.distinctUntilChanged().collect { on ->
                _filterState.value = _filterState.value.copy(customOrder = on)
            }
        }
    }

    fun setCustomOrder(on: Boolean) {
        viewModelScope.launch { insights.prefs.setCustomOrder(on) }
    }

    fun rememberSearch(query: String) {
        viewModelScope.launch { insights.prefs.rememberSearch(query) }
    }

    /** Opens today's journal entry, making it first if needed. */
    fun openJournal() {
        viewModelScope.launch { _noteToOpen.tryEmit(insights.openOrCreateJournal()) }
    }

    fun openRandomNote() {
        viewModelScope.launch {
            val notes = repository.getAllNotesOnce().map(com.example.domain.INote::from)
            val pick = com.example.domain.Insights.randomNote(notes)
            if (pick == null) emitMessage("No notes yet") else _noteToOpen.tryEmit(pick.id)
        }
    }

    fun setDashboardCards(cards: List<com.example.domain.Insights.DashboardCard>) {
        viewModelScope.launch { insights.prefs.setDashboardCards(cards) }
    }

    fun setAutoJournal(on: Boolean) {
        viewModelScope.launch { insights.prefs.setAutoJournal(on) }
    }

    fun setAppLock(on: Boolean) {
        viewModelScope.launch { insights.prefs.setAppLock(on) }
    }

    fun setAppLockMinutes(minutes: Int) {
        viewModelScope.launch { insights.prefs.setAppLockMinutes(minutes) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { insights.prefs.clearRecentSearches() }
    }

    /** Titles a note from its receipt and files it under the Receipts tag. */
    fun applyReceipt(noteId: String, title: String, setTitle: Boolean) {
        viewModelScope.launch {
            if (setTitle) repository.updateNote(noteId) { it.copy(title = title) }
            repository.ensureTagPath("Receipts")?.let { repository.toggleTagOnNote(noteId, it.id, attach = true) }
            emitMessage("Tagged Receipts")
        }
    }

    fun openNoteById(noteId: String) {
        _noteToOpen.tryEmit(noteId)
    }

    fun createHabit(name: String) {
        viewModelScope.launch { insights.createHabit(name); emitMessage("Habit added") }
    }

    fun toggleHabit(noteId: String, dayKey: String) {
        viewModelScope.launch { insights.toggleHabit(noteId, dayKey) }
    }

    fun sendClip(text: String) {
        viewModelScope.launch {
            if (insights.sendClip(text)) {
                // Dirty notes back up to Drive within seconds, which carries the clip to other devices.
                emitMessage("Sent to your other devices")
            } else {
                emitMessage("The clipboard is empty")
            }
        }
    }

    fun markClipSeen(at: Long) {
        viewModelScope.launch { insights.prefs.setLastClipSeen(at) }
    }

    fun setCover(noteId: String, coverKey: String?) {
        viewModelScope.launch { insights.setCover(noteId, coverKey) }
    }

    fun moveNote(noteId: String, delta: Int) {
        viewModelScope.launch {
            val state = homeUiState.value
            val list = if (state.pinnedNotes.any { it.note.id == noteId }) state.pinnedNotes else state.otherNotes
            insights.move(list, noteId, delta)
        }
    }

    fun addDocument(noteId: String, uri: Uri) {
        viewModelScope.launch {
            val doc = insights.addDocument(noteId, uri)
            emitMessage(
                when {
                    doc == null -> "Couldn't read that file"
                    doc.chars > 0 -> "Attached ${doc.name}; its text is searchable"
                    else -> "Attached ${doc.name}"
                },
            )
        }
    }

    class Factory(
        private val repository: NotesRepository,
        private val preferencesRepository: UserPreferencesRepository,
        private val driveSyncManager: GoogleDriveSyncManager,
        private val takeoutEngine: TakeoutImportEngine,
        private val locationManager: LocationReminderManager,
        private val appContext: Context,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MyKeepViewModel(
                repository = repository,
                preferencesRepository = preferencesRepository,
                driveSyncManager = driveSyncManager,
                takeoutEngine = takeoutEngine,
                locationManager = locationManager,
                appContext = appContext,
            ) as T
        }
    }
}
