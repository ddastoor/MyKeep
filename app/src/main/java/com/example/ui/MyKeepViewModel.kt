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
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.DriveSyncStatus
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.repository.TagTreeNode
import com.example.domain.TakeoutImportEngine
import com.example.domain.TakeoutImportSummary
import com.example.integrations.CrossAppPushResult
import com.example.integrations.CrossAppSyncModule
import com.example.integrations.LocationReminderManager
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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
    LOCKED("Locked"),
}

data class HomeFilterState(
    val section: NavSection = NavSection.NOTES,
    val searchQuery: String = "",
    val typeFilter: NoteTypeFilter = NoteTypeFilter.ALL,
    val colorFilter: String? = null,
    val selectedTagId: String? = null,
    val includeSubTags: Boolean = true,
)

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
)

sealed class TakeoutUiState {
    data object Idle : TakeoutUiState()
    data object Importing : TakeoutUiState()
    data class Success(val summary: TakeoutImportSummary) : TakeoutUiState()
    data class Error(val message: String) : TakeoutUiState()
}

data class UiEvent(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
)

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
    private val _vaultUnlocked = MutableStateFlow(false)

    private val _takeoutState = MutableStateFlow<TakeoutUiState>(TakeoutUiState.Idle)
    val takeoutState: StateFlow<TakeoutUiState> = _takeoutState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    val templatesFlow: StateFlow<List<NoteTemplateEntity>> = repository.templatesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncLogsFlow: StateFlow<List<CrossAppSyncLogEntity>> = repository.syncLogsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
            vaultUnlocked = _vaultUnlocked.value,
        )
    }.combine(driveSyncManager.syncStatus) { state, syncStatus ->
        state.copy(driveSyncStatus = syncStatus)
    }.combine(_vaultUnlocked) { state, unlocked ->
        state.copy(vaultSessionUnlocked = unlocked)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        viewModelScope.launch {
            repository.ensureBuiltInTemplatesSeeded()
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

        val sectionFiltered = when (filter.section) {
            NavSection.NOTES -> notes.filter { !it.note.isTrashed && !it.note.isArchived }
            NavSection.REMINDERS -> notes.filter {
                !it.note.isTrashed && (it.note.reminderTimeMillis != null || it.hasLocation)
            }
            NavSection.ARCHIVE -> notes.filter { !it.note.isTrashed && it.note.isArchived }
            NavSection.TRASH -> notes.filter { it.note.isTrashed }
        }

        val query = filter.searchQuery.trim().lowercase()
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
                NoteTypeFilter.LOCKED -> details.note.isLocked
            }
            val queryMatch = if (query.isEmpty()) {
                true
            } else {
                val tagText = details.tags.joinToString(" ") { breadcrumbs[it.id] ?: it.name }
                val checklistText = if (details.note.isLocked && !vaultUnlocked) "" else details.checklistItems.joinToString(" ") { it.text }
                val bodyText = if (details.note.isLocked && !vaultUnlocked) "" else details.note.body
                details.note.title.lowercase().contains(query) ||
                    bodyText.lowercase().contains(query) ||
                    checklistText.lowercase().contains(query) ||
                    tagText.lowercase().contains(query) ||
                    (details.note.locationName?.lowercase()?.contains(query) == true) ||
                    (details.note.locationAddress?.lowercase()?.contains(query) == true)
            }
            tagMatch && colorMatch && typeMatch && queryMatch
        }

        val (pinned, others) = if (filter.section == NavSection.NOTES) {
            filtered.partition { it.note.isPinned }
        } else {
            emptyList<NoteWithDetails>() to filtered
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
        emitMessage("Saved shared content to MyKeep")
        return noteId
    }

    suspend fun copyUriToAttachment(noteId: String, uri: Uri, type: String): AttachmentEntity? =
        quickCapture.copyUriToAttachment(noteId, uri, type)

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
            if (!preferencesRepository.preferencesFlow.first().clipboardCatcherEnabled) return@launch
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
                        emitMessage("Saved copied text as a note")
                        onSaved(id)
                    }
                },
            )
        }
    }

    /** Makes a note from a photo, with the photo attached and its text as the body. */
    suspend fun captureTextFromPhoto(uri: Uri): String {
        val (noteId, foundText) = quickCapture.captureTextFromPhoto(uri)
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
            emitMessage("Note permanently deleted")
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            repository.emptyTrash()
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
                    val mime = appContext.contentResolver.getType(uri).orEmpty()
                    val name = uri.lastPathSegment.orEmpty()
                    appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        if (mime.contains("json") || name.endsWith(".json", ignoreCase = true)) {
                            takeoutEngine.importSingleJson(stream.bufferedReader().readText(), name)
                        } else {
                            takeoutEngine.importZipStream(stream)
                        }
                    } ?: throw IllegalStateException("Could not open selected Takeout file.")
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

    // Google Drive AppData Sync
    fun connectGoogleDrive(
        activity: Activity,
        onResolutionRequired: (IntentSenderRequest) -> Unit,
    ) {
        driveSyncManager.requestDriveAuthorization(
            activity = activity,
            onResolutionRequired = onResolutionRequired,
            onAuthorized = { token ->
                viewModelScope.launch {
                    val status = driveSyncManager.syncWithGoogleDrive(token)
                    when (status) {
                        is DriveSyncStatus.Synced -> emitMessage("Synced ${status.uploadedNotes} notes with Google Drive AppData")
                        is DriveSyncStatus.Error -> emitMessage(status.message)
                        else -> Unit
                    }
                }
            },
            onError = { err ->
                emitMessage(err)
            }
        )
    }

    fun handleDriveAuthResult(activity: Activity, data: Intent?) {
        driveSyncManager.handleAuthorizationIntent(
            activity = activity,
            data = data,
            onAuthorized = { token ->
                viewModelScope.launch {
                    val status = driveSyncManager.syncWithGoogleDrive(token)
                    when (status) {
                        is DriveSyncStatus.Synced -> emitMessage("Connected & synced ${status.uploadedNotes} notes to Google Drive")
                        is DriveSyncStatus.Error -> emitMessage(status.message)
                        else -> Unit
                    }
                }
            },
            onError = { emitMessage(it) }
        )
    }

    fun triggerDriveSyncNow() {
        viewModelScope.launch {
            val status = driveSyncManager.syncWithGoogleDrive()
            when (status) {
                is DriveSyncStatus.Synced -> emitMessage("Synced ${status.uploadedNotes} notes (${status.downloadedNotes} pulled)")
                is DriveSyncStatus.Error -> emitMessage(status.message)
                else -> Unit
            }
        }
    }

    fun disconnectGoogleDrive() {
        viewModelScope.launch {
            driveSyncManager.setAccessToken(null)
            preferencesRepository.updateDriveAccount(email = null)
            emitMessage("Disconnected Google Drive sync (local notes kept safe)")
        }
    }

    // Vault Lock / PIN
    fun setupVaultPin(pin: String) {
        viewModelScope.launch {
            preferencesRepository.setVaultPin(pin)
            _vaultUnlocked.value = true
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
        }
        if (ok) {
            _vaultUnlocked.value = true
        }
        return ok
    }

    fun unlockVaultViaBiometric() {
        _vaultUnlocked.value = true
        emitMessage("Vault unlocked")
    }

    fun lockVaultSession() {
        _vaultUnlocked.value = false
        emitMessage("Vault locked")
    }

    fun clearVaultPin() {
        viewModelScope.launch {
            preferencesRepository.clearVaultPin()
            _vaultUnlocked.value = false
            emitMessage("Vault PIN removed")
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setBiometricEnabled(enabled) }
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
