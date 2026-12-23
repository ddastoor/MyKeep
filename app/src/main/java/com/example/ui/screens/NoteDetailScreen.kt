package com.example.ui.screens

import com.example.connect.export.NoteImageExporter
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.filled.Image
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.example.domain.PasteToChecklist
import com.example.domain.ReadAloud
import com.example.integrations.ReadAloudPlayer
import com.example.ui.components.ReadAloudBar
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.PictureAsPdf
import com.example.google.contacts.ContactMentions
import com.example.google.ui.GoogleAppsNoteDialog
import com.example.google.ui.GoogleLinksStrip
import com.example.google.ui.PersonNotesDialog
import com.example.ui.components.ReadingMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import com.example.ui.theme.MonoText
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.compose.material.icons.filled.FindReplace
import com.example.domain.EditingTools
import com.example.domain.SyncConflict
import com.example.domain.TextStats
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.google.drive.DriveExtras
import com.example.ui.conflictSnapshot
import com.example.ui.csvShareIntent
import com.example.ui.lastEditedOn
import com.example.ui.resolveConflict
import com.example.ui.sheetCsv
import com.example.ui.togglePinInTag
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Streetview
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.Visibility
import com.example.ui.components.MyKeepModalDialog
import androidx.compose.material.icons.filled.Link
import androidx.compose.ui.text.style.TextOverflow
import com.example.capture.ImageTextFormatter
import com.example.capture.LinkPreviewParser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.automirrored.filled.Send
import com.example.ui.components.CaptureToolsDialog
import com.example.ui.discardEmptyNote
import com.example.ui.components.TapToActRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import com.example.ui.theme.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Repeat
import com.example.ui.components.RecurrenceDialog
import com.example.ui.components.SelfDestructBanner
import com.example.ui.components.WhenDoneDialog
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.CheckCircle
import com.example.data.repository.NotesRepository
import com.example.domain.Recurrence
import com.example.domain.GroceryAisles
import com.example.data.local.NoteType
import com.example.domain.NoteLinks
import com.example.domain.ProductivityTools
import com.example.domain.SmartDateParser
import com.example.ui.components.FocusModeEditor
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.AnnotatedString
import com.example.ui.components.FindHighlightVisualTransformation
import com.example.ui.components.LocalNoteFind
import com.example.ui.components.NoteFindState
import com.example.ui.components.applyFindHighlights
import com.example.ui.theme.LocalNoteTypography
import com.example.ui.theme.withNoteTypography
import kotlin.math.roundToInt
import com.example.ui.components.LinkingBodyField
import com.example.ui.components.NoteConnectionsSection
import com.example.ui.components.QuickPeekNoteDialog
import com.example.ui.components.RichFormattingBar
import com.example.ui.components.RichLinkDialog
import com.example.ui.components.RichMarkdownEditor
import com.example.ui.components.RichNoteLinkPickerDialog
import com.example.ui.components.rememberRichEditorState
import com.example.ui.components.SmartDateSuggestionCard
import com.example.ui.components.VersionHistoryDialog
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.integrations.CrossAppSyncModule
import com.example.ui.MyKeepViewModel
import com.example.ui.saveWebImages
import com.example.ui.components.MarkdownEntityReader
import com.example.ui.components.FullScreenImageViewer
import com.example.ui.components.ViewerImage
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.NoteColorTint
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import android.os.Build
import androidx.compose.runtime.DisposableEffect
import com.example.data.vault.VaultSession
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Timer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.material.icons.filled.Groups
import com.example.integrations.LockScreenNotes
import com.example.integrations.rememberDocumentScanner

enum class NoteInteractionMode {
    READ,
    EDIT,
}

private data class EditorSnapshot(
    val title: String,
    val body: String,
    val items: List<ChecklistItemEntity>,
)

/**
 * A note's screen. A sensitive note shows [SensitiveNoteGate] until its own password is entered,
 * and is closed (its key forgotten) again as soon as this screen goes away. The editor is only
 * composed once the note is open, so it never starts from the blank, still-encrypted note.
 */
@Composable
fun NoteDetailScreen(
    noteId: String,
    startInEditMode: Boolean,
    viewModel: MyKeepViewModel,
    onNavigateBack: () -> Unit,
    onOpenDrawingCanvas: (String) -> Unit,
    onOpenVoiceRecorder: (String) -> Unit,
    onLaunchExternalIntent: (Intent) -> Unit,
    modifier: Modifier = Modifier,
    /** Opens another note, e.g. from a `[[link]]` or a backlink; the Boolean starts it in EDIT mode. */
    onOpenNote: (noteId: String, startInEditMode: Boolean) -> Unit = { _, _ -> },
    /** Opens the AI assistant (after ✨ "Ask the assistant about this note"). */
    onOpenAiAssistant: () -> Unit = {},
    /** When true, scrolls smoothly to the bottom once loaded (e.g. immediately after appending). */
    scrollToBottom: Boolean = false,
) {
    val details by viewModel.repository.observeNote(noteId).collectAsStateWithLifecycle(initialValue = null)
    val vault by VaultSession.state.collectAsStateWithLifecycle()
    DisposableEffect(noteId) {
        onDispose { viewModel.closeSensitiveNote(noteId) }
    }
    if (details?.note?.isSensitive == true && noteId !in vault.noteKeys) {
        SensitiveNoteGate(
            onOpen = { password -> viewModel.openSensitiveNote(noteId, password) },
            onCancel = onNavigateBack,
            modifier = modifier,
        )
        return
    }
    NoteDetailContent(
        noteId = noteId,
        startInEditMode = startInEditMode,
        viewModel = viewModel,
        onNavigateBack = onNavigateBack,
        onOpenDrawingCanvas = onOpenDrawingCanvas,
        onOpenVoiceRecorder = onOpenVoiceRecorder,
        onLaunchExternalIntent = onLaunchExternalIntent,
        modifier = modifier,
        onOpenNote = onOpenNote,
        onOpenAiAssistant = onOpenAiAssistant,
        scrollToBottom = scrollToBottom,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteDetailContent(
    noteId: String,
    startInEditMode: Boolean,
    viewModel: MyKeepViewModel,
    onNavigateBack: () -> Unit,
    onOpenDrawingCanvas: (String) -> Unit,
    onOpenVoiceRecorder: (String) -> Unit,
    onLaunchExternalIntent: (Intent) -> Unit,
    modifier: Modifier,
    onOpenNote: (noteId: String, startInEditMode: Boolean) -> Unit,
    onOpenAiAssistant: () -> Unit,
    scrollToBottom: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Read aloud: the text-to-speech engine starts only when it is first used.
    var readAloudPlayer by remember(noteId) { mutableStateOf<ReadAloudPlayer?>(null) }
    val idleSpeech = remember { kotlinx.coroutines.flow.MutableStateFlow(ReadAloudPlayer.State.IDLE) }
    val defaultRate = remember { kotlinx.coroutines.flow.MutableStateFlow(1f) }
    val readAloudState by (readAloudPlayer?.state ?: idleSpeech).collectAsState()
    val readAloudRate by (readAloudPlayer?.rate ?: defaultRate).collectAsState()
    fun readAloud(): ReadAloudPlayer = readAloudPlayer ?: ReadAloudPlayer(context).also { p ->
        p.onError = { viewModel.emitMessage(it) }
        readAloudPlayer = p
    }
    val currentPlayer by androidx.compose.runtime.rememberUpdatedState(readAloudPlayer)
    androidx.compose.runtime.DisposableEffect(noteId) { onDispose { currentPlayer?.shutdown() } }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDarkTheme.current

    val details by viewModel.repository.observeNote(noteId).collectAsStateWithLifecycle(initialValue = null)
    val homeState by viewModel.homeUiState.collectAsStateWithLifecycle()
    val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(noteId) { viewModel.markNoteOpened(noteId) }

    // Core Vim-inspired interaction mode: existing notes strictly open in READ mode!
    var mode by remember(noteId) {
        mutableStateOf(if (startInEditMode) NoteInteractionMode.EDIT else NoteInteractionMode.READ)
    }

    // Local editing buffers
    var titleDraft by remember(noteId) { mutableStateOf("") }
    var bodyDraft by remember(noteId) { mutableStateOf("") }
    var noteTypeDraft by remember(noteId) { mutableStateOf(NoteType.TEXT) }
    var checklistDraft by remember(noteId) { mutableStateOf<List<ChecklistItemEntity>>(emptyList()) }
    var newItemInput by remember(noteId) { mutableStateOf("") }
    var initializedFromDb by remember(noteId) { mutableStateOf(false) }
    var isSavingDraft by remember(noteId) { mutableStateOf(false) }

    // Undo / Redo stacks inside EDIT mode
    val undoStack = remember(noteId) { mutableStateListOf<EditorSnapshot>() }
    val redoStack = remember(noteId) { mutableStateListOf<EditorSnapshot>() }

    // Dialog states
    var showColorDialog by remember { mutableStateOf(false) }
    var showTagDialog by remember { mutableStateOf(false) }
    var showVersionSheet by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var showLocationDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    // Index into the note's image attachments shown full screen, or null when closed.
    var fullScreenImageIndex by remember(noteId) { mutableStateOf<Int?>(null) }
    var focusMode by remember(noteId) { mutableStateOf(false) }
    var showFocusTimer by remember(noteId) { mutableStateOf(false) }
    var timerPreset by remember(noteId) { mutableIntStateOf(25) }
    var timerRemaining by remember(noteId) { mutableIntStateOf(25 * 60) }
    var timerRunning by remember(noteId) { mutableStateOf(false) }
    var timerCompleted by remember(noteId) { mutableStateOf(false) }
    var showTextCleanup by remember(noteId) { mutableStateOf(false) }
    var deepInsightsRequest by remember(noteId) { mutableIntStateOf(0) }
    var pendingDeepRun by remember(noteId) { mutableStateOf(false) }
    var manualQrScanRequest by remember(noteId) { mutableIntStateOf(0) }
    var showReferencePicker by remember(noteId) { mutableStateOf(false) }
    var referenceNoteId by remember(noteId) { mutableStateOf<String?>(null) }
    var showReferenceInline by remember(noteId) { mutableStateOf(false) }
    val dismissedMathExprs = remember(noteId) { mutableStateListOf<String>() }
    val allNotesForRef by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val referenceDetails = remember(referenceNoteId, allNotesForRef) {
        referenceNoteId?.let { rid -> allNotesForRef.firstOrNull { it.note.id == rid && !it.note.isTrashed && !it.note.isPrivate } }
    }
    LaunchedEffect(timerRunning) {
        while (timerRunning) {
            delay(1000L)
            if (timerRemaining <= 1) {
                timerRemaining = 0
                timerRunning = false
                timerCompleted = true
                viewModel.emitMessage("Focus session complete (${timerPreset} min)")
            } else {
                timerRemaining -= 1
            }
        }
    }
    val dismissedDatePhrases = remember(noteId) { mutableStateListOf<String>() }
    var showRepeatDialog by remember { mutableStateOf(false) }
    var showWhenDoneDialog by remember { mutableStateOf(false) }
    var showCaptureTools by remember { mutableStateOf(false) }
    val slashTemplates by viewModel.templatesFlow.collectAsStateWithLifecycle()
    val slashSnippets by viewModel.snippetsFlow.collectAsStateWithLifecycle()
    var peekNote by remember(noteId) { mutableStateOf<NoteWithDetails?>(null) }
    var showShareLiveDialog by remember { mutableStateOf(false) }
    var showGoogleAppsDialog by remember { mutableStateOf(false) }
    var showPowerTools by remember { mutableStateOf(false) }
    var openPerson by remember { mutableStateOf<com.example.data.local.NoteContactEntity?>(null) }
    var showSetPasswordDialog by remember { mutableStateOf(false) }
    // Editing tools: find & replace, outline, tables, sync conflicts (backlog items 33–50).
    var showFind by remember(noteId) { mutableStateOf(false) }
    var findQuery by remember(noteId) { mutableStateOf("") }
    var replaceText by remember(noteId) { mutableStateOf("") }
    var findOptions by remember { mutableStateOf(EditingTools.FindOptions()) }
    var activeFindIndex by remember(noteId) { mutableIntStateOf(0) }
    var activeFindTargetY by remember(noteId) { mutableStateOf<Int?>(null) }
    var bodySectionTopY by remember(noteId) { mutableIntStateOf(0) }
    var checklistSectionTopY by remember(noteId) { mutableIntStateOf(0) }
    var showEditingTools by remember { mutableStateOf(false) }
    var showOutline by remember { mutableStateOf(false) }
    // The table being edited: its index in the body (null for a new one) and its cells.
    var tableEditing by remember { mutableStateOf<Pair<Int?, List<List<String>>>?>(null) }
    var richTableBlockId by remember(noteId) { mutableStateOf<String?>(null) }
    var rawMarkdownMode by remember(noteId) { mutableStateOf(false) }
    var showRichLinkDialog by remember(noteId) { mutableStateOf(false) }
    var showRichNoteLinkDialog by remember(noteId) { mutableStateOf(false) }
    val richEditorState = rememberRichEditorState(bodyDraft)
    var showConflict by remember { mutableStateOf(false) }
    // ✨ AI (only when the user has saved an AI key): the sheet, and the selected part of the text.
    val aiKeyState by viewModel.aiKeys.state.collectAsStateWithLifecycle()
    val allTagsForAi by viewModel.repository.allTagsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var aiSheet by remember { mutableStateOf<IntRange?>(null) }
    var showAiSheet by remember { mutableStateOf(false) }
    var showWebImageSearch by remember(noteId) { mutableStateOf(false) }
    var didAutoScrollBottom by remember(noteId, scrollToBottom) { mutableStateOf(false) }
    var bodySelection by remember(noteId) { mutableStateOf(androidx.compose.ui.text.TextRange.Zero) }
    val bodyScroll = rememberScrollState()

    LaunchedEffect(scrollToBottom, details?.note?.updatedAt, details?.attachments?.size) {
        if (scrollToBottom && !didAutoScrollBottom && details != null) {
            kotlinx.coroutines.delay(100L)
            bodyScroll.animateScrollTo(bodyScroll.maxValue)
            didAutoScrollBottom = true
        }
    }

    val sharedLists by viewModel.sharedLists.collectAsStateWithLifecycle()
    val transcribingIds by viewModel.transcribingAttachmentIds.collectAsStateWithLifecycle()
    val isSharedLive = noteId in sharedLists
    val requestDriveConsent = rememberSharedListConsentLauncher(viewModel)
    val launchScanner = rememberDocumentScanner(
        onPages = { pages ->
            scope.launch {
                val saved = viewModel.addScannedPages(noteId, pages)
                viewModel.emitMessage(if (saved == 1) "Added 1 scanned page" else "Added $saved scanned pages")
            }
        },
        onError = { viewModel.emitMessage(it) },
    )

    // A shared list pulls fresh changes when opened; remote edits wait while it's being edited.
    LaunchedEffect(noteId, isSharedLive) {
        if (isSharedLive) viewModel.syncSharedListsNow(noteId)
    }
    LaunchedEffect(mode, noteId) {
        viewModel.setEditingNote(if (mode == NoteInteractionMode.EDIT) noteId else null)
    }
    DisposableEffect(noteId) {
        onDispose { viewModel.setEditingNote(null) }
    }

    // Baseline snapshot for version history & link renames across edits in EDIT mode.
    var sessionStartSnapshot by remember(noteId) { mutableStateOf<EditorSnapshot?>(null) }
    var committedTitle by remember(noteId) { mutableStateOf<String?>(null) }
    // When non-null, user attempted to leave EDIT mode with unsaved edits and is prompted Save / Discard / Keep editing.
    var pendingExitAction by remember(noteId) { mutableStateOf<(() -> Unit)?>(null) }

    // Sync local draft from Room when note loads or when in READ mode (and no save is in flight)
    LaunchedEffect(details, mode, isSavingDraft) {
        val current = details ?: return@LaunchedEffect
        if (!isSavingDraft && (!initializedFromDb || mode == NoteInteractionMode.READ)) {
            titleDraft = current.note.title
            bodyDraft = current.note.body
            noteTypeDraft = current.note.noteType
            checklistDraft = current.sortedChecklist
            sessionStartSnapshot = EditorSnapshot(current.note.title, current.note.body, current.sortedChecklist)
            committedTitle = current.note.title
            initializedFromDb = true
        }
    }

    fun draftDiffersFrom(current: NoteWithDetails): Boolean =
        current.note.title != titleDraft ||
            current.note.body != bodyDraft ||
            current.note.noteType != noteTypeDraft ||
            current.sortedChecklist.map { Triple(it.text, it.isChecked, it.indentLevel) } !=
            checklistDraft.map { Triple(it.text, it.isChecked, it.indentLevel) }

    fun hasUnsavedEdits(): Boolean {
        if (mode != NoteInteractionMode.EDIT || !initializedFromDb) return false
        val current = details ?: return false
        return draftDiffersFrom(current) || newItemInput.isNotBlank()
    }

    fun effectiveChecklistForSave(): List<ChecklistItemEntity> {
        val pendingText = newItemInput.trim()
        if (pendingText.isEmpty() || noteTypeDraft != NoteType.CHECKLIST) return checklistDraft
        val updated = checklistDraft + ChecklistItemEntity(
            noteId = noteId,
            text = pendingText,
            sortOrder = checklistDraft.size,
        )
        checklistDraft = updated
        newItemInput = ""
        return updated
    }

    fun hasUnversionedChanges(itemsToCompare: List<ChecklistItemEntity> = checklistDraft): Boolean {
        val base = sessionStartSnapshot ?: return true
        return base.title != titleDraft ||
            base.body != bodyDraft ||
            base.items.map { Triple(it.text, it.isChecked, it.indentLevel) } !=
            itemsToCompare.map { Triple(it.text, it.isChecked, it.indentLevel) }
    }

    LaunchedEffect(mode) {
        if (mode == NoteInteractionMode.READ) {
            keyboard?.hide()
        }
    }

    LaunchedEffect(deepInsightsRequest) {
        if (deepInsightsRequest > 0) {
            // Wait two frames for the expanded Insights panel to compose and measure before scrolling.
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            bodyScroll.animateScrollTo(bodyScroll.maxValue)
        }
    }

    // Notes opened straight into EDIT mode right after being created are "new": they're checked
    // for exact duplicates (SHA-256 of their content) when first saved.
    val openedAt = remember(noteId) { System.currentTimeMillis() }
    fun isNewNote(createdAt: Long): Boolean = startInEditMode && createdAt >= openedAt - 60_000

    fun pushUndoState() {
        val snap = EditorSnapshot(titleDraft, bodyDraft, checklistDraft)
        if (undoStack.lastOrNull() != snap) {
            undoStack.add(snap)
            if (undoStack.size > 40) undoStack.removeAt(0)
            redoStack.clear()
        }
    }

    fun commitEdits(
        recordVersion: Boolean,
        label: String = "Edited in EDIT mode",
        checkDuplicate: Boolean = false,
        rewriteLinks: Boolean = recordVersion,
        onExit: Boolean = false,
        onRejected: () -> Unit = {},
    ) {
        val current = details ?: return
        val itemsSnapshot = effectiveChecklistForSave()
        val updatedEntity = current.note.copy(
            title = titleDraft,
            body = bodyDraft,
            noteType = noteTypeDraft,
        )
        val forceVersion = recordVersion && hasUnversionedChanges(itemsSnapshot)
        val prevTitle = committedTitle
        if (recordVersion) {
            sessionStartSnapshot = EditorSnapshot(titleDraft, bodyDraft, itemsSnapshot)
            committedTitle = titleDraft
        }
        if (checkDuplicate && isNewNote(current.note.createdAt)) {
            // A note just created here that turns out identical to an existing one is rejected.
            viewModel.saveNewNoteAndCheckDuplicate(
                updatedEntity,
                itemsSnapshot,
                label,
                forceVersion = forceVersion,
                previousTitleForLinks = prevTitle,
                onRejected = onRejected,
            )
            return
        }
        if (onExit) {
            viewModel.saveEditsOnExit(
                note = updatedEntity,
                checklistItems = itemsSnapshot,
                label = label,
                forceVersion = forceVersion,
                previousTitleForLinks = if (rewriteLinks) prevTitle else null,
            )
            return
        }
        isSavingDraft = true
        scope.launch {
            try {
                viewModel.repository.saveNoteEdits(
                    note = updatedEntity,
                    checklistItems = itemsSnapshot,
                    recordVersion = recordVersion,
                    versionLabel = label,
                    forceVersion = forceVersion,
                    rewriteLinks = rewriteLinks,
                    previousTitleForLinks = if (rewriteLinks) prevTitle else null,
                )
            } finally {
                isSavingDraft = false
            }
        }
    }

    fun switchMode(target: NoteInteractionMode) {
        if (mode == target) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (mode == NoteInteractionMode.EDIT && target == NoteInteractionMode.READ) {
            commitEdits(recordVersion = true, label = "Switched to READ mode", checkDuplicate = true, onRejected = onNavigateBack)
            keyboard?.hide()
            viewModel.emitMessage("Saved — now in READ-ONLY mode")
        } else if (target == NoteInteractionMode.EDIT) {
            sessionStartSnapshot = EditorSnapshot(titleDraft, bodyDraft, checklistDraft)
            committedTitle = titleDraft
            undoStack.clear()
            redoStack.clear()
            pushUndoState()
        }
        mode = target
    }

    fun isPersistedNoteEmpty(shown: NoteWithDetails): Boolean =
        !shown.note.isLocked && !shown.note.isSensitive && com.example.domain.CaptureTools.isAbsolutelyEmpty(
            shown.note.title,
            shown.note.body,
            shown.sortedChecklist.map { it.text },
            shown.attachments.size,
            shown.tags.size,
            shown.note.reminderTimeMillis,
            shown.hasLocation,
        )

    fun requestExit(afterExit: () -> Unit) {
        val shown = details
        val draftChecklistTexts = checklistDraft.map { it.text } + listOfNotNull(newItemInput.trim().takeIf { it.isNotEmpty() })
        val draftIsEmpty = shown != null && !shown.note.isLocked && !shown.note.isSensitive &&
            com.example.domain.CaptureTools.isAbsolutelyEmpty(
                titleDraft, bodyDraft, draftChecklistTexts, shown.attachments.size, shown.tags.size,
                shown.note.reminderTimeMillis, shown.hasLocation,
            )
        if (draftIsEmpty && isPersistedNoteEmpty(shown)) {
            viewModel.discardEmptyNote(noteId)
            afterExit()
            return
        }
        if (hasUnsavedEdits()) {
            keyboard?.hide()
            pendingExitAction = afterExit
            return
        }
        afterExit()
    }

    fun handleBack() = requestExit { onNavigateBack() }

    BackHandler { handleBack() }

    /** Prompts to save/discard if edited, then opens the note a `[[link]]` points to, creating it if needed. */
    fun openLinkTarget(target: String) {
        requestExit {
            val existing = NoteLinks.resolve(target, allNotes)
            if (existing != null) {
                onOpenNote(existing.note.id, false)
            } else {
                scope.launch {
                    val newId = viewModel.repository.createNote(title = target.trim())
                    onOpenNote(newId, true)
                }
            }
        }
    }

    fun openNoteById(id: String) {
        requestExit { onOpenNote(id, false) }
    }

    // Zero-permission Android Photo Picker. Pick as many photos as you like in one go; a note
    // has no limit on how many attachments it holds.
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val saved = uris.count { viewModel.copyUriToAttachment(noteId, it, AttachmentType.IMAGE) != null }
                when {
                    saved == 1 -> viewModel.emitMessage("Image attached")
                    saved > 1 -> viewModel.emitMessage("$saved images attached")
                    else -> viewModel.emitMessage("Couldn't attach the selected images")
                }
            }
        }
    }

    // PDFs, Word and text files: kept with the note, their text searchable.
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> -> uris.forEach { viewModel.addDocument(noteId, it) } }
    var showCoverDialog by remember { mutableStateOf(false) }

    // Take a photo with the phone camera straight into the note.
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    val takePhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { saved ->
        pendingCameraFile?.let { viewModel.attachCameraPhoto(noteId, it, saved) }
        pendingCameraFile = null
    }
    // Record a short video with the phone camera straight into the note (shrunk to 720p, 1 min).
    var pendingVideoFile by remember { mutableStateOf<File?>(null) }
    val recordVideoLauncher = rememberLauncherForActivityResult(
        contract = com.example.capture.CaptureShortVideo(),
    ) { _ ->
        val file = pendingVideoFile ?: return@rememberLauncherForActivityResult
        pendingVideoFile = null
        viewModel.viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) { viewModel.attachCameraVideo(noteId, file) }
    }
    fun launchVideoCamera() {
        val file = viewModel.newCameraVideoFile()
        pendingVideoFile = file
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        runCatching { recordVideoLauncher.launch(uri) }.onFailure {
            pendingVideoFile = null
            viewModel.emitMessage("No camera app found")
        }
    }
    var showCameraChoice by remember { mutableStateOf(false) }
    fun launchCamera() {
        val file = viewModel.newCameraPhotoFile()
        pendingCameraFile = file
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        runCatching { takePhotoLauncher.launch(uri) }.onFailure {
            pendingCameraFile = null
            viewModel.emitMessage("No camera app found")
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val locGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (locGranted) {
            viewModel.emitMessage("Location permission granted — GPS arrival alerts ready")
        } else {
            viewModel.emitMessage("Location permission denied; address still opens in Google Maps.")
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) viewModel.emitMessage("Without notifications, pinned notes can't show on the lock screen.")
    }

    val currentDetails = details
    if (currentDetails == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Loading note…", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    /** The note as currently shown, including unsaved edits (for sharing and reading aloud). */
    fun NoteWithDetails.withDraft(): NoteWithDetails = if (mode != NoteInteractionMode.EDIT) this else copy(
        note = note.copy(title = titleDraft, body = bodyDraft, noteType = noteTypeDraft),
        checklistItems = if (noteTypeDraft == NoteType.CHECKLIST) checklistDraft else checklistItems,
    )

    val conflictOther = remember(currentDetails.note.conflictJson) { SyncConflict.parse(currentDetails.note.conflictJson) }
    val moveCheckedForFind = homeState.preferences.moveCheckedToBottom
    val orderedChecklistForFind = remember(checklistDraft, moveCheckedForFind) {
        if (moveCheckedForFind) checklistDraft.filterNot { it.isChecked } + checklistDraft.filter { it.isChecked }
        else checklistDraft
    }
    val titleFindCount = remember(findQuery, findOptions, titleDraft) {
        if (findQuery.isEmpty()) 0 else EditingTools.findMatches(titleDraft, findQuery, findOptions).size
    }
    val findUsesRenderedBody = noteTypeDraft != NoteType.CHECKLIST && (mode == NoteInteractionMode.READ || !rawMarkdownMode)
    val findMatchCount = remember(findQuery, findOptions, titleDraft, bodyDraft, orderedChecklistForFind, noteTypeDraft, findUsesRenderedBody) {
        if (findQuery.isEmpty()) 0
        else if (noteTypeDraft == NoteType.CHECKLIST) {
            titleFindCount + EditingTools.countIn(orderedChecklistForFind.map { it.text }, findQuery, findOptions)
        } else if (findUsesRenderedBody) {
            titleFindCount + EditingTools.countIn(EditingTools.renderedMarkdownTexts(bodyDraft), findQuery, findOptions)
        } else {
            titleFindCount + EditingTools.findMatches(bodyDraft, findQuery, findOptions).size
        }
    }
    val clampedFindIndex = if (findMatchCount > 0) activeFindIndex.coerceIn(0, findMatchCount - 1) else 0
    val noteFindState = remember(showFind, findQuery, findOptions, clampedFindIndex) {
        if (showFind && findQuery.isNotEmpty()) NoteFindState(findQuery, findOptions, clampedFindIndex) else NoteFindState()
    }
    LaunchedEffect(findQuery, findOptions) { activeFindIndex = 0; activeFindTargetY = null }
    LaunchedEffect(findMatchCount) {
        if (findMatchCount == 0) activeFindIndex = 0
        else if (activeFindIndex >= findMatchCount) activeFindIndex = findMatchCount - 1
    }
    LaunchedEffect(showFind, findQuery, findOptions, clampedFindIndex, activeFindTargetY) {
        if (showFind && findQuery.isNotEmpty() && findMatchCount > 0) {
            val target = if (clampedFindIndex < titleFindCount) 0 else activeFindTargetY
            if (target != null) {
                bodyScroll.animateScrollTo((target - 80).coerceAtLeast(0))
            }
        }
    }

    /** Replaces the active match (or first match) or every match, as an undoable edit. */
    fun replaceInDrafts(all: Boolean) {
        val regex = EditingTools.findRegex(findQuery, findOptions) ?: return
        if (mode != NoteInteractionMode.EDIT) switchMode(NoteInteractionMode.EDIT)
        pushUndoState()
        if (all) {
            titleDraft = EditingTools.replaceAll(titleDraft, findQuery, replaceText, findOptions).first
            bodyDraft = EditingTools.replaceAll(bodyDraft, findQuery, replaceText, findOptions).first
            checklistDraft = checklistDraft.map { it.copy(text = EditingTools.replaceAll(it.text, findQuery, replaceText, findOptions).first) }
            activeFindIndex = 0
            return
        }
        // Replace the active occurrence across Title -> Body / Checklist items.
        var rem = clampedFindIndex
        val tMatches = EditingTools.findMatches(titleDraft, findQuery, findOptions)
        if (rem < tMatches.size) {
            titleDraft = titleDraft.replaceRange(tMatches[rem], replaceText)
            return
        }
        rem -= tMatches.size
        if (noteTypeDraft != NoteType.CHECKLIST) {
            val bMatches = EditingTools.findMatches(bodyDraft, findQuery, findOptions)
            val target = bMatches.getOrNull(rem) ?: bMatches.firstOrNull()
            if (target != null) {
                bodyDraft = bodyDraft.replaceRange(target, replaceText)
                return
            }
        } else {
            for (item in orderedChecklistForFind) {
                val cMatches = EditingTools.findMatches(item.text, findQuery, findOptions)
                if (rem < cMatches.size) {
                    val targetRange = cMatches[rem]
                    checklistDraft = checklistDraft.map { if (it.id == item.id) it.copy(text = it.text.replaceRange(targetRange, replaceText)) else it }
                    return
                }
                rem -= cMatches.size
            }
        }
        // Fallback: first match anywhere
        fun one(s: String): String? = regex.find(s)?.let { m -> s.replaceRange(m.range, replaceText) }
        one(titleDraft)?.let { titleDraft = it; return }
        one(bodyDraft)?.let { bodyDraft = it; return }
        val idx = checklistDraft.indexOfFirst { regex.containsMatchIn(it.text) }
        if (idx >= 0) checklistDraft = checklistDraft.mapIndexed { i, item -> if (i == idx) item.copy(text = one(item.text) ?: item.text) else item }
    }

    val sheetsConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = context.findHostActivity()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token.isNullOrBlank()) viewModel.emitMessage("Google Drive access wasn't granted") else scope.launch {
            exportNoteToSheet(token, currentDetails.withDraft(), viewModel, onLaunchExternalIntent)
        }
    }
    fun exportToSheets() {
        scope.launch {
            when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.DRIVE_FILE))) {
                is GoogleAuthResult.Token -> exportNoteToSheet(auth.accessToken, currentDetails.withDraft(), viewModel, onLaunchExternalIntent)
                is GoogleAuthResult.NeedsConsent -> sheetsConsent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                is GoogleAuthResult.Failed -> viewModel.emitMessage(auth.message)
            }
        }
    }

    val tint = NoteColorTint.fromKey(currentDetails.note.colorKey)
    val pageBackground = tint.background(isDark)

    val modePillBg by animateColorAsState(
        targetValue = if (mode == NoteInteractionMode.READ) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        animationSpec = spring(),
        label = "modePillBg",
    )
    val modePillTextColor by animateColorAsState(
        targetValue = if (mode == NoteInteractionMode.READ) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        },
        animationSpec = spring(),
        label = "modePillText",
    )

    Box(modifier = modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = pageBackground,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                // Narrow windows or large font scales can't fit the labelled READ/EDIT pill plus every
                // action. In compact mode the pill drops its labels and secondary actions move into the
                // overflow menu, so nothing gets squeezed off screen.
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val fontScale = LocalDensity.current.fontScale
                val compactTopBar = maxWidth < 230.dp + 150.dp * fontScale
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { handleBack() },
                        modifier = Modifier.testTag("note_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to notes")
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    // Signature Vim-inspired READ / EDIT Segmented Pill Toggle
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.testTag("vim_mode_toggle_container"),
                    ) {
                        Row(
                            modifier = Modifier.padding(3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val readSelected = mode == NoteInteractionMode.READ
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (readSelected) MaterialTheme.colorScheme.secondary else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable { switchMode(NoteInteractionMode.READ) }
                                    .testTag("mode_toggle_read"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Visibility,
                                        contentDescription = "Read-only mode",
                                        modifier = Modifier.size(15.dp),
                                        tint = if (readSelected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (!compactTopBar) Text(
                                        text = "READ",
                                        maxLines = 1,
                                        softWrap = false,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (readSelected) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            val editSelected = mode == NoteInteractionMode.EDIT
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (editSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .clickable { switchMode(NoteInteractionMode.EDIT) }
                                    .testTag("mode_toggle_edit"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Edit mode",
                                        modifier = Modifier.size(15.dp),
                                        tint = if (editSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (!compactTopBar) Text(
                                        text = "EDIT",
                                        maxLines = 1,
                                        softWrap = false,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (editSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    if (mode == NoteInteractionMode.EDIT) {
                        IconButton(
                            onClick = {
                                if (undoStack.isNotEmpty()) {
                                    redoStack.add(EditorSnapshot(titleDraft, bodyDraft, checklistDraft))
                                    val prev = undoStack.removeAt(undoStack.lastIndex)
                                    titleDraft = prev.title
                                    bodyDraft = prev.body
                                    checklistDraft = prev.items
                                }
                            },
                            enabled = undoStack.isNotEmpty(),
                            modifier = Modifier.testTag("undo_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            onClick = {
                                if (redoStack.isNotEmpty()) {
                                    undoStack.add(EditorSnapshot(titleDraft, bodyDraft, checklistDraft))
                                    val next = redoStack.removeAt(redoStack.lastIndex)
                                    titleDraft = next.title
                                    bodyDraft = next.body
                                    checklistDraft = next.items
                                }
                            },
                            enabled = redoStack.isNotEmpty(),
                            modifier = Modifier.testTag("redo_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                        }
                    } else if (!compactTopBar) {
                        IconButton(
                            onClick = {
                                copyToClipboard(context, CrossAppSyncModule.formatNotePlainText(currentDetails))
                                viewModel.emitMessage("Copied full note to clipboard")
                            },
                            modifier = Modifier.testTag("copy_full_note_button"),
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy entire note")
                        }
                    }

                    if (!compactTopBar) IconButton(
                        onClick = {
                            scope.launch {
                                viewModel.repository.updateNoteFlags(
                                    listOf(noteId),
                                    isPinned = !currentDetails.note.isPinned,
                                )
                            }
                        },
                        modifier = Modifier.testTag("note_pin_button"),
                    ) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = if (currentDetails.note.isPinned) "Unpin note" else "Pin note",
                            tint = if (currentDetails.note.isPinned) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    IconButton(
                        onClick = { showFind = !showFind },
                        modifier = Modifier.testTag("note_find_button"),
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = "Find in note",
                            tint = if (showFind) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (aiKeyState.configured && !currentDetails.note.isPrivate && !currentDetails.note.isTrashed) {
                        IconButton(
                            onClick = {
                                val sel = bodySelection
                                aiSheet = if (mode == NoteInteractionMode.EDIT && !sel.collapsed && sel.max <= bodyDraft.length) sel.min until sel.max else null
                                showAiSheet = true
                            },
                            modifier = Modifier.testTag("note_ai_button"),
                        ) {
                            Icon(com.example.ai.AiIcon, contentDescription = "AI actions for this note")
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier.testTag("note_overflow_button"),
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More note actions")
                        }
                        DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                            if (compactTopBar) {
                                DropdownMenuItem(
                                    text = { Text(if (currentDetails.note.isPinned) "Unpin" else "Pin") },
                                    leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        scope.launch {
                                            viewModel.repository.updateNoteFlags(listOf(noteId), isPinned = !currentDetails.note.isPinned)
                                        }
                                    },
                                    modifier = Modifier.testTag("menu_pin_note"),
                                )
                                if (mode == NoteInteractionMode.READ) {
                                    DropdownMenuItem(
                                        text = { Text("Copy note text") },
                                        leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            copyToClipboard(context, CrossAppSyncModule.formatNotePlainText(currentDetails))
                                            viewModel.emitMessage("Copied full note to clipboard")
                                        },
                                    )
                                }
                            }
                            if (noteTypeDraft == NoteType.TEXT) {
                                DropdownMenuItem(
                                    text = { Text("Focus mode") },
                                    leadingIcon = { Icon(Icons.Default.OpenInFull, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        switchMode(NoteInteractionMode.EDIT)
                                        focusMode = true
                                    },
                                    modifier = Modifier.testTag("menu_focus_mode"),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Version History (${currentDetails.versions.size})") },
                                leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showVersionSheet = true
                                },
                                modifier = Modifier.testTag("menu_version_history"),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(if (currentDetails.note.pinnedToLockScreen) "Unpin from lock screen" else "Pin to lock screen")
                                },
                                leadingIcon = { Icon(Icons.Default.Smartphone, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    val pin = !currentDetails.note.pinnedToLockScreen
                                    if (pin && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !LockScreenNotes.canPostNotifications(context)
                                    ) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    viewModel.setPinnedToLockScreen(currentDetails, pin)
                                },
                                modifier = Modifier.testTag("menu_lock_screen"),
                            )
                            if (currentDetails.note.noteType == NoteType.CHECKLIST || currentDetails.checklistItems.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(if (isSharedLive) "Live sharing…" else "Share list live") },
                                    leadingIcon = { Icon(Icons.Default.Groups, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = false)
                                        showShareLiveDialog = true
                                    },
                                    modifier = Modifier.testTag("menu_share_live"),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Editing tools…") },
                                leadingIcon = { Icon(Icons.Default.FindReplace, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showEditingTools = true
                                },
                                modifier = Modifier.testTag("menu_editing_tools"),
                            )
                            DropdownMenuItem(
                                text = { Text("List & reminder tools…") },
                                leadingIcon = { Icon(Icons.Default.Checklist, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showPowerTools = true
                                },
                                modifier = Modifier.testTag("menu_power_tools"),
                            )
                            DropdownMenuItem(
                                text = { Text("Google apps…") },
                                leadingIcon = { Icon(Icons.Default.Apps, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showGoogleAppsDialog = true
                                },
                                modifier = Modifier.testTag("menu_google_apps"),
                            )
                            DropdownMenuItem(
                                text = { Text("Send via Gmail") },
                                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onLaunchExternalIntent(CrossAppSyncModule.buildGmailIntent(currentDetails))
                                },
                                modifier = Modifier.testTag("menu_send_gmail"),
                            )
                            DropdownMenuItem(
                                text = { Text("Send & capture…") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = false)
                                    showCaptureTools = true
                                },
                                modifier = Modifier.testTag("menu_capture_tools"),
                            )
                            DropdownMenuItem(
                                text = { Text("Export to Google Docs or HTML") },
                                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onLaunchExternalIntent(CrossAppSyncModule.buildGoogleDocsExportIntent(context, currentDetails))
                                },
                                modifier = Modifier.testTag("menu_export_docs"),
                            )
                            DropdownMenuItem(
                                text = { Text("Share Sheet") },
                                leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onLaunchExternalIntent(CrossAppSyncModule.buildShareSheetIntent(currentDetails))
                                },
                                modifier = Modifier.testTag("menu_share_sheet"),
                            )
                            DropdownMenuItem(
                                text = { Text("Share as image") },
                                leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = false)
                                    scope.launch {
                                        val intent = withContext(Dispatchers.IO) {
                                            runCatching { NoteImageExporter.shareIntent(context, currentDetails.withDraft(), pdf = false) }.onFailure { android.util.Log.w("MyKeep", "Note export failed", it) }.getOrNull()
                                        }
                                        if (intent != null) onLaunchExternalIntent(intent) else viewModel.emitMessage("Couldn't make a picture of this note")
                                    }
                                },
                                modifier = Modifier.testTag("menu_share_image"),
                            )
                            DropdownMenuItem(
                                text = { Text("Share as PDF") },
                                leadingIcon = { Icon(Icons.Default.PictureAsPdf, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = false)
                                    scope.launch {
                                        val intent = withContext(Dispatchers.IO) {
                                            runCatching { NoteImageExporter.shareIntent(context, currentDetails.withDraft(), pdf = true) }.onFailure { android.util.Log.w("MyKeep", "Note export failed", it) }.getOrNull()
                                        }
                                        if (intent != null) onLaunchExternalIntent(intent) else viewModel.emitMessage("Couldn't make a PDF of this note")
                                    }
                                },
                                modifier = Modifier.testTag("menu_share_pdf"),
                            )
                            DropdownMenuItem(
                                text = { Text(if (readAloudState == ReadAloudPlayer.State.IDLE) "Read aloud" else "Stop reading aloud") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (readAloudState == ReadAloudPlayer.State.IDLE) {
                                        readAloud().start(ReadAloud.chunks(currentDetails.withDraft()))
                                    } else {
                                        readAloud().stop()
                                    }
                                },
                                modifier = Modifier.testTag("menu_read_aloud"),
                            )
                            DropdownMenuItem(
                                text = { Text(if (currentDetails.note.isLocked) "Unlock Note" else "Lock Note in Vault") },
                                leadingIcon = {
                                    Icon(
                                        if (currentDetails.note.isLocked) Icons.Default.LockOpen else Icons.Default.Lock,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    viewModel.setNoteLocked(noteId, locked = !currentDetails.note.isLocked)
                                },
                                modifier = Modifier.testTag("menu_toggle_lock"),
                            )
                            DropdownMenuItem(
                                text = { Text(if (currentDetails.note.isSensitive) "Remove note password" else "Add note password") },
                                leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (currentDetails.note.isSensitive) {
                                        viewModel.removeNotePassword(noteId)
                                    } else {
                                        showSetPasswordDialog = true
                                    }
                                },
                                modifier = Modifier.testTag("menu_toggle_sensitive"),
                            )
                            DropdownMenuItem(
                                text = { Text("Make a copy") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        viewModel.repository.duplicateNote(noteId)
                                        viewModel.emitMessage("Created note copy")
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (currentDetails.note.recurrenceRule == null) "Repeat…" else "Change repeat…") },
                                leadingIcon = { Icon(Icons.Default.Repeat, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showRepeatDialog = true
                                },
                                modifier = Modifier.testTag("menu_repeat_note"),
                            )
                            DropdownMenuItem(
                                text = {
                                    val whenDone = com.example.domain.WhenDone.Choice.of(currentDetails.note.whenDone)
                                    Text(if (whenDone == com.example.domain.WhenDone.Choice.KEEP) "When done…" else "When done: ${whenDone.label}")
                                },
                                leadingIcon = { Icon(Icons.Default.HourglassBottom, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showWhenDoneDialog = true
                                },
                                modifier = Modifier.testTag("menu_when_done"),
                            )
                            if (currentDetails.note.whenDone != null && currentDetails.note.doneAt == null) {
                                DropdownMenuItem(
                                    text = { Text("Mark done") },
                                    leadingIcon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = true)
                                        viewModel.markNoteDone(noteId)
                                    },
                                    modifier = Modifier.testTag("menu_mark_done"),
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (currentDetails.note.isArchived) "Unarchive" else "Archive") },
                                leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        viewModel.repository.updateNoteFlags(
                                            listOf(noteId),
                                            isArchived = !currentDetails.note.isArchived,
                                        )
                                        viewModel.emitMessage(if (currentDetails.note.isArchived) "Unarchived" else "Archived")
                                        onNavigateBack()
                                    }
                                },
                                modifier = Modifier.testTag("menu_archive_note"),
                            )
                            DropdownMenuItem(
                                text = { Text("Move to Trash", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        viewModel.repository.updateNoteFlags(listOf(noteId), isTrashed = true, isPinned = false)
                                        viewModel.emitMessage("Moved note to Trash")
                                        onNavigateBack()
                                    }
                                },
                                modifier = Modifier.testTag("menu_trash_note"),
                            )
                            DropdownMenuItem(
                                text = { Text("Attach document") },
                                leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    runCatching { documentPickerLauncher.launch(com.example.insights.DocumentText.PICKER_TYPES) }
                                },
                                modifier = Modifier.testTag("menu_attach_document"),
                            )
                            DropdownMenuItem(
                                text = { Text("Cover…") },
                                leadingIcon = { Icon(Icons.Default.Wallpaper, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showCoverDialog = true
                                },
                                modifier = Modifier.testTag("menu_cover"),
                            )
                            DropdownMenuItem(
                                text = { Text("Copy formatted") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    copyFormattedToClipboard(context, titleDraft, bodyDraft, noteTypeDraft, checklistDraft)
                                    viewModel.emitMessage("Copied formatted note")
                                },
                                modifier = Modifier.testTag("menu_copy_formatted"),
                            )
                            DropdownMenuItem(
                                text = { Text(if (showFocusTimer) "Hide focus timer" else "Focus timer") },
                                leadingIcon = { Icon(Icons.Default.Timer, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showFocusTimer = !showFocusTimer
                                },
                                modifier = Modifier.testTag("menu_focus_timer"),
                            )
                            DropdownMenuItem(
                                text = { Text(if (referenceDetails != null) "Close reference note" else "Open reference note…") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    if (referenceDetails != null) {
                                        referenceNoteId = null
                                        showReferenceInline = false
                                    } else {
                                        showReferencePicker = true
                                    }
                                },
                                modifier = Modifier.testTag("menu_reference_note"),
                            )
                            if (bodyDraft.isNotBlank() && !currentDetails.note.isTrashed) {
                                DropdownMenuItem(
                                    text = { Text("Text cleanup…") },
                                    leadingIcon = { Icon(Icons.Default.FindReplace, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showTextCleanup = true
                                    },
                                    modifier = Modifier.testTag("menu_text_cleanup"),
                                )
                            }
                        }
                    }
                }
                }

                // Subtle Vim Status Strip
                Surface(
                    color = modePillBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vim_status_banner"),
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (mode == NoteInteractionMode.READ) {
                                "NORMAL · read-only, tap EDIT to change"
                            } else if (hasUnsavedEdits()) {
                                "INSERT · unsaved changes · tap READ to save"
                            } else {
                                "INSERT · tap READ to save"
                            },
                            style = MonoText.status,
                            color = modePillTextColor,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    // Rich text formatting toolbar when in EDIT mode + Text note
                    if (mode == NoteInteractionMode.EDIT && noteTypeDraft == NoteType.TEXT) {
                        RichFormattingBar(
                            richState = richEditorState,
                            rawMarkdownMode = rawMarkdownMode,
                            onToggleRawMode = { rawMarkdownMode = !rawMarkdownMode },
                            onPushUndo = ::pushUndoState,
                            onOpenLinkDialog = { showRichLinkDialog = true },
                            onOpenNoteLinkDialog = { showRichNoteLinkDialog = true },
                            onOpenNewTable = {
                                richTableBlockId = null
                                tableEditing = null to EditingTools.blankTable(3, 3)
                            },
                            onRawSnippet = { snippet -> bodyDraft += snippet },
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }

                    // Action Dock
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // READ mode is fully read-only: the tools that change the note appear in EDIT.
                        if (mode == NoteInteractionMode.EDIT) {
                        IconButton(
                            onClick = { showReminderDialog = true },
                            modifier = Modifier.testTag("dock_reminder_button"),
                        ) {
                            Icon(Icons.Default.Alarm, contentDescription = "Time reminder & Calendar sync")
                        }
                        IconButton(
                            onClick = { showLocationDialog = true },
                            modifier = Modifier.testTag("dock_location_button"),
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = "GPS location reminder & Google Maps")
                        }
                        IconButton(
                            onClick = { showTagDialog = true },
                            modifier = Modifier.testTag("dock_tags_button"),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Label, contentDescription = "Hierarchical tags")
                        }
                        IconButton(
                            onClick = { showColorDialog = true },
                            modifier = Modifier.testTag("dock_color_button"),
                        ) {
                            Icon(Icons.Default.Palette, contentDescription = "Note color tint")
                        }
                            IconButton(
                                onClick = {
                                    pushUndoState()
                                    if (noteTypeDraft == NoteType.TEXT) {
                                        noteTypeDraft = NoteType.CHECKLIST
                                        if (checklistDraft.isEmpty() && bodyDraft.isNotBlank()) {
                                            checklistDraft = bodyDraft.lines()
                                                .map { it.trim().removePrefix("- ").removePrefix("* ") }
                                                .filter { it.isNotEmpty() }
                                                .mapIndexed { idx, line ->
                                                    ChecklistItemEntity(noteId = noteId, text = line, sortOrder = idx)
                                                }
                                            bodyDraft = ""
                                        }
                                    } else {
                                        noteTypeDraft = NoteType.TEXT
                                        if (checklistDraft.isNotEmpty()) {
                                            bodyDraft = buildString {
                                                if (bodyDraft.isNotBlank()) appendLine(bodyDraft)
                                                checklistDraft.forEach { appendLine("- ${it.text}") }
                                            }.trim()
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("dock_toggle_checklist_button"),
                            ) {
                                Icon(Icons.Default.Checklist, contentDescription = "Toggle checklist mode")
                            }
                            IconButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                modifier = Modifier.testTag("dock_photo_button"),
                            ) {
                                Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Add image")
                            }
                            IconButton(
                                onClick = {
                                    commitEdits(recordVersion = false)
                                    showWebImageSearch = true
                                },
                                modifier = Modifier.testTag("dock_web_images_button"),
                            ) {
                                Icon(Icons.Default.ImageSearch, contentDescription = "Search web images")
                            }
                            Box {
                                IconButton(
                                    onClick = { showCameraChoice = true },
                                    modifier = Modifier.testTag("dock_camera_button"),
                                ) {
                                    Icon(Icons.Default.PhotoCamera, contentDescription = "Take a photo or video")
                                }
                                DropdownMenu(expanded = showCameraChoice, onDismissRequest = { showCameraChoice = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Take a photo") },
                                        leadingIcon = { Icon(Icons.Default.PhotoCamera, contentDescription = null) },
                                        onClick = {
                                            showCameraChoice = false
                                            commitEdits(recordVersion = false)
                                            launchCamera()
                                        },
                                        modifier = Modifier.testTag("dock_camera_photo"),
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Record a video (up to 1 min)") },
                                        leadingIcon = { Icon(Icons.Default.Videocam, contentDescription = null) },
                                        onClick = {
                                            showCameraChoice = false
                                            commitEdits(recordVersion = false)
                                            launchVideoCamera()
                                        },
                                        modifier = Modifier.testTag("dock_camera_video"),
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    commitEdits(recordVersion = false)
                                    launchScanner()
                                },
                                modifier = Modifier.testTag("dock_scan_button"),
                            ) {
                                Icon(Icons.Default.DocumentScanner, contentDescription = "Scan a document")
                            }
                            IconButton(
                                onClick = {
                                    commitEdits(recordVersion = false)
                                    onOpenDrawingCanvas(noteId)
                                },
                                modifier = Modifier.testTag("dock_drawing_button"),
                            ) {
                                Icon(Icons.Default.Brush, contentDescription = "Add sketch drawing")
                            }
                            IconButton(
                                onClick = {
                                    commitEdits(recordVersion = false)
                                    onOpenVoiceRecorder(noteId)
                                },
                                modifier = Modifier.testTag("dock_voice_button"),
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = "Add voice note")
                            }
                        }
                        if (mode == NoteInteractionMode.EDIT && noteTypeDraft == NoteType.TEXT) {
                            IconButton(
                                onClick = { focusMode = true },
                                modifier = Modifier.testTag("dock_focus_button"),
                            ) {
                                Icon(Icons.Default.OpenInFull, contentDescription = "Focus mode")
                            }
                        }
                        IconButton(
                            onClick = { showVersionSheet = true },
                            modifier = Modifier.testTag("dock_history_button"),
                        ) {
                            Icon(Icons.Default.History, contentDescription = "Version history")
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            val splitRefDetails = if (maxWidth >= 840.dp) referenceDetails else null
            val splitRef = splitRefDetails != null
            Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(bodyScroll)
                // Comfortable reading measure (~70 characters) on tablets and landscape.
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = ReadingMaxWidth)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (showFocusTimer) {
                FocusTimerBar(
                    presetMinutes = timerPreset,
                    remainingSeconds = timerRemaining,
                    running = timerRunning,
                    completed = timerCompleted,
                    onPickPreset = { mins ->
                        timerPreset = mins
                        timerRemaining = mins * 60
                        timerRunning = false
                        timerCompleted = false
                    },
                    onToggleRun = {
                        if (timerCompleted) {
                            timerRemaining = timerPreset * 60
                            timerCompleted = false
                            timerRunning = true
                        } else {
                            timerRunning = !timerRunning
                        }
                    },
                    onReset = {
                        timerRunning = false
                        timerCompleted = false
                        timerRemaining = timerPreset * 60
                    },
                    onLogSession = {
                        val nextBody = ProductivityTools.appendFocusLog(bodyDraft, timerPreset)
                        if (mode == NoteInteractionMode.EDIT) {
                            pushUndoState()
                            bodyDraft = nextBody
                        } else {
                            bodyDraft = nextBody
                            commitEdits(recordVersion = true, label = "Logged ${timerPreset} min focus session")
                        }
                        viewModel.emitMessage("Logged ${timerPreset} min focus session")
                    },
                    onClose = {
                        timerRunning = false
                        showFocusTimer = false
                    },
                )
            }
            if (referenceDetails != null && !splitRef) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().testTag("reference_mobile_bar"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { showReferenceInline = !showReferenceInline },
                            modifier = Modifier.weight(1f).testTag("reference_mobile_toggle"),
                        ) {
                            Text(
                                if (showReferenceInline) "Hide reference" else "Reference: ${referenceDetails.note.title.ifBlank { "Untitled" }}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = { referenceNoteId = null; showReferenceInline = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Close reference note")
                        }
                    }
                }
                if (showReferenceInline) {
                    ReferenceNotePane(
                        details = referenceDetails,
                        onOpenFull = {
                            val target = referenceDetails.note.id
                            referenceNoteId = null
                            showReferenceInline = false
                            onOpenNote(target, false)
                        },
                        onClose = { referenceNoteId = null; showReferenceInline = false },
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    )
                }
            }
            ReadAloudBar(
                state = readAloudState,
                rate = readAloudRate,
                onPause = { readAloudPlayer?.pause() },
                onResume = { readAloudPlayer?.resume() },
                onStop = { readAloudPlayer?.stop() },
                onRate = { readAloudPlayer?.cycleRate() },
            )
            if (showFind) {
                FindReplaceBar(
                    query = findQuery,
                    onQueryChange = { findQuery = it },
                    replacement = replaceText,
                    onReplacementChange = { replaceText = it },
                    options = findOptions,
                    onOptionsChange = { findOptions = it },
                    matchCount = findMatchCount,
                    editable = mode == NoteInteractionMode.EDIT,
                    activeIndex = clampedFindIndex,
                    onPrev = {
                        if (findMatchCount > 0) {
                            activeFindIndex = (clampedFindIndex - 1 + findMatchCount) % findMatchCount
                        }
                    },
                    onNext = {
                        if (findMatchCount > 0) {
                            activeFindIndex = (clampedFindIndex + 1) % findMatchCount
                        }
                    },
                    onReplaceNext = { replaceInDrafts(all = false) },
                    onReplaceAll = { replaceInDrafts(all = true) },
                    onClose = { showFind = false },
                )
            }
            conflictOther?.let { other ->
                ConflictBanner(otherDevice = other.device, onCompare = {
                    // Save what's being typed first, so the comparison and the choice use it.
                    if (mode == NoteInteractionMode.EDIT) switchMode(NoteInteractionMode.READ)
                    showConflict = true
                })
            }
            com.example.ui.components.NoteCover(currentDetails, modifier = Modifier.clip(RoundedCornerShape(14.dp)))
            // Attachments Strip (Images, Drawings, Voice, Link Previews, Documents)
            if (currentDetails.attachments.isNotEmpty()) {
                AttachmentsSection(
                    attachments = currentDetails.attachments,
                    canDelete = mode == NoteInteractionMode.EDIT,
                    transcribingIds = transcribingIds,
                    canTranscribe = viewModel.canTranscribeRecordings(),
                    onTranscribe = { att -> viewModel.transcribeVoiceAttachment(att) },
                    onDeleteAttachment = { attId ->
                        scope.launch { viewModel.repository.removeAttachment(attId) }
                    },
                    onOpenLink = { url -> onLaunchExternalIntent(CrossAppSyncModule.buildOpenUrlIntent(url)) },
                    onGrabText = { att ->
                        if (mode == NoteInteractionMode.READ) {
                            viewModel.emitMessage(READ_ONLY_MESSAGE)
                            return@AttachmentsSection
                        }
                        scope.launch {
                            val text = viewModel.recognizeAttachmentText(att) ?: return@launch
                            // Keep the text with the image too, so search and Ask MyKeep find it.
                            viewModel.repository.setAttachmentTranscript(att.id, text)
                            if (mode == NoteInteractionMode.EDIT) {
                                pushUndoState()
                                bodyDraft = ImageTextFormatter.appendTo(bodyDraft, text)
                            } else {
                                viewModel.appendImageTextToNote(noteId, text)
                            }
                            com.example.domain.Insights.parseReceipt(text)?.let { receipt ->
                                val receiptTitle = com.example.domain.Insights.receiptTitle(receipt)
                                viewModel.emitMessage("Looks like a receipt: $receiptTitle", "Use as title") {
                                    if (mode == NoteInteractionMode.EDIT) titleDraft = receiptTitle
                                    viewModel.applyReceipt(noteId, receiptTitle, setTitle = mode != NoteInteractionMode.EDIT)
                                }
                            }
                        }
                    },
                    onScanQr = { manualQrScanRequest += 1 },
                    onOpenImage = { att ->
                        val idx = currentDetails.attachments.viewableImages().indexOfFirst { it.id == att.id }
                        if (idx >= 0) fullScreenImageIndex = idx
                    },
                )
                if (!currentDetails.note.isTrashed) {
                    com.example.ui.components.QrPhotoDetectorBanner(
                        attachments = currentDetails.attachments,
                        manualScanRequest = manualQrScanRequest,
                        onInsertQr = { payload ->
                            scope.launch { viewModel.insertReconstructedQr(noteId, payload) }
                        },
                        onCopyPayload = { payload ->
                            copyToClipboard(context, payload)
                            viewModel.emitMessage("QR text copied")
                        },
                        onManualScanResult = { found ->
                            if (!found) viewModel.emitMessage("No QR code found in these photos")
                        },
                    )
                }
            }

            // Title (Strictly Text in READ mode, OutlinedTextField in EDIT mode)
            val noteTypo = LocalNoteTypography.current
            if (mode == NoteInteractionMode.READ) {
                if (titleDraft.isNotBlank()) {
                    val titleAnnotated = remember(titleDraft, noteFindState, isDark) {
                        applyFindHighlights(AnnotatedString(titleDraft), noteFindState, 0, isDark).first
                    }
                    SelectionContainer {
                        Text(
                            text = titleAnnotated,
                            style = MaterialTheme.typography.headlineMedium.withNoteTypography(noteTypo),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("note_title_readonly"),
                        )
                    }
                }
            } else {
                val titleFindVisual = remember(noteFindState, isDark) {
                    FindHighlightVisualTransformation(noteFindState, 0, isDark)
                }
                OutlinedTextField(
                    value = titleDraft,
                    onValueChange = {
                        pushUndoState()
                        titleDraft = it.replace("\n", " ")
                    },
                    placeholder = { Text("Title", style = MaterialTheme.typography.headlineMedium.withNoteTypography(noteTypo)) },
                    textStyle = MaterialTheme.typography.headlineMedium.withNoteTypography(noteTypo),
                    visualTransformation = titleFindVisual,
                    colors = borderlessFieldColors(),
                    keyboardOptions = KeyboardOptions(capitalization = if (homeState.preferences.autoCapitalize) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, autoCorrectEnabled = homeState.preferences.spellCheck, imeAction = ImeAction.Next),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("note_title_input"),
                )
            }

            // Smart dates: offer a reminder for "call mom tomorrow 6pm" style phrases while editing
            if (mode == NoteInteractionMode.EDIT) {
                val dateMatch = remember(titleDraft, bodyDraft, checklistDraft) {
                    val text = buildString {
                        appendLine(titleDraft)
                        appendLine(bodyDraft)
                        checklistDraft.forEach { appendLine(it.text) }
                    }
                    SmartDateParser.parse(text)
                }
                // Only offer dates typed in this editing session, not ones already in the note.
                val textBeforeEditing = remember(noteId) {
                    NoteLinks.linkableText(currentDetails) + "\n" + currentDetails.note.title
                }.lowercase()
                if (dateMatch != null &&
                    dateMatch.phrase.lowercase() !in dismissedDatePhrases &&
                    dateMatch.phrase.lowercase() !in textBeforeEditing &&
                    currentDetails.note.reminderTimeMillis != dateMatch.triggerAtMillis
                ) {
                    SmartDateSuggestionCard(
                        match = dateMatch,
                        onSetReminder = {
                            viewModel.setTimeReminder(noteId, dateMatch.triggerAtMillis)
                            dismissedDatePhrases.add(dateMatch.phrase.lowercase())
                        },
                        onDismiss = { dismissedDatePhrases.add(dateMatch.phrase.lowercase()) },
                    )
                }
                // Inline Quick Calculator & Unit Converter suggestion while editing.
                val mathHit = remember(bodyDraft, dismissedMathExprs.size) {
                    ProductivityTools.detectInText(bodyDraft).lastOrNull { it.expression !in dismissedMathExprs }
                }
                if (mathHit != null) {
                    QuickMathBanner(
                        result = mathHit,
                        onInsert = {
                            pushUndoState()
                            bodyDraft = ProductivityTools.applyMathResult(bodyDraft, mathHit)
                        },
                        onDismiss = { dismissedMathExprs.add(mathHit.expression) },
                    )
                }
            }

            // Sensitive data alert (AI idea 46): found on the phone, only offered once an AI key is set up.
            var sensitiveHidden by remember(noteId) { mutableStateOf(com.example.domain.SensitiveData.isDismissed(context, noteId)) }
            val sensitiveKinds = remember(aiKeyState.configured, sensitiveHidden, currentDetails.note.isPrivate, currentDetails.note.isTrashed, titleDraft, bodyDraft, checklistDraft) {
                if (!aiKeyState.configured || sensitiveHidden || currentDetails.note.isPrivate || currentDetails.note.isTrashed) emptyList()
                else com.example.domain.SensitiveData.detect((listOf(titleDraft, bodyDraft) + checklistDraft.map { it.text }).joinToString("\n"))
            }
            if (sensitiveKinds.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("sensitive_alert"),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "This note seems to hold ${com.example.domain.SensitiveData.label(sensitiveKinds)}. Lock it so only you can open it?",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.setNoteLocked(noteId, locked = true) }, modifier = Modifier.testTag("sensitive_lock")) { Text("Lock") }
                        TextButton(onClick = { com.example.domain.SensitiveData.dismiss(context, noteId); sensitiveHidden = true }, modifier = Modifier.testTag("sensitive_dismiss")) { Text("Not now") }
                    }
                }
            }

            currentDetails.note.destructAt?.let { destructAt ->
                if (!currentDetails.note.isTrashed) {
                    SelfDestructBanner(destructAt = destructAt, onKeep = { viewModel.keepNote(noteId) })
                }
            }

            Recurrence.parse(currentDetails.note.recurrenceRule)?.let { recurrence ->
                RecurringNoteBanner(
                    recurrence = recurrence,
                    nextResetAt = currentDetails.note.nextResetAt,
                    onEdit = { showRepeatDialog = true },
                    onResetNow = {
                        if (mode == NoteInteractionMode.READ) {
                            viewModel.emitMessage(READ_ONLY_MESSAGE)
                            return@RecurringNoteBanner
                        }
                        commitEdits(recordVersion = true)
                        viewModel.resetRecurringNoteNow(noteId)
                        initializedFromDb = false
                        mode = NoteInteractionMode.READ
                    },
                )
            }

            // Body OR Checklist
            androidx.compose.runtime.CompositionLocalProvider(LocalNoteFind provides noteFindState) {
            if (noteTypeDraft == NoteType.CHECKLIST) {
                val moveCheckedToBottom = homeState.preferences.moveCheckedToBottom
                Box(modifier = Modifier.fillMaxWidth().onGloballyPositioned { checklistSectionTopY = it.positionInParent().y.roundToInt() }) {
                ChecklistSection(
                    mode = mode,
                    items = checklistDraft,
                    findStartIndex = titleFindCount,
                    onActiveFindY = { localY -> activeFindTargetY = checklistSectionTopY + localY },
                    moveCheckedToBottom = moveCheckedToBottom,
                    onToggleMoveCheckedToBottom = { viewModel.setMoveCheckedToBottom(!moveCheckedToBottom) },
                    onSortByAisle = {
                        if (mode == NoteInteractionMode.EDIT) {
                            pushUndoState()
                            checklistDraft = GroceryAisles.sortByAisle(checklistDraft, { it.text }, { it.isChecked })
                                .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
                        } else {
                            viewModel.sortChecklistByAisle(noteId)
                        }
                    },
                    newItemInput = newItemInput,
                    onNewItemInputChange = { typed ->
                        // Several pasted lines (a list from WhatsApp, email, a web page) become one item each.
                        val pasted = if ('\n' in typed || '\r' in typed) PasteToChecklist.parse(typed) else null
                        if (pasted != null) {
                            pushUndoState()
                            checklistDraft = checklistDraft + pasted.mapIndexed { i, p ->
                                ChecklistItemEntity(noteId = noteId, text = p.text, isChecked = p.checked, indentLevel = minOf(1, p.indent), sortOrder = checklistDraft.size + i)
                            }
                            newItemInput = ""
                            viewModel.emitMessage("Pasted ${pasted.size} list items")
                        } else {
                            newItemInput = typed
                        }
                    },
                    onAddItem = {
                        val trimmed = newItemInput.trim()
                        if (trimmed.isNotEmpty()) {
                            pushUndoState()
                            checklistDraft = checklistDraft + ChecklistItemEntity(
                                noteId = noteId,
                                text = trimmed,
                                sortOrder = checklistDraft.size,
                            )
                            newItemInput = ""
                        }
                    },
                    onToggleItem = { itemId ->
                        if (mode == NoteInteractionMode.READ) {
                            viewModel.emitMessage(READ_ONLY_MESSAGE)
                        } else {
                            pushUndoState()
                            // Sub-checklists: a parent ticks its children; the last child ticks its parent.
                            val toggled = com.example.domain.SubChecklists.toggleItems(checklistDraft, itemId)
                            checklistDraft = if (moveCheckedToBottom && toggled.none { it.indentLevel > 0 }) {
                                NotesRepository.moveItemAfterToggle(toggled, itemId)
                                    .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
                            } else {
                                toggled
                            }
                        }
                    },
                    onUpdateItemText = { itemId, newText ->
                        pushUndoState()
                        val pasted = if ('\n' in newText || '\r' in newText) PasteToChecklist.parse(newText) else null
                        checklistDraft = if (pasted != null) {
                            val at = checklistDraft.indexOfFirst { it.id == itemId }
                            val current = checklistDraft[at]
                            val head = current.copy(text = pasted.first().text, isChecked = pasted.first().checked)
                            val added = pasted.drop(1).map { p ->
                                ChecklistItemEntity(noteId = noteId, text = p.text, isChecked = p.checked, indentLevel = minOf(1, current.indentLevel + p.indent))
                            }
                            viewModel.emitMessage("Pasted ${pasted.size} list items")
                            (checklistDraft.take(at) + head + added + checklistDraft.drop(at + 1)).mapIndexed { i, c -> c.copy(sortOrder = i) }
                        } else {
                            checklistDraft.map { if (it.id == itemId) it.copy(text = newText) else it }
                        }
                    },
                    onToggleIndent = { itemId ->
                        pushUndoState()
                        // Indent one level deeper (up to 3, under the item above); past the deepest, back to 0.
                        val indents = checklistDraft.map { it.indentLevel }
                        checklistDraft = checklistDraft.mapIndexed { i, it ->
                            if (it.id != itemId) it else {
                                val deeper = com.example.domain.SubChecklists.indent(indents, i, deeper = true)
                                it.copy(indentLevel = if (deeper == it.indentLevel) 0 else deeper)
                            }
                        }
                    },
                    onDeleteItem = { itemId ->
                        pushUndoState()
                        checklistDraft = checklistDraft.filterNot { it.id == itemId }
                    },
                    onUncheckAll = {
                        if (mode == NoteInteractionMode.EDIT) {
                            pushUndoState()
                            checklistDraft = checklistDraft.map { it.copy(isChecked = false) }
                        } else {
                            scope.launch {
                                val prev = viewModel.repository.uncheckAllChecklistItems(noteId)
                                viewModel.emitMessage(
                                    message = "All checklist items reset",
                                    actionLabel = "Undo",
                                    onAction = { scope.launch { viewModel.repository.restoreChecklistSnapshot(noteId, prev) } }
                                )
                            }
                        }
                    },
                    onSortChecked = {
                        if (mode == NoteInteractionMode.EDIT) {
                            pushUndoState()
                            checklistDraft = checklistDraft
                                .sortedWith(compareBy<ChecklistItemEntity> { it.isChecked }.thenBy { it.sortOrder })
                                .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
                        } else {
                            scope.launch {
                                viewModel.repository.sortCheckedToBottom(noteId)
                                viewModel.emitMessage("Sorted checked items to bottom")
                            }
                        }
                    },
                    onClearChecked = {
                        if (mode == NoteInteractionMode.EDIT) {
                            pushUndoState()
                            checklistDraft = checklistDraft.filterNot { it.isChecked }
                        } else {
                            scope.launch {
                                val prev = viewModel.repository.clearCheckedItems(noteId)
                                viewModel.emitMessage(
                                    message = "Cleared completed items",
                                    actionLabel = "Undo",
                                    onAction = { scope.launch { viewModel.repository.restoreChecklistSnapshot(noteId, prev) } }
                                )
                            }
                        }
                    },
                )
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().onGloballyPositioned { bodySectionTopY = it.positionInParent().y.roundToInt() }) {
                if (mode == NoteInteractionMode.READ) {
                    // Long-press any part of the body to select and copy it.
                    SelectionContainer {
                        MarkdownEntityReader(
                            bodyText = bodyDraft,
                            onCopySnippet = { snippet ->
                                copyToClipboard(context, snippet)
                                viewModel.emitMessage("Snippet copied to clipboard")
                            },
                            onDialPhone = { phone -> onLaunchExternalIntent(CrossAppSyncModule.buildDialIntent(phone)) },
                            onSmsPhone = { phone -> onLaunchExternalIntent(CrossAppSyncModule.buildSmsIntent(phone)) },
                            onSendEmail = { email -> onLaunchExternalIntent(CrossAppSyncModule.buildEmailToIntent(email)) },
                            onOpenUrl = { url -> onLaunchExternalIntent(CrossAppSyncModule.buildOpenUrlIntent(url)) },
                            onOpenCoordinates = { lat, lng ->
                                onLaunchExternalIntent(CrossAppSyncModule.buildGoogleMapsIntent("Coordinates", "$lat, $lng", lat, lng))
                            },
                            onOpenNoteLink = ::openLinkTarget,
                            findStartIndex = titleFindCount,
                            onActiveFindY = { localY -> activeFindTargetY = bodySectionTopY + localY },
                        )
                    }
                } else if (rawMarkdownMode) {
                    val rawBodyFindVisual = remember(noteFindState, titleFindCount, isDark) {
                        FindHighlightVisualTransformation(noteFindState, titleFindCount, isDark)
                    }
                    LaunchedEffect(noteFindState, titleFindCount, bodySectionTopY) {
                        if (noteFindState.active && noteFindState.activeIndex >= titleFindCount) {
                            activeFindTargetY = bodySectionTopY
                        }
                    }
                    LinkingBodyField(
                        value = bodyDraft,
                        onValueChange = {
                            pushUndoState()
                            bodyDraft = it
                        },
                        allNotes = allNotes,
                        currentNoteId = noteId,
                        placeholder = { Text("Note  ·  Markdown supported, [[ to link a note") },
                        minLines = 8,
                        textStyle = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                        visualTransformation = rawBodyFindVisual,
                        colors = borderlessFieldColors(),
                        keyboardOptions = KeyboardOptions(capitalization = if (homeState.preferences.autoCapitalize) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, autoCorrectEnabled = homeState.preferences.spellCheck),
                        modifier = Modifier.fillMaxWidth(),
                        onSelectionChange = { bodySelection = it },
                        currentNoteTitle = titleDraft,
                        checklistTexts = checklistDraft.map { it.text },
                        slashTemplates = slashTemplates.map { t ->
                            t.name to (listOf(t.defaultBody.trim()) + viewModel.repository.decodeChecklist(t.defaultChecklistJson).map { "- [ ] ${it.text}" })
                                .filter { it.isNotBlank() }.joinToString("\n")
                        },
                        slashSnippets = slashSnippets,
                        onSaveSnippet = viewModel::saveSnippet,
                    )
                } else {
                    RichMarkdownEditor(
                        state = richEditorState,
                        value = bodyDraft,
                        onValueChange = {
                            pushUndoState()
                            bodyDraft = it
                        },
                        allNotes = allNotes,
                        currentNoteId = noteId,
                        currentNoteTitle = titleDraft,
                        checklistTexts = checklistDraft.map { it.text },
                        keyboardOptions = KeyboardOptions(
                            capitalization = if (homeState.preferences.autoCapitalize) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                            autoCorrectEnabled = homeState.preferences.spellCheck,
                        ),
                        onEditTable = { blockId, rows ->
                            richTableBlockId = blockId
                            tableEditing = -1 to rows
                        },
                        slashTemplates = slashTemplates.map { t ->
                            t.name to (listOf(t.defaultBody.trim()) + viewModel.repository.decodeChecklist(t.defaultChecklistJson).map { "- [ ] ${it.text}" })
                                .filter { it.isNotBlank() }.joinToString("\n")
                        },
                        slashSnippets = slashSnippets,
                        onSaveSnippet = viewModel::saveSnippet,
                        onSelectionChange = { bodySelection = it },
                        findStartIndex = titleFindCount,
                        onActiveFindY = { localY -> activeFindTargetY = bodySectionTopY + localY },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                }
            }
            }

            // Call, WhatsApp, Maps, Directions and Pay buttons for what the note mentions.
            if (mode == NoteInteractionMode.READ && !currentDetails.note.isTrashed) {
                TapToActRow(details = currentDetails, modifier = Modifier.padding(vertical = 4.dp))
            }

            // Location & Google Maps / Street View Card
            if (currentDetails.hasLocation) {
                LocationReminderCard(
                    details = currentDetails,
                    onOpenGoogleMaps = {
                        onLaunchExternalIntent(
                            CrossAppSyncModule.buildGoogleMapsIntent(
                                currentDetails.note.locationName,
                                currentDetails.note.locationAddress,
                                currentDetails.note.locationLat,
                                currentDetails.note.locationLng,
                            )
                        )
                    },
                    onOpenStreetView = {
                        onLaunchExternalIntent(
                            CrossAppSyncModule.buildGoogleStreetViewIntent(
                                currentDetails.note.locationAddress,
                                currentDetails.note.locationLat,
                                currentDetails.note.locationLng,
                            )
                        )
                    },
                    onEditLocation = { showLocationDialog = true },
                )
            }

            // Time Reminder & Cross-App Sync Card (Google Calendar, Clock Alarm, Task Manager)
            if (currentDetails.note.reminderTimeMillis != null || noteTypeDraft == NoteType.CHECKLIST) {
                CrossAppActionCard(
                    details = currentDetails,
                    onPushToCalendar = {
                        viewModel.pushToGoogleCalendar(currentDetails, onFallbackIntent = onLaunchExternalIntent)
                    },
                    onSetClockAlarm = {
                        onLaunchExternalIntent(CrossAppSyncModule.buildClockAlarmIntent(currentDetails))
                    },
                    onPushToTaskManager = {
                        viewModel.logTaskManagerDispatch(currentDetails)
                        onLaunchExternalIntent(CrossAppSyncModule.buildTaskManagerPushIntent(currentDetails))
                    },
                )
            }

            // Calendar event, Google Doc, Gmail source and @mentioned people
            GoogleLinksStrip(
                note = currentDetails.note,
                repository = viewModel.repository,
                onShowMessage = { viewModel.emitMessage(it) },
                onOpenPerson = { openPerson = it },
            )

            // Hierarchical Tags Strip
            if (currentDetails.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    currentDetails.tags.forEach { tag ->
                        val crumb = homeState.tagBreadcrumbs[tag.id] ?: tag.name
                        AssistChip(
                            onClick = { showTagDialog = true },
                            label = { Text(crumb) },
                            leadingIcon = {
                                Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                        )
                    }
                }
            }

            // Note links and backlinks
            val liveNoteDetails = currentDetails.copy(
                note = currentDetails.note.copy(title = titleDraft, body = bodyDraft, noteType = noteTypeDraft),
                checklistItems = checklistDraft,
            )
            val outgoingLinks = remember(liveNoteDetails, allNotes) { NoteLinks.outgoingLinks(liveNoteDetails, allNotes) }
            val backlinks = remember(currentDetails.note.id, currentDetails.note.title, allNotes) {
                NoteLinks.backlinks(currentDetails.note.id, currentDetails.note.title, allNotes)
            }
            NoteConnectionsSection(
                outgoing = outgoingLinks,
                backlinks = backlinks,
                onOpenNote = ::openNoteById,
                onCreateLinkedNote = ::openLinkTarget,
                onPeekNote = { peekNote = it },
            )

            // Related notes, things the note mentions and suggested tags
            val insightTags by viewModel.repository.allTagsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
            val linkNote: (String) -> Unit = { title ->
                val checklistTexts = checklistDraft.map { it.text }
                val updated = NoteLinks.appendLinkIfMissing(bodyDraft, checklistTexts, title, titleDraft)
                if (updated == null) {
                    viewModel.emitMessage("Already linked")
                } else if (mode == NoteInteractionMode.EDIT) {
                    pushUndoState()
                    bodyDraft = updated
                } else {
                    // Optimistically reflect the link immediately so rapid double-taps can't duplicate it.
                    bodyDraft = updated
                    scope.launch {
                        val latest = viewModel.repository.getNoteOnce(noteId)
                        val latestChecklist = (latest?.sortedChecklist ?: currentDetails.sortedChecklist).map { it.text }
                        val latestBody = latest?.note?.body ?: currentDetails.note.body
                        val latestTitle = latest?.note?.title ?: currentDetails.note.title
                        if (NoteLinks.alreadyLinked(latestBody, latestChecklist, title, latestTitle)) {
                            viewModel.emitMessage("Already linked")
                        } else {
                            viewModel.repository.updateNote(noteId) { n ->
                                val nextBody = NoteLinks.appendLinkIfMissing(n.body, latestChecklist, title, n.title)
                                if (nextBody != null) n.copy(body = nextBody) else n
                            }
                        }
                    }
                }
            }
            com.example.ui.components.NoteInsightsPanel(
                details = liveNoteDetails,
                allNotes = allNotes,
                tags = insightTags,
                onOpenNote = ::openNoteById,
                onLinkNote = linkNote,
                onAddTag = { tagId -> scope.launch { viewModel.repository.toggleTagOnNote(noteId, tagId, attach = true) } },
                modifier = Modifier.padding(top = 8.dp),
                hasDeepInsights = aiKeyState.configured && !currentDetails.note.isPrivate && !currentDetails.note.isTrashed,
                externalOpenRequest = deepInsightsRequest,
                extraInsights = if (currentDetails.note.isTrashed) null else ({
                    com.example.ui.components.QrInsightsSection(
                        attachments = currentDetails.attachments,
                        onInsertQr = { payload ->
                            scope.launch { viewModel.insertReconstructedQr(noteId, payload) }
                        },
                        onCopyPayload = { payload ->
                            copyToClipboard(context, payload)
                            viewModel.emitMessage("QR text copied")
                        },
                    )
                }),
                deepInsights = {
                    val tagPathOf = { id: String -> com.example.ai.AiTools.tagPath(id, insightTags) }
                    val editable = !currentDetails.note.isTrashed
                    com.example.ai.DeepInsightsSection(
                        keys = viewModel.aiKeys,
                        details = liveNoteDetails,
                        allNotes = allNotes,
                        noteTagPaths = currentDetails.tags.map { tagPathOf(it.id) },
                        allTagPaths = insightTags.map { tagPathOf(it.id) }.distinct().sorted(),
                        actions = com.example.ai.DeepInsightsActions(
                            onOpenNote = ::openNoteById,
                            onLinkNote = if (editable) linkNote else null,
                            onAddTag = { path -> scope.launch { viewModel.addTagPathsToNote(noteId, listOf(path)) } },
                            onSetReminder = { at -> viewModel.setAiReminder(noteId, at) },
                            onAddTodos = if (!editable) null else { todos ->
                                pushUndoState()
                                if (noteTypeDraft == NoteType.CHECKLIST) {
                                    checklistDraft = checklistDraft + todos.mapIndexed { i, t -> ChecklistItemEntity(noteId = noteId, text = t, sortOrder = checklistDraft.size + i) }
                                } else {
                                    bodyDraft = bodyDraft.trimEnd() + (if (bodyDraft.isNotBlank()) "\n\n" else "") + todos.joinToString("\n") { "- [ ] $it" }
                                }
                                commitEdits(recordVersion = true, label = "To-dos added by AI")
                                viewModel.emitMessage("To-dos added. Undo it from History if you change your mind.")
                            },
                            onNewChecklist = { todos ->
                                viewModel.createNoteFromAi("To-dos: ${titleDraft.ifBlank { "note" }}", "", todos, currentDetails.tags.map { it.id })
                            },
                            onAppendText = if (!editable) null else { text, label ->
                                pushUndoState()
                                bodyDraft = bodyDraft.trimEnd() + (if (bodyDraft.isNotBlank()) "\n\n" else "") + text
                                commitEdits(recordVersion = true, label = label)
                            },
                            onAddImages = if (!editable) null else { images ->
                                val destDir = File(context.filesDir, "attachments").apply { mkdirs() }
                                val (downloaded, _) = com.example.capture.WebImageSearch.downloadSelected(images, destDir)
                                if (downloaded.isNotEmpty()) {
                                    viewModel.saveWebImages(downloaded, targetNoteId = noteId)
                                    viewModel.emitMessage(
                                        if (downloaded.size == 1) "Image added to note" else "${downloaded.size} images added to note",
                                    )
                                } else {
                                    viewModel.emitMessage("Couldn't download the selected image")
                                }
                                downloaded.size
                            },
                        ),
                        tags = insightTags,
                        autoRun = pendingDeepRun,
                        onAutoRunConsumed = { pendingDeepRun = false },
                    )
                },
            )

            // Footer timestamp
            val editedLabel = remember(currentDetails.note.updatedAt) {
                SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault()).format(Date(currentDetails.note.updatedAt))
            }
            val stats = remember(titleDraft, bodyDraft, checklistDraft) {
                TextStats.of(listOf(titleDraft, bodyDraft).plus(checklistDraft.map { it.text }).joinToString("\n"))
            }
            Text(
                text = "${stats.words} word${if (stats.words == 1) "" else "s"} · ${stats.characters} characters · " +
                    if (stats.readingMinutes <= 1) "1 min read" else "${stats.readingMinutes} min read",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp).testTag("note_stats"),
            )
            val syncState = noteSyncState(currentDetails.note.isDirty, homeState.driveSyncStatus)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Edited $editedLabel" + (currentDetails.lastEditedOn()?.let { " on $it" } ?: "") +
                        " • ${currentDetails.versions.size} saved snapshot(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false).testTag("note_edited_on"),
                )
                Spacer(Modifier.width(6.dp))
                SyncStateIcon(syncState, Modifier.testTag("note_sync_state"))
            }
        }
            if (splitRefDetails != null) {
                ReferenceNotePane(
                    details = splitRefDetails,
                    onOpenFull = {
                        val target = splitRefDetails.note.id
                        referenceNoteId = null
                        onOpenNote(target, false)
                    },
                    onClose = { referenceNoteId = null },
                    modifier = Modifier
                        .width(360.dp)
                        .fillMaxHeight()
                        .padding(top = 12.dp, end = 16.dp, bottom = 12.dp),
                )
            }
            }
        }
    }

    // Color Tint Dialog
    if (showColorDialog) {
        MyKeepModalDialog(
            onDismissRequest = { showColorDialog = false },
            title = { Text("Note paper tint") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NoteColorTint.entries.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { option ->
                                val selected = currentDetails.note.colorKey == option.key
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = option.background(isDark),
                                    border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else option.border(isDark)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            scope.launch {
                                                viewModel.repository.updateNoteFlags(listOf(noteId), colorKey = option.key)
                                            }
                                            showColorDialog = false
                                        }
                                        .padding(10.dp),
                                ) {
                                    Text(option.displayName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showColorDialog = false }) { Text("Done") } }
        )
    }

    // Hierarchical Tags Picker Dialog
    if (showTagDialog) {
        TagPickerDialog(
            allTags = homeState.allTags,
            tagBreadcrumbs = homeState.tagBreadcrumbs,
            attachedTagIds = currentDetails.tags.map { it.id }.toSet(),
            onToggleTag = { tagId, attach ->
                scope.launch { viewModel.repository.toggleTagOnNote(noteId, tagId, attach) }
            },
            onCreateTagPath = { path ->
                scope.launch {
                    val created = viewModel.repository.ensureTagPath(path)
                    if (created != null) {
                        viewModel.repository.toggleTagOnNote(noteId, created.id, true)
                    }
                }
            },
            onDismiss = { showTagDialog = false },
        )
    }

    if (showEditingTools) {
        val noteTags = currentDetails.tags
        NoteEditingToolsDialog(
            tags = noteTags,
            pinnedTagIds = currentDetails.note.pinnedTagIds,
            isTextNote = noteTypeDraft == NoteType.TEXT,
            onFind = {
                showEditingTools = false
                if (mode != NoteInteractionMode.EDIT && !currentDetails.note.isTrashed) switchMode(NoteInteractionMode.EDIT)
                showFind = true
            },
            onOutline = { showEditingTools = false; showOutline = true },
            onTable = { showEditingTools = false; tableEditing = null to EditingTools.blankTable(3, 3) },
            tableLabels = remember(bodyDraft) { EditingTools.findTables(bodyDraft).map { t -> t.rows.firstOrNull()?.joinToString(" · ").orEmpty().take(40) } },
            onEditTable = { i ->
                showEditingTools = false
                EditingTools.findTables(bodyDraft).getOrNull(i)?.let { tableEditing = i to it.rows }
            },
            onCodeBlock = {
                showEditingTools = false
                if (mode != NoteInteractionMode.EDIT) switchMode(NoteInteractionMode.EDIT)
                pushUndoState()
                bodyDraft = EditingTools.appendBlock(bodyDraft, EditingTools.codeBlock())
            },
            onTogglePinInTag = { tag -> viewModel.togglePinInTag(noteId, tag.id, tag.name) },
            onSheets = { showEditingTools = false; exportToSheets() },
            onCsv = { showEditingTools = false; onLaunchExternalIntent(currentDetails.withDraft().csvShareIntent(context)) },
            onDismiss = { showEditingTools = false },
        )
    }
    if (showOutline) {
        OutlineDialog(
            entries = remember(bodyDraft) { EditingTools.outline(bodyDraft) },
            onPick = { entry ->
                showOutline = false
                val total = bodyDraft.lines().size.coerceAtLeast(1)
                scope.launch { bodyScroll.animateScrollTo((bodyScroll.maxValue * entry.line / total.toFloat()).toInt()) }
            },
            onDismiss = { showOutline = false },
        )
    }
    tableEditing?.let { (index, rows) ->
        TableEditorDialog(
            initial = rows,
            isNew = index == null,
            onSave = { edited ->
                val targetBlockId = richTableBlockId
                richTableBlockId = null
                tableEditing = null
                if (mode != NoteInteractionMode.EDIT) switchMode(NoteInteractionMode.EDIT)
                pushUndoState()
                if (!rawMarkdownMode && (targetBlockId != null || index == null)) {
                    richEditorState.insertOrUpdateTable(edited, blockId = targetBlockId)
                } else {
                    val existing = index?.takeIf { it >= 0 }?.let { EditingTools.findTables(bodyDraft).getOrNull(it) }
                    bodyDraft = if (existing != null) EditingTools.replaceTable(bodyDraft, existing, edited)
                    else EditingTools.appendBlock(bodyDraft, EditingTools.tableToMarkdown(edited))
                }
            },
            onDismiss = {
                richTableBlockId = null
                tableEditing = null
            },
        )
    }
    if (showRichLinkDialog) {
        RichLinkDialog(
            initialLabel = richEditorState.selectedPlainText,
            initialUrl = richEditorState.activeLinkUrl,
            onApply = { url, label ->
                showRichLinkDialog = false
                pushUndoState()
                richEditorState.applyLink(url, label)
            },
            onDismiss = { showRichLinkDialog = false },
        )
    }
    if (showRichNoteLinkDialog) {
        RichNoteLinkPickerDialog(
            notes = allNotes,
            currentNoteId = noteId,
            currentNoteTitle = titleDraft,
            linkedTitles = NoteLinks.linkedTitleKeys(bodyDraft, checklistDraft.map { it.text }),
            onPick = { pickedTitle ->
                showRichNoteLinkDialog = false
                if (NoteLinks.alreadyLinked(bodyDraft, checklistDraft.map { it.text }, pickedTitle, titleDraft)) {
                    viewModel.emitMessage("Already linked")
                } else {
                    pushUndoState()
                    richEditorState.insertNoteLink(pickedTitle)
                }
            },
            onDismiss = { showRichNoteLinkDialog = false },
        )
    }
    if (showConflict && conflictOther != null) {
        ConflictDialog(
            mine = currentDetails.conflictSnapshot(),
            other = conflictOther,
            onChoose = { choice ->
                showConflict = false
                viewModel.resolveConflict(noteId, choice)
            },
            onDismiss = { showConflict = false },
        )
    }

    if (showPowerTools) {
        com.example.power.NotePowerToolsDialog(
            details = currentDetails,
            viewModel = viewModel,
            onDismiss = { showPowerTools = false },
            onLaunch = onLaunchExternalIntent,
            beforeAction = { if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = false) },
        )
    }
    if (showGoogleAppsDialog) {
        GoogleAppsNoteDialog(
            details = currentDetails,
            repository = viewModel.repository,
            onDismiss = { showGoogleAppsDialog = false },
            onShowMessage = { viewModel.emitMessage(it) },
            beforeExport = { if (mode == NoteInteractionMode.EDIT) commitEdits(recordVersion = false) },
            onMention = { name ->
                if (mode == NoteInteractionMode.EDIT) {
                    bodyDraft = ContactMentions.appendMention(bodyDraft, name)
                } else {
                    scope.launch {
                        viewModel.repository.saveNoteEdits(
                            note = currentDetails.note.copy(body = ContactMentions.appendMention(currentDetails.note.body, name)),
                            checklistItems = currentDetails.sortedChecklist,
                            recordVersion = true,
                            versionLabel = "Mentioned $name",
                        )
                    }
                }
            },
        )
    }

    openPerson?.let { person ->
        PersonNotesDialog(
            person = person,
            repository = viewModel.repository,
            onDismiss = { openPerson = null },
            onOpenNote = { id ->
                openPerson = null
                if (id != noteId) onOpenNote(id, false)
            },
            onShowMessage = { viewModel.emitMessage(it) },
        )
    }

    if (showSetPasswordDialog) {
        SetNotePasswordDialog(
            onConfirm = { password ->
                showSetPasswordDialog = false
                viewModel.setNotePassword(noteId, password)
            },
            onDismiss = { showSetPasswordDialog = false },
        )
    }

    if (showShareLiveDialog) {
        ShareLiveListDialog(
            noteId = noteId,
            viewModel = viewModel,
            requestConsent = requestDriveConsent,
            onDismiss = { showShareLiveDialog = false },
            onCopyLink = { link ->
                copyToClipboard(context, link)
                viewModel.emitMessage("Link copied. People you invited can paste it in Shared lists.")
            },
        )
    }

    if (showCoverDialog) {
        com.example.ui.components.CoverDialog(
            details = currentDetails,
            onPick = { key -> viewModel.setCover(noteId, key); showCoverDialog = false },
            onDismiss = { showCoverDialog = false },
        )
    }

    pendingExitAction?.let { exitAction ->
        MyKeepModalDialog(
            onDismissRequest = { pendingExitAction = null },
            title = { Text("Unsaved changes") },
            text = { Text("Save your changes to this note before leaving, or discard them?") },
            confirmButton = {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        onClick = { pendingExitAction = null },
                        modifier = Modifier.testTag("unsaved_cancel_button"),
                    ) {
                        Text("Keep editing")
                    }
                    OutlinedButton(
                        onClick = {
                            pendingExitAction = null
                            val persisted = details
                            if (persisted != null && isPersistedNoteEmpty(persisted)) {
                                viewModel.discardEmptyNote(noteId)
                            } else if (persisted != null) {
                                titleDraft = persisted.note.title
                                bodyDraft = persisted.note.body
                                noteTypeDraft = persisted.note.noteType
                                checklistDraft = persisted.sortedChecklist
                                newItemInput = ""
                            }
                            exitAction()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("unsaved_discard_button"),
                    ) {
                        Text("Discard")
                    }
                    Button(
                        onClick = {
                            pendingExitAction = null
                            commitEdits(
                                recordVersion = true,
                                label = "Saved on exit",
                                checkDuplicate = true,
                                onExit = true,
                            )
                            exitAction()
                        },
                        modifier = Modifier.testTag("unsaved_save_button"),
                    ) {
                        Text("Save")
                    }
                }
            },
            modifier = Modifier.testTag("unsaved_changes_dialog"),
        )
    }

    if (showWebImageSearch) {
        com.example.ui.components.WebImageSearchDialog(
            keyStore = viewModel.webImageKeys,
            destDir = viewModel.attachmentsDir(),
            onDismiss = { showWebImageSearch = false },
            onAdd = { downloaded ->
                showWebImageSearch = false
                viewModel.saveWebImages(downloaded, targetNoteId = noteId)
            },
        )
    }

    // Version History Dialog
    if (showAiSheet) {
        details?.let { d ->
            val tagPath = { id: String -> com.example.ai.AiTools.tagPath(id, allTagsForAi) }
            com.example.ai.AiNoteSheet(
                keys = viewModel.aiKeys,
                details = d.copy(note = d.note.copy(title = titleDraft, noteType = noteTypeDraft), checklistItems = checklistDraft),
                body = bodyDraft,
                selection = aiSheet,
                allTags = allTagsForAi.map { tagPath(it.id) }.distinct().sorted(),
                noteTags = d.tags.map { tagPath(it.id) },
                onApply = { edit ->
                    scope.launch {
                        // Save what's being typed, keep it in the history as "Before AI", then apply.
                        viewModel.repository.saveNoteEdits(d.note.copy(title = titleDraft, body = bodyDraft, noteType = noteTypeDraft), checklistDraft, recordVersion = false)
                        viewModel.snapshotBeforeAi(noteId)
                        pushUndoState()
                        edit.title?.let { titleDraft = it }
                        edit.body?.let { bodyDraft = it }
                        if (edit.clearBody) bodyDraft = ""
                        edit.items?.let { items ->
                            val keep = if (edit.keepItems) checklistDraft else emptyList()
                            checklistDraft = keep + items.mapIndexed { i, t -> ChecklistItemEntity(noteId = noteId, text = t, sortOrder = keep.size + i) }
                            noteTypeDraft = NoteType.CHECKLIST
                        }
                        commitEdits(recordVersion = true, label = edit.label)
                        if (edit.tagPaths.isNotEmpty()) viewModel.addTagPathsToNote(noteId, edit.tagPaths)
                        viewModel.emitMessage("Done. Undo it from History if you change your mind.")
                    }
                },
                onSetReminder = { at -> viewModel.setAiReminder(noteId, at) },
                onNewNote = { title, body, items -> viewModel.createNoteFromAi(title, body, items, d.tags.map { it.id }) },
                onReminderNotes = { list -> viewModel.createReminderNotesFromAi(list, titleDraft, d.tags.map { it.id }) },
                onAskAssistant = {
                    viewModel.askAiAbout(noteId, titleDraft)
                    onOpenAiAssistant()
                },
                onDeepInsights = {
                    focusMode = false
                    pendingDeepRun = true
                    deepInsightsRequest += 1
                },
                onDismiss = { showAiSheet = false },
            )
        }
    }

    if (showVersionSheet) {
        val draftText = remember(bodyDraft, checklistDraft) {
            versionComparableText(bodyDraft, checklistDraft.map { it.text to it.isChecked })
        }
        VersionHistoryDialog(
            versions = currentDetails.sortedVersions,
            currentTitle = titleDraft,
            currentText = draftText,
            versionText = { ver ->
                versionComparableText(
                    ver.bodySnapshot,
                    viewModel.repository.decodeChecklist(ver.checklistJsonSnapshot).map { it.text to it.isChecked },
                )
            },
            onRestore = { version ->
                val unsavedEdits = if (mode == NoteInteractionMode.EDIT) {
                    currentDetails.note.copy(title = titleDraft, body = bodyDraft, noteType = noteTypeDraft) to checklistDraft
                } else {
                    null
                }
                titleDraft = version.titleSnapshot
                bodyDraft = version.bodySnapshot
                showVersionSheet = false
                isSavingDraft = true
                scope.launch {
                    try {
                        // Save unsaved edits first so they are in history too and can be restored.
                        unsavedEdits?.let { (note, items) ->
                            viewModel.repository.saveNoteEdits(note, items, recordVersion = true, versionLabel = "Unsaved edits before restore")
                        }
                        viewModel.repository.restoreVersion(noteId, version)
                        initializedFromDb = false
                        mode = NoteInteractionMode.READ
                        viewModel.emitMessage("Restored previous note version")
                    } finally {
                        isSavingDraft = false
                    }
                }
            },
            onDismiss = { showVersionSheet = false },
        )
    }

    if (showRepeatDialog) {
        RecurrenceDialog(
            current = Recurrence.parse(currentDetails.note.recurrenceRule),
            onSave = { recurrence ->
                viewModel.setRecurrence(noteId, recurrence)
                showRepeatDialog = false
            },
            onDismiss = { showRepeatDialog = false },
        )
    }

    if (showCaptureTools) {
        CaptureToolsDialog(details = currentDetails, viewModel = viewModel, onDismiss = { showCaptureTools = false })
    }

    if (showWhenDoneDialog) {
        WhenDoneDialog(
            note = currentDetails.note,
            onSave = { choice, expiresAt ->
                viewModel.setWhenDone(noteId, choice, expiresAt)
                showWhenDoneDialog = false
            },
            onDismiss = { showWhenDoneDialog = false },
        )
    }

    // Time Reminder Dialog
    if (showReminderDialog) {
        TimeReminderDialog(
            currentReminderMillis = currentDetails.note.reminderTimeMillis,
            autoSyncCalendarDefault = homeState.preferences.autoSyncCalendar,
            onSaveReminder = { millis, autoCal ->
                viewModel.setTimeReminder(noteId, millis, autoCal)
                showReminderDialog = false
            },
            onDismiss = { showReminderDialog = false },
        )
    }

    // Location & GPS Geofence Dialog
    if (showLocationDialog) {
        LocationReminderDialog(
            currentNote = currentDetails.note,
            onResolveAddress = { query -> viewModel.resolveLocationInput(query) },
            onFetchCurrentGps = { viewModel.fetchCurrentGpsLocation() },
            onRequestLocationPermissions = {
                val perms = buildList {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }.toTypedArray()
                locationPermissionLauncher.launch(perms)
            },
            hasLocationPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED,
            onSaveLocation = { name, address, lat, lng, radius, enableGeofence ->
                viewModel.attachLocationAndActivateGeofence(
                    noteId = noteId,
                    locationName = name,
                    locationAddress = address,
                    lat = lat,
                    lng = lng,
                    radiusMeters = radius,
                    enableArrivalAlert = enableGeofence,
                )
                showLocationDialog = false
            },
            onClearLocation = {
                viewModel.clearLocationFromNote(noteId)
                showLocationDialog = false
            },
            onDismiss = { showLocationDialog = false },
        )
    }

    // Full-screen image viewer (tap an image to open; long-press inside to save, copy or share)
    fullScreenImageIndex?.let { startIndex ->
        val images = currentDetails.attachments.viewableImages()
        if (images.isNotEmpty()) {
            FullScreenImageViewer(
                images = images.map { ViewerImage(File(it.localPath), it.mimeType, it.caption) },
                initialIndex = startIndex,
                onDismiss = { fullScreenImageIndex = null },
            )
        }
    }
    if (showTextCleanup) {
        TextCleanupDialog(
            initialText = bodyDraft,
            onApply = { cleaned, label ->
                showTextCleanup = false
                if (mode == NoteInteractionMode.EDIT) {
                    pushUndoState()
                    bodyDraft = cleaned
                } else {
                    bodyDraft = cleaned
                    commitEdits(recordVersion = true, label = label)
                }
                viewModel.emitMessage("Applied $label")
            },
            onDismiss = { showTextCleanup = false },
        )
    }
    if (showReferencePicker) {
        ReferenceNotePickerDialog(
            notes = allNotesForRef,
            currentNoteId = noteId,
            onSelect = { picked ->
                referenceNoteId = picked.note.id
                showReferenceInline = true
                showReferencePicker = false
            },
            onDismiss = { showReferencePicker = false },
        )
    }
    peekNote?.let { peeking ->
        QuickPeekNoteDialog(
            details = peeking,
            tags = homeState.allTags,
            onOpenNote = { id ->
                peekNote = null
                openNoteById(id)
            },
            onPinReference = { id ->
                peekNote = null
                referenceNoteId = id
                showReferenceInline = true
            },
            onDismiss = { peekNote = null },
        )
    }
    if (focusMode) {
        FocusModeEditor(
            title = titleDraft,
            body = bodyDraft,
            onTitleChange = {
                pushUndoState()
                titleDraft = it
            },
            onBodyChange = {
                pushUndoState()
                bodyDraft = it
            },
            onExit = { focusMode = false },
            background = pageBackground,
        )
    }
    }
}

/** Body plus checklist lines, the text compared when previewing a version. */
private fun versionComparableText(body: String, items: List<Pair<String, Boolean>>): String = buildString {
    append(body)
    if (items.isNotEmpty()) {
        if (body.isNotEmpty()) append('\n')
        append(items.joinToString("\n") { (text, checked) -> (if (checked) "[x] " else "[ ] ") + text })
    }
}

/** Image and drawing attachments whose files exist on disk, in display order. */
private fun List<AttachmentEntity>.viewableImages(): List<AttachmentEntity> =
    filter { (it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING) && File(it.localPath).exists() }

@Composable
private fun ChecklistSection(
    mode: NoteInteractionMode,
    items: List<ChecklistItemEntity>,
    moveCheckedToBottom: Boolean,
    onToggleMoveCheckedToBottom: () -> Unit,
    onSortByAisle: () -> Unit,
    newItemInput: String,
    onNewItemInputChange: (String) -> Unit,
    onAddItem: () -> Unit,
    onToggleItem: (String) -> Unit,
    onUpdateItemText: (String, String) -> Unit,
    onToggleIndent: (String) -> Unit,
    onDeleteItem: (String) -> Unit,
    onUncheckAll: () -> Unit,
    onSortChecked: () -> Unit,
    onClearChecked: () -> Unit,
    findStartIndex: Int = 0,
    onActiveFindY: ((Int) -> Unit)? = null,
) {
    val done = items.count { it.isChecked }
    val total = items.size
    val noteTypo = LocalNoteTypography.current
    val find = LocalNoteFind.current
    val isDark = LocalIsDarkTheme.current

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("checklist_section"),
    ) {
        com.example.power.ChecklistTotalsRow(items)
        // Checklist Superpowers Header & Progress Bar
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$done of $total completed",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("checklist_progress_label"),
                    )
                    Text(
                        text = if (total == 0) "0%" else "${(done * 100) / total}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else done.toFloat() / total.toFloat() },
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                )
                if (mode == NoteInteractionMode.EDIT) Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(
                        onClick = onUncheckAll,
                        label = { Text("Uncheck all") },
                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("checklist_uncheck_all_button"),
                    )
                    AssistChip(
                        onClick = onSortChecked,
                        label = { Text("Sort checked") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("checklist_sort_checked_button"),
                    )
                    AssistChip(
                        onClick = onSortByAisle,
                        label = { Text("Sort by Aisle") },
                        leadingIcon = { Icon(Icons.Default.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.testTag("checklist_sort_aisle_button"),
                    )
                    FilterChip(
                        selected = moveCheckedToBottom,
                        onClick = onToggleMoveCheckedToBottom,
                        label = { Text("Ticked to bottom") },
                        leadingIcon = if (moveCheckedToBottom) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        },
                        modifier = Modifier.testTag("checklist_move_checked_toggle"),
                    )
                    if (done > 0) {
                        AssistChip(
                            onClick = onClearChecked,
                            label = { Text("Clear checked") },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("checklist_clear_checked_button"),
                        )
                    }
                }
            }
        }

        // With "ticked to bottom" on, show open items first and ticked ones under a divider,
        // even for lists saved before the setting was turned on.
        val displayItems = if (moveCheckedToBottom) {
            items.filterNot { it.isChecked } + items.filter { it.isChecked }
        } else {
            items
        }
        val firstCheckedId = if (moveCheckedToBottom && done in 1 until total) displayItems.firstOrNull { it.isChecked }?.id else null
        var focusedItemId by remember { mutableStateOf<String?>(null) }
        val itemFindStarts = remember(displayItems, find.query, find.options, findStartIndex) {
            var cursor = findStartIndex
            displayItems.map { it ->
                val s = cursor
                if (find.active) cursor += EditingTools.findMatches(it.text, find.query, find.options).size
                s to cursor
            }
        }
        displayItems.forEachIndexed { itemIdx, item ->
            val (itemStartIdx, itemEndIdx) = itemFindStarts.getOrElse(itemIdx) { findStartIndex to findStartIndex }
            val itemHasActiveFind = find.active && find.activeIndex in itemStartIdx until itemEndIdx
            val itemTrackMod = if (itemHasActiveFind && onActiveFindY != null) {
                Modifier.onGloballyPositioned { onActiveFindY(it.positionInParent().y.roundToInt()) }
            } else {
                Modifier
            }
            if (item.id == firstCheckedId) {
                Text(
                    text = "$done ticked",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = 6.dp, start = 4.dp)
                        .testTag("checklist_ticked_divider"),
                )
            }
            if (mode == NoteInteractionMode.READ) {
                val readItemText = remember(item.text, find, itemStartIdx, isDark) {
                    applyFindHighlights(AnnotatedString(item.text), find, itemStartIdx, isDark).first
                }
                Row(
                    modifier = itemTrackMod
                        .fillMaxWidth()
                        .padding(start = (item.indentLevel * 20).dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Checkbox(
                        checked = item.isChecked,
                        onCheckedChange = { onToggleItem(item.id) },
                        enabled = false,
                        modifier = Modifier.testTag("checklist_checkbox_${item.id}"),
                    )
                    SelectionContainer(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = 12.dp, bottom = 8.dp, end = 4.dp),
                    ) {
                        Text(
                            text = readItemText,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None
                            ).withNoteTypography(noteTypo),
                            color = if (item.isChecked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            } else {
                val isFocused = focusedItemId == item.id
                val editItemFindVisual = remember(find, itemStartIdx, isDark) {
                    FindHighlightVisualTransformation(find, itemStartIdx, isDark)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isFocused) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    border = BorderStroke(
                        width = if (isFocused || itemHasActiveFind) 1.5.dp else 1.dp,
                        color = if (isFocused || itemHasActiveFind) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = itemTrackMod
                        .fillMaxWidth()
                        .padding(start = (item.indentLevel * 20).dp),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Checkbox(
                                checked = item.isChecked,
                                onCheckedChange = { onToggleItem(item.id) },
                                enabled = true,
                                modifier = Modifier.testTag("checklist_checkbox_${item.id}"),
                            )
                            BasicTextField(
                                value = item.text,
                                onValueChange = { onUpdateItemText(item.id, it) },
                                singleLine = false,
                                maxLines = Int.MAX_VALUE,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = if (item.isChecked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None,
                                ).withNoteTypography(noteTypo),
                                visualTransformation = editItemFindVisual,
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                decorationBox = { inner ->
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        if (item.text.isEmpty()) {
                                            Text(
                                                text = "List item",
                                                style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                            )
                                        }
                                        inner()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(top = 12.dp, bottom = 6.dp, end = 12.dp)
                                    .onFocusChanged { if (it.isFocused) focusedItemId = item.id }
                                    .testTag("checklist_item_input_${item.id}"),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 40.dp, end = 4.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { onToggleIndent(item.id) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("checklist_indent_${item.id}"),
                            ) {
                                Icon(
                                    if (item.indentLevel == 0) Icons.AutoMirrored.Filled.FormatIndentIncrease else Icons.AutoMirrored.Filled.FormatIndentDecrease,
                                    contentDescription = "Toggle sub-item indent",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { onDeleteItem(item.id) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("checklist_delete_${item.id}"),
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove checklist item",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (mode == NoteInteractionMode.EDIT) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newItemInput,
                    onValueChange = onNewItemInputChange,
                    placeholder = { Text("Add checklist item…") },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 8,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("add_checklist_item_input"),
                )
                Button(
                    onClick = onAddItem,
                    modifier = Modifier.testTag("add_checklist_item_button"),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add item")
                }
            }
        }
    }
}

@Composable
private fun RecurringNoteBanner(
    recurrence: Recurrence,
    nextResetAt: Long?,
    onEdit: () -> Unit,
    onResetNow: () -> Unit,
) {
    val nextText = nextResetAt?.let {
        val format = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        " · next reset ${format.format(java.util.Date(it))}"
    }.orEmpty()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recurring_note_banner"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Repeat, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = recurrence.describe() + nextText,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp)
                    .clickable(onClick = onEdit),
            )
            TextButton(onClick = onResetNow, modifier = Modifier.testTag("recurring_reset_now_button")) {
                Text("Reset now")
            }
        }
    }
}

@Composable
private fun LocationReminderCard(
    details: NoteWithDetails,
    onOpenGoogleMaps: () -> Unit,
    onOpenStreetView: () -> Unit,
    onEditLocation: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("location_reminder_card"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Column {
                        Text(
                            text = details.note.locationName ?: "Saved Location",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        details.note.locationAddress?.let { addr ->
                            Text(
                                text = addr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
                TextButton(onClick = onEditLocation) { Text("Edit") }
            }

            if (details.note.locationLat != null && details.note.locationLng != null) {
                val gpsLine = String.format(
                    Locale.US,
                    "GPS: %.5f, %.5f • Radius ${details.note.locationRadiusMeters.toInt()}m • %s",
                    details.note.locationLat,
                    details.note.locationLng,
                    if (details.note.isGeofenceActive) "Arrival Alert Active" else "Alert Off",
                )
                Text(
                    text = gpsLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = onOpenGoogleMaps,
                    label = { Text("Google Maps") },
                    leadingIcon = { Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("open_google_maps_button"),
                )
                AssistChip(
                    onClick = onOpenStreetView,
                    label = { Text("Street View") },
                    leadingIcon = { Icon(Icons.Default.Streetview, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("open_street_view_button"),
                )
            }
        }
    }
}

@Composable
private fun CrossAppActionCard(
    details: NoteWithDetails,
    onPushToCalendar: () -> Unit,
    onSetClockAlarm: () -> Unit,
    onPushToTaskManager: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cross_app_action_card"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            details.note.reminderTimeMillis?.let { millis ->
                val fmt = remember(millis) {
                    SimpleDateFormat("EEE, MMM d • h:mm a", Locale.getDefault()).format(Date(millis))
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.Alarm, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                    Text(
                        text = "Reminder: $fmt",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
            Text(
                text = "GOOGLE SUITE & DEFAULT APPS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(
                    onClick = onPushToCalendar,
                    label = { Text(if (details.note.calendarEventId != null) "Update Calendar" else "Google Calendar") },
                    leadingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("push_google_calendar_button"),
                )
                AssistChip(
                    onClick = onSetClockAlarm,
                    label = { Text("Clock alarm") },
                    leadingIcon = { Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("set_clock_alarm_button"),
                )
                AssistChip(
                    onClick = onPushToTaskManager,
                    label = { Text("Send to Tasks") },
                    leadingIcon = { Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("push_task_manager_button"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttachmentsSection(
    attachments: List<AttachmentEntity>,
    canDelete: Boolean,
    transcribingIds: Set<String>,
    canTranscribe: Boolean,
    onTranscribe: (AttachmentEntity) -> Unit,
    onDeleteAttachment: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    onGrabText: (AttachmentEntity) -> Unit = {},
    onScanQr: () -> Unit = {},
    onOpenImage: (AttachmentEntity) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        attachments.forEach { att ->
            when (att.type) {
                AttachmentType.IMAGE, AttachmentType.DRAWING -> {
                    val isCleanQr = com.example.capture.QrPhotoTools.isCleanQrCaption(att.caption)
                    Box(
                        modifier = if (isCleanQr) {
                            Modifier
                                .widthIn(max = 260.dp)
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                        }
                    ) {
                        if (File(att.localPath).exists()) {
                            AsyncImage(
                                model = File(att.localPath),
                                contentDescription = att.caption.ifBlank { att.type },
                                contentScale = if (isCleanQr) ContentScale.Fit else ContentScale.Crop,
                                modifier = if (isCleanQr) {
                                    Modifier
                                        .fillMaxSize()
                                        .padding(8.dp)
                                        .clickable(onClickLabel = "View full screen") { onOpenImage(att) }
                                        .testTag("attachment_image_${att.id}")
                                } else {
                                    Modifier
                                        .fillMaxWidth()
                                        .height(190.dp)
                                        .clickable(onClickLabel = "View full screen") { onOpenImage(att) }
                                        .testTag("attachment_image_${att.id}")
                                },
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(80.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${att.type}: ${att.caption}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (canDelete) {
                            IconButton(
                                onClick = { onDeleteAttachment(att.id) },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), CircleShape),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Remove attachment")
                            }
                        }
                    }
                    if (isCleanQr) {
                        Text(
                            text = att.caption,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("clean_qr_caption_${att.id}"),
                        )
                    } else if (File(att.localPath).exists()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AssistChip(
                                onClick = { onGrabText(att) },
                                label = { Text("Grab image text") },
                                leadingIcon = { Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                modifier = Modifier.testTag("grab_image_text_${att.id}"),
                            )
                            if (att.type == AttachmentType.IMAGE) {
                                AssistChip(
                                    onClick = onScanQr,
                                    label = { Text("Scan for QR") },
                                    leadingIcon = { Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier.testTag("scan_qr_button_${att.id}"),
                                )
                            }
                        }
                    }
                }
                AttachmentType.VOICE -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(att.caption.ifBlank { "Voice Note" }, style = MaterialTheme.typography.titleSmall)
                                if (att.durationMs > 0) {
                                    Text("${att.durationMs / 1000}s audio clip", style = MaterialTheme.typography.bodySmall)
                                }
                                when {
                                    att.id in transcribingIds -> Text(
                                        "Transcribing…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    att.transcript.isNotBlank() && att.transcript != att.caption -> Text(
                                        "“${att.transcript}”",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("voice_transcript_preview"),
                                    )
                                    att.transcript.isBlank() && canTranscribe && att.localPath.isNotBlank() -> TextButton(
                                        onClick = { onTranscribe(att) },
                                        modifier = Modifier.testTag("voice_transcribe_button"),
                                    ) { Text("Transcribe for search") }
                                }
                            }
                            if (canDelete) {
                                IconButton(onClick = { onDeleteAttachment(att.id) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Delete voice note")
                                }
                            }
                        }
                    }
                }
                AttachmentType.VIDEO -> com.example.ui.components.VideoAttachment(
                    attachment = att,
                    canDelete = canDelete,
                    onDelete = { onDeleteAttachment(att.id) },
                )
                AttachmentType.DOCUMENT -> com.example.ui.components.DocumentAttachmentRow(
                    attachment = att,
                    canDelete = canDelete,
                    onDelete = { onDeleteAttachment(att.id) },
                )
                AttachmentType.LINK_PREVIEW -> {
                    val host = LinkPreviewParser.hostOf(att.localPath)
                    Surface(
                        onClick = { onOpenLink(att.localPath) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("link_preview_${att.id}"),
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    att.caption.ifBlank { att.localPath },
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (host != null) {
                                    Text(host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TagPickerDialog(
    allTags: List<TagEntity>,
    tagBreadcrumbs: Map<String, String>,
    attachedTagIds: Set<String>,
    onToggleTag: (String, Boolean) -> Unit,
    onCreateTagPath: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var quickPath by remember { mutableStateOf("") }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quickPath,
                        onValueChange = { quickPath = it },
                        placeholder = { Text("e.g. Work/Projects/Q4") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_tag_path_input"),
                    )
                    Button(
                        onClick = {
                            if (quickPath.isNotBlank()) {
                                onCreateTagPath(quickPath)
                                quickPath = ""
                            }
                        },
                        modifier = Modifier.testTag("quick_tag_path_add"),
                    ) {
                        Text("Add")
                    }
                }
                HorizontalDivider()
                if (allTags.isEmpty()) {
                    Text("Create a nested tag path above using / (like Personal/Travel).")
                } else {
                    allTags.forEach { tag ->
                        val checked = tag.id in attachedTagIds
                        val crumb = tagBreadcrumbs[tag.id] ?: tag.name
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleTag(tag.id, !checked) }
                                .padding(vertical = 4.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { onToggleTag(tag.id, it) })
                            Text(crumb, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun TimeReminderDialog(
    currentReminderMillis: Long?,
    autoSyncCalendarDefault: Boolean,
    onSaveReminder: (Long?, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var autoCalendar by remember { mutableStateOf(autoSyncCalendarDefault) }
    val now = System.currentTimeMillis()
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Schedule reminder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Choose a quick schedule:", style = MaterialTheme.typography.bodyMedium)
                listOf(
                    "In 30 minutes" to (now + 30 * 60_000L),
                    "In 2 hours" to (now + 120 * 60_000L),
                    "Tomorrow morning (9:00 AM)" to (now + 24 * 3_600_000L),
                ).forEachIndexed { idx, (label, millis) ->
                    OutlinedButton(
                        onClick = { onSaveReminder(millis, autoCalendar) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reminder_preset_$idx"),
                    ) {
                        Text(label)
                    }
                }
                com.example.ui.components.FollowUpChips(onPick = { millis -> onSaveReminder(millis, autoCalendar) })
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Auto-push to Google Calendar", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = autoCalendar, onCheckedChange = { autoCalendar = it })
                }
            }
        },
        dismissButton = {
            if (currentReminderMillis != null) {
                TextButton(onClick = { onSaveReminder(null, false) }) {
                    Text("Clear reminder", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun LocationReminderDialog(
    currentNote: com.example.data.local.NoteEntity,
    onResolveAddress: suspend (String) -> com.example.integrations.ResolvedLocation?,
    onFetchCurrentGps: suspend () -> com.example.integrations.ResolvedLocation?,
    onRequestLocationPermissions: () -> Unit,
    hasLocationPermission: Boolean,
    onSaveLocation: (String, String, Double?, Double?, Float, Boolean) -> Unit,
    onClearLocation: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var placeName by remember { mutableStateOf(currentNote.locationName.orEmpty()) }
    var addressOrCoords by remember { mutableStateOf(currentNote.locationAddress.orEmpty()) }
    var latText by remember { mutableStateOf(currentNote.locationLat?.toString().orEmpty()) }
    var lngText by remember { mutableStateOf(currentNote.locationLng?.toString().orEmpty()) }
    var radiusMeters by remember { mutableFloatStateOf(currentNote.locationRadiusMeters.coerceIn(50f, 1000f)) }
    var enableGeofence by remember { mutableStateOf(currentNote.isGeofenceActive || true) }
    var lookupStatus by remember { mutableStateOf<String?>(null) }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Location reminder") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = placeName,
                    onValueChange = { placeName = it },
                    label = { Text("Place label (e.g. Trader Joe's)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("location_name_input"),
                )
                OutlinedTextField(
                    value = addressOrCoords,
                    onValueChange = { addressOrCoords = it },
                    label = { Text("Street address or GPS (lat, lng)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("location_address_input"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val resolved = onResolveAddress(addressOrCoords)
                                if (resolved != null) {
                                    if (placeName.isBlank()) placeName = resolved.displayName
                                    addressOrCoords = resolved.address
                                    latText = resolved.latitude.toString()
                                    lngText = resolved.longitude.toString()
                                    lookupStatus = "Resolved GPS: %.4f, %.4f".format(Locale.US, resolved.latitude, resolved.longitude)
                                } else {
                                    lookupStatus = "Enter coordinates (e.g. 37.4220, -122.0841) or check network."
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("resolve_location_button"),
                    ) {
                        Text("Geocode")
                    }
                    OutlinedButton(
                        onClick = {
                            if (!hasLocationPermission) {
                                onRequestLocationPermissions()
                            } else {
                                scope.launch {
                                    val loc = onFetchCurrentGps()
                                    if (loc != null) {
                                        if (placeName.isBlank()) placeName = loc.displayName
                                        addressOrCoords = loc.address
                                        latText = loc.latitude.toString()
                                        lngText = loc.longitude.toString()
                                        lookupStatus = "Captured current GPS position"
                                    } else {
                                        lookupStatus = "Current GPS fix unavailable right now."
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Use GPS")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = latText,
                        onValueChange = { latText = it },
                        label = { Text("Latitude") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("location_lat_input"),
                    )
                    OutlinedTextField(
                        value = lngText,
                        onValueChange = { lngText = it },
                        label = { Text("Longitude") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("location_lng_input"),
                    )
                }
                lookupStatus?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
                Text("Geofence arrival radius: ${radiusMeters.toInt()} meters", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = radiusMeters,
                    onValueChange = { radiusMeters = it },
                    valueRange = 50f..1000f,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Notify on physical GPS arrival", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = enableGeofence, onCheckedChange = { enableGeofence = it })
                }
                if (!hasLocationPermission && enableGeofence) {
                    TextButton(onClick = onRequestLocationPermissions) {
                        Text("Allow location and notifications")
                    }
                }
            }
        },
        dismissButton = {
            if (currentNote.locationName != null || currentNote.locationAddress != null) {
                TextButton(onClick = onClearLocation) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val lat = latText.toDoubleOrNull()
                    val lng = lngText.toDoubleOrNull()
                    onSaveLocation(placeName, addressOrCoords, lat, lng, radiusMeters, enableGeofence)
                },
                modifier = Modifier.testTag("save_location_reminder_button"),
            ) {
                Text("Save location")
            }
        }
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MyKeep", text))
}

private fun copyFormattedToClipboard(
    context: Context,
    title: String,
    body: String,
    noteType: String,
    checklist: List<ChecklistItemEntity>,
) {
    val html = ProductivityTools.noteToRichHtml(title, body, noteType, checklist)
    val plain = ProductivityTools.noteToPlainText(title, body, checklist)
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newHtmlText("MyKeep", plain, html))
}

/** Keep-style editor fields: no outline or underline, just text on the note surface. */
@Composable
private fun borderlessFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Color.Transparent,
    unfocusedBorderColor = Color.Transparent,
    disabledBorderColor = Color.Transparent,
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
)

/** Shown when something in READ mode would change the note. */
private const val READ_ONLY_MESSAGE = "Read-only. Tap EDIT to change this note"

private suspend fun exportNoteToSheet(
    token: String,
    details: NoteWithDetails,
    viewModel: MyKeepViewModel,
    onLaunch: (Intent) -> Unit,
) {
    runCatching { DriveExtras.createSheet(token, details.note.title.ifBlank { "MyKeep list" }, details.sheetCsv()) }
        .onSuccess { up ->
            viewModel.emitMessage("Made a Google Sheet from this note", actionLabel = "Open") {
                onLaunch(Intent(Intent.ACTION_VIEW, Uri.parse(up.url)))
            }
        }
        .onFailure { viewModel.emitMessage(it.message ?: "Couldn't make the Google Sheet") }
}
