package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.first
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Policy
import com.example.ui.components.InsightDrawerItems
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ViewTimeline
import androidx.compose.material.icons.filled.ViewKanban
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import com.example.ui.screens.MeetingNotesScreen
import com.example.ui.screens.DuplicateFinderScreen
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.repository.NotesRepository
import com.example.ui.components.AppVersionLink
import com.example.ui.components.MyKeepModalDialog
import com.example.domain.AutoArchive
import com.example.connect.ConnectedAppsScreen
import com.example.ui.screens.DrawingCanvasScreen
import com.example.ui.screens.DriveAndCrossAppSyncScreen
import com.example.ui.screens.HierarchicalTagsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.components.QuickSwitcherDialog
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.Computer
import com.example.ui.screens.NoteDetailScreen
import com.example.ui.screens.TakeoutImportScreen
import com.example.ui.screens.TemplatesScreen
import com.example.ui.screens.TimelineScreen
import com.example.ui.screens.AskMyKeepScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.HabitsScreen
import com.example.ui.screens.KnowledgeGraphScreen
import com.example.ui.screens.NotesMapScreen
import com.example.ui.screens.StatsScreen
import com.example.ui.screens.VaultSecurityScreen
import com.example.ui.screens.VaultUnlockGateDialog
import com.example.ui.screens.VoiceNoteScreen
import com.example.ui.screens.SharedListsScreen
import com.example.integrations.rememberDocumentScanner
import androidx.compose.material.icons.filled.Groups
import com.example.ui.theme.MyKeepTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object Routes {
    const val HOME = "home"
    const val NOTE_DETAIL = "note/{noteId}?edit={edit}&bottom={bottom}"
    const val TAGS = "tags"
    const val TEMPLATES = "templates"
    const val TAKEOUT = "takeout"
    const val SYNC = "sync"
    const val VAULT = "vault"
    const val DUPLICATES = "duplicates"
    const val MEETING_NOTES = "meeting_notes"
    const val CONNECT = "connect"
    const val DRAWING = "drawing/{noteId}"
    const val VOICE = "voice/{noteId}"
    const val TIMELINE = "timeline"
    const val OPEN_TASKS = "tasks"
    const val SHARED_LISTS = "shared_lists"
    const val AI = "ai"
    const val CAPTURE = "capture"
    const val ORGANISE = "organise?tab={tab}"
    const val ASK = "ask"
    const val DASHBOARD = "dashboard"
    const val HABITS = "habits"
    const val GRAPH = "graph"
    const val MAP = "map"
    const val STATS = "stats"
    const val SPENDING = "spending"

    /** Menu entries that run an action instead of opening a screen. */
    const val ACTION_JOURNAL = "action:journal"
    const val ACTION_RANDOM = "action:random"
    const val ACTION_SEND_CLIP = "action:send_clip"
    const val ACTION_FLOATING_NOTE = "action:floating_note"
    const val TOOLS = "tools?tab={tab}"

    fun tools(tab: String? = null): String = if (tab == null) "tools" else "tools?tab=$tab"

    fun organise(tab: String? = null): String = if (tab == null) "organise" else "organise?tab=$tab"

    fun noteDetail(noteId: String, startInEditMode: Boolean, scrollToBottom: Boolean = false): String =
        "note/$noteId?edit=$startInEditMode&bottom=$scrollToBottom"

    fun drawing(noteId: String): String = "drawing/$noteId"
    fun voice(noteId: String): String = "voice/$noteId"
}

private object AutoJournalOnce {
    @Volatile var done = false
}

/** Asks the app to open a note, e.g. one just made from the Quick Settings tile or widget. */
data class OpenNoteRequest(
    val noteId: String,
    val startInEditMode: Boolean,
    val nonce: Long = System.nanoTime(),
)

@Composable
fun MyKeepApp(
    viewModel: MyKeepViewModel,
    initialOpenNoteId: String? = null,
    onLaunchExternalIntent: (Intent) -> Unit = {},
    openRequest: OpenNoteRequest? = null,
    photoTextRequests: Int = 0,
    briefingRequests: Int = 0,
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val homeState by viewModel.homeUiState.collectAsStateWithLifecycle()
    val aiKeyState by viewModel.aiKeys.state.collectAsStateWithLifecycle()
    val allNotesForSwitcher by viewModel.allNotes.collectAsStateWithLifecycle()
    val allTagsForAppend by viewModel.repository.allTagsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var appendTargetId by remember { mutableStateOf<String?>(null) }
    val appendTargetNote = remember(appendTargetId, allNotesForSwitcher) {
        appendTargetId?.let { id -> allNotesForSwitcher.firstOrNull { it.note.id == id && !it.note.isTrashed && !it.note.isPrivate } }
    }
    LaunchedEffect(appendTargetId, appendTargetNote) {
        if (appendTargetId != null && appendTargetNote == null) appendTargetId = null
    }
    var throwawayCaptureNoteId by remember { mutableStateOf<String?>(null) }
    var showPickAppendTarget by remember { mutableStateOf(false) }
    var quickAppendMode by remember { mutableStateOf<String?>(null) }
    var showHomeWebImages by remember { mutableStateOf(false) }
    var pendingMoveFromNoteId by remember { mutableStateOf<String?>(null) }
    var pendingWebImagesForExisting by remember { mutableStateOf<List<com.example.capture.DownloadedWebImage>?>(null) }

    val launchHomeScanner = rememberDocumentScanner(
        onPages = { pages ->
            val target = appendTargetNote?.note?.id
            scope.launch {
                val id = viewModel.createNoteFromScan(pages, targetNoteId = target)
                withContext(Dispatchers.Main.immediate) {
                    // Images/scans render at the top of NoteDetailScreen; keep scroll at top so they are immediately visible.
                    navController.navigate(Routes.noteDetail(id, startInEditMode = false, scrollToBottom = false))
                }
            }
        },
        onError = { viewModel.emitMessage(it) },
    )
    val cameraNote = rememberCameraNoteActions(
        viewModel = viewModel,
        targetNoteId = { appendTargetNote?.note?.id },
    ) { id, _ ->
        // Visual media renders in AttachmentsSection at the top of NoteDetailScreen.
        navController.navigate(Routes.noteDetail(id, startInEditMode = false, scrollToBottom = false)) { popUpTo(Routes.HOME) }
    }
    val templates by viewModel.templatesFlow.collectAsStateWithLifecycle()
    val syncLogs by viewModel.syncLogsFlow.collectAsStateWithLifecycle()
    val takeoutState by viewModel.takeoutState.collectAsStateWithLifecycle()

    var pendingLockedNote by remember { mutableStateOf<NoteWithDetails?>(null) }
    var showAutoArchiveDialog by remember { mutableStateOf(false) }
    var showSwitcher by remember { mutableStateOf(false) }
    var switcherCommandsOnly by remember { mutableStateOf(false) }
    var showShortcuts by remember { mutableStateOf(false) }

    val darkTheme = when (homeState.preferences.themeMode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> isSystemInDarkTheme()
    }

    val safeLaunchIntent: (Intent) -> Unit = { intent ->
        onLaunchExternalIntent(intent)
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            viewModel.emitMessage("No app found on device to handle this action.")
        }
    }

    LaunchedEffect(initialOpenNoteId) {
        if (!initialOpenNoteId.isNullOrBlank()) {
            // The NavHost is composed inside BoxWithConstraints (a subcomposition), so on a cold
            // start from a reminder notification this effect can run before the nav graph exists.
            // Navigating then throws "Navigation graph has not been set". Wait for the graph.
            navController.currentBackStackEntryFlow.first()
            navController.navigate(Routes.noteDetail(initialOpenNoteId, startInEditMode = false))
        }
    }

    LaunchedEffect(Unit) {
        // Open today's journal entry on start, once per launch, when that setting is on.
        if (!AutoJournalOnce.done && viewModel.insights.prefs.settings.first().autoJournal && initialOpenNoteId == null) {
            AutoJournalOnce.done = true
            navController.currentBackStackEntryFlow.first()
            viewModel.openJournal()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.noteToOpen.collect { id ->
            navController.navigate(Routes.noteDetail(id, startInEditMode = false)) {
                popUpTo(Routes.HOME)
            }
        }
    }
    LaunchedEffect(Unit) {
        viewModel.screenToOpen.collect { screen ->
            val route = when (screen) {
                "notes", "reminders", "archive", "trash" -> Routes.HOME
                "tags" -> Routes.TAGS
                "templates" -> Routes.TEMPLATES
                "vault" -> Routes.VAULT
                "sync" -> Routes.SYNC
                "duplicates" -> Routes.DUPLICATES
                "timeline" -> Routes.TIMELINE
                "tasks" -> Routes.OPEN_TASKS
                "dashboard" -> Routes.DASHBOARD
                "habits" -> Routes.HABITS
                "graph" -> Routes.GRAPH
                "map" -> Routes.MAP
                "stats" -> Routes.STATS
                "shared_lists" -> Routes.SHARED_LISTS
                "meeting_notes" -> Routes.MEETING_NOTES
                "import" -> Routes.TAKEOUT
                else -> null
            } ?: return@collect
            if (route == Routes.HOME) navController.popBackStack(Routes.HOME, inclusive = false)
            else navController.navigate(route) { popUpTo(Routes.HOME) }
        }
    }

    val aiJsonBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val json = viewModel.driveSyncManager.exportLocalBundleJson()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }.onSuccess {
                    viewModel.emitMessage("JSON backup saved")
                }.onFailure {
                    viewModel.emitMessage("Couldn't save the backup: ${it.message ?: "storage error"}")
                }
            }
        }
    }
    val aiMarkdownZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val all = viewModel.repository.getAllNotesOnce()
                    val tags = viewModel.repository.getAllTagsOnce()
                    context.contentResolver.openOutputStream(uri)?.use {
                        com.example.connect.export.MarkdownZipExport.write(all, tags, it)
                    }
                }.onSuccess {
                    viewModel.emitMessage("Markdown .zip saved")
                }.onFailure {
                    viewModel.emitMessage("Couldn't save Markdown .zip: ${it.message ?: "storage error"}")
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        viewModel.exportToRun.collect { format ->
            runCatching {
                when (format) {
                    "json_backup" -> aiJsonBackupLauncher.launch("mykeep-backup.json")
                    "markdown_zip" -> aiMarkdownZipLauncher.launch("MyKeep notes.zip")
                }
            }.onFailure { viewModel.emitMessage("No file picker found on this device.") }
        }
    }

    // A WhatsApp chat export shared to MyKeep: open Capture & expiry to import it.
    LaunchedEffect(Unit) {
        com.example.ui.screens.CaptureInbox.chat.collect { chat ->
            if (chat != null && navController.currentDestination?.route != Routes.CAPTURE) {
                navController.currentBackStackEntryFlow.first()
                navController.navigate(Routes.CAPTURE)
            }
        }
    }

    LaunchedEffect(openRequest) {
        val request = openRequest ?: return@LaunchedEffect
        navController.navigate(Routes.noteDetail(request.noteId, request.startInEditMode)) {
            popUpTo(Routes.HOME)
        }
    }

    // Text from photos: pick an image, read its text on the device, and open the new note.
    val pickPhotoForText = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val target = appendTargetNote?.note?.id
            scope.launch {
                val id = viewModel.captureTextFromPhoto(uri, targetNoteId = target)
                withContext(Dispatchers.Main.immediate) {
                    navController.navigate(Routes.noteDetail(id, startInEditMode = false, scrollToBottom = target != null)) {
                        popUpTo(Routes.HOME)
                    }
                }
            }
        }
    }
    val launchPhotoTextPicker: () -> Unit = {
        runCatching {
            pickPhotoForText.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure { viewModel.emitMessage("No photo picker found on this device.") }
    }
    // "Hey Google, good morning briefing in MyKeep" / the Good morning shortcut.
    var briefingText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(briefingRequests) {
        if (briefingRequests > 0) briefingText = viewModel.morningBriefingText()
    }

    LaunchedEffect(photoTextRequests) {
        if (photoTextRequests > 0) launchPhotoTextPicker()
    }

    /**
     * Back out of the drawing/voice capture screens. A note that was created just for the capture
     * and is still empty (nothing drawn, recorded or typed) is deleted instead of being left behind
     * as a blank "Sketch" / "Voice Note".
     */
    fun cancelCapture(noteId: String) {
        scope.launch(Dispatchers.Main.immediate) {
            // Only notes explicitly created as a temporary shell for a Home capture are throwaway;
            // a capture opened for an existing note (from editor OR Home's pinned target) must NEVER delete it.
            val isThrowaway = noteId == throwawayCaptureNoteId
            if (isThrowaway) throwawayCaptureNoteId = null
            val details = if (isThrowaway) viewModel.repository.getNoteOnce(noteId) else null
            val isEmpty = isThrowaway && details != null &&
                details.attachments.isEmpty() &&
                details.note.body.isBlank() &&
                details.checklistItems.isEmpty()
            val popped = navController.popBackStack()
            if (isEmpty) {
                viewModel.repository.deleteNotePermanently(noteId)
            } else if (!isThrowaway && (!popped || navController.currentDestination?.route == Routes.HOME)) {
                // Returning from a cancelled existing-note capture stays on Home.
            } else if (!popped || navController.currentDestination?.route == Routes.HOME) {
                navController.navigate(Routes.noteDetail(noteId, startInEditMode = false))
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            val result = snackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = event.actionLabel,
                duration = if (event.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                event.onAction?.invoke()
            }
        }
    }

    fun navigateMain(route: String) {
        scope.launch(Dispatchers.Main.immediate) {
            navController.navigate(route)
        }
    }

    fun openNoteRespectingVault(details: NoteWithDetails) {
        if (details.note.isLocked && !homeState.vaultSessionUnlocked) {
            pendingLockedNote = details
        } else {
            // Existing notes ALWAYS open in Read-Only mode!
            navigateMain(Routes.noteDetail(details.note.id, startInEditMode = false))
        }
    }

    fun openDailyNote() {
        scope.launch {
            val id = viewModel.openOrCreateDailyNote()
            withContext(Dispatchers.Main.immediate) {
                navController.navigate(Routes.noteDetail(id, startInEditMode = false)) { popUpTo(Routes.HOME) }
            }
        }
    }

    /** Opens a screen, or runs a menu action (journal, random note, send clipboard, floating note). */
    fun goTo(route: String) {
        when (route) {
            Routes.ACTION_JOURNAL -> viewModel.openJournal()
            Routes.ACTION_RANDOM -> viewModel.openRandomNote()
            Routes.ACTION_SEND_CLIP -> {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                viewModel.sendClip(text)
            }
            Routes.ACTION_FLOATING_NOTE -> com.example.insights.FloatingNoteActivity.launch(context)
            else -> navController.navigate(route)
        }
    }

    fun createAndOpen(type: String, title: String = "") {
        scope.launch {
            val id = viewModel.createNewNote(title = title, noteType = type)
            withContext(Dispatchers.Main.immediate) {
                navController.navigate(Routes.noteDetail(id, startInEditMode = true)) { popUpTo(Routes.HOME) }
            }
        }
    }

    // Everything the search bar and Ctrl+K can run (AppCommands, testdata/commands.json).
    val commandHost = object : CommandHost {
        override fun navigate(route: String) = goTo(route)
        override fun section(section: NavSection) {
            viewModel.setSection(section)
            scope.launch(Dispatchers.Main.immediate) { navController.popBackStack(Routes.HOME, inclusive = false) }
        }
        override fun newNote(type: String) = createAndOpen(type)
        override fun sketch() {
            val target = appendTargetNote?.note?.id
            if (target != null) {
                throwawayCaptureNoteId = null
                navController.navigate(Routes.drawing(target))
                return
            }
            scope.launch {
                val id = viewModel.createNewNote(title = "Sketch", noteType = NoteType.TEXT)
                throwawayCaptureNoteId = id
                withContext(Dispatchers.Main.immediate) { navController.navigate(Routes.drawing(id)) }
            }
        }
        override fun voice() {
            val target = appendTargetNote?.note?.id
            if (target != null) {
                throwawayCaptureNoteId = null
                navController.navigate(Routes.voice(target))
                return
            }
            scope.launch {
                val id = viewModel.createNewNote(title = "Voice Note", noteType = NoteType.TEXT)
                throwawayCaptureNoteId = id
                withContext(Dispatchers.Main.immediate) { navController.navigate(Routes.voice(id)) }
            }
        }
        override fun camera() = cameraNote.takePhoto()
        override fun video() = cameraNote.recordVideo()
        override fun pickImages() = cameraNote.pickImages()
        override fun webImages() { showHomeWebImages = true }
        override fun scan() = launchHomeScanner()
        override fun photoText() = launchPhotoTextPicker()
        override fun daily() = openDailyNote()
        override fun journal() = goTo(Routes.ACTION_JOURNAL)
        override fun random() = goTo(Routes.ACTION_RANDOM)
        override fun floating() = goTo(Routes.ACTION_FLOATING_NOTE)
        override fun briefing() { scope.launch { briefingText = viewModel.morningBriefingText() } }
        override fun sendClipboard() = goTo(Routes.ACTION_SEND_CLIP)
        override fun switcher(commandsOnly: Boolean) {
            switcherCommandsOnly = commandsOnly
            showSwitcher = true
        }
        override fun shortcuts() { showShortcuts = true }
        override fun syncNow() = viewModel.triggerDriveSyncNow(onOpenSyncScreen = { navController.navigate(Routes.SYNC) })
        override fun openUrl(url: String) = safeLaunchIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        override fun setSetting(name: String, value: String) = viewModel.applySetting(name, value)
        override fun askAi(prompt: String) {
            viewModel.openAiWith(prompt)
            navigateMain(Routes.AI)
        }
    }
    fun runCommand(id: String) {
        AppCommands.run(id, commandHost)
    }

    LaunchedEffect(Unit) {
        viewModel.captureToOpen.collect { action ->
            when (action) {
                "photo" -> commandHost.camera()
                "video" -> commandHost.video()
                "scan" -> commandHost.scan()
                "ocr" -> commandHost.photoText()
                "voice" -> commandHost.voice()
                "sketch" -> commandHost.sketch()
                "clipboard" -> {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
                    if (text.isEmpty()) {
                        viewModel.emitMessage("The clipboard is empty.")
                    } else {
                        scope.launch {
                            val id = viewModel.createNewNote(body = text, noteType = NoteType.TEXT)
                            withContext(Dispatchers.Main.immediate) {
                                navController.navigate(Routes.noteDetail(id, startInEditMode = false)) { popUpTo(Routes.HOME) }
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.keyboardCommands.collect { key ->
            when (key) {
                'k' -> { switcherCommandsOnly = false; showSwitcher = !showSwitcher }
                'a' -> { switcherCommandsOnly = true; showSwitcher = true }
                // AI assistant; the screen shows "Add an AI key" when no key is set.
                'j' -> if (navController.currentDestination?.route != Routes.AI) {
                    showSwitcher = false
                    navigateMain(Routes.AI)
                }
                'n' -> createAndOpen(NoteType.TEXT)
                'l' -> createAndOpen(NoteType.CHECKLIST)
                't' -> openDailyNote()
            }
        }
    }

    val noteTypography = remember(homeState.preferences.noteFontScale, homeState.preferences.noteFontWeight) {
        com.example.ui.theme.NoteTypographyPrefs(
            fontScale = homeState.preferences.noteFontScale,
            fontWeight = homeState.preferences.noteFontWeight,
        )
    }

    MyKeepTheme(darkTheme = darkTheme) {
        androidx.compose.runtime.CompositionLocalProvider(
            com.example.ui.theme.LocalNoteTypography provides noteTypography,
        ) {
        // Organising and list power features: trash heads-up, quick add, Gmail label, screenshots, live links.
        com.example.power.PowerBackgroundEffects(
            viewModel = viewModel,
            onOpenOrganise = { tab -> navigateMain(Routes.organise(tab)) },
            onOpenTrash = {
                viewModel.setSection(NavSection.TRASH)
                scope.launch(Dispatchers.Main.immediate) { navController.popBackStack(Routes.HOME, inclusive = false) }
            },
        )
        Box(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isExpandedScreen = maxWidth >= 840.dp

            val insightSettingsState by viewModel.insightSettings.collectAsStateWithLifecycle()
            val appNavContent: @Composable () -> Unit = {
                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = Routes.HOME,
                        // Paper behind every screen, so a screen without its own background never shows the
                        // window's colour (white when the app is dark but the phone is in light mode).
                        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                    ) {
                        composable(Routes.HOME) {
                          Box(Modifier.fillMaxSize()) {
                            HomeScreen(
                                uiState = homeState,
                                showMenuButton = !isExpandedScreen,
                                onOpenDrawer = { scope.launch { drawerState.open() } },
                                onSearchChange = viewModel::setSearchQuery,
                                onToggleLayout = viewModel::toggleLayoutMode,
                                onSelectTypeFilter = viewModel::setTypeFilter,
                                onSelectColorFilter = viewModel::setColorFilter,
                                onClearTagFilter = { viewModel.selectTagFilter(null) },
                                onToggleIncludeSubTags = viewModel::toggleIncludeSubTags,
                                onNoteClick = ::openNoteRespectingVault,
                                onNoteLongPress = viewModel::toggleNoteSelection,
                                onCreateTextNote = {
                                    if (appendTargetNote != null) {
                                        quickAppendMode = "text"
                                    } else {
                                        scope.launch {
                                            val id = viewModel.createNewNote(noteType = NoteType.TEXT)
                                            withContext(Dispatchers.Main.immediate) {
                                                navController.navigate(Routes.noteDetail(id, startInEditMode = true))
                                            }
                                        }
                                    }
                                },
                                onCreateChecklistNote = {
                                    if (appendTargetNote != null) {
                                        quickAppendMode = "checklist"
                                    } else {
                                        scope.launch {
                                            val id = viewModel.createNewNote(noteType = NoteType.CHECKLIST)
                                            withContext(Dispatchers.Main.immediate) {
                                                navController.navigate(Routes.noteDetail(id, startInEditMode = true))
                                            }
                                        }
                                    }
                                },
                                onCreateDrawingNote = {
                                    val target = appendTargetNote?.note?.id
                                    if (target != null) {
                                        throwawayCaptureNoteId = null
                                        navController.navigate(Routes.drawing(target))
                                    } else {
                                        scope.launch {
                                            val id = viewModel.createNewNote(title = "Sketch", noteType = NoteType.TEXT)
                                            throwawayCaptureNoteId = id
                                            withContext(Dispatchers.Main.immediate) {
                                                navController.navigate(Routes.drawing(id))
                                            }
                                        }
                                    }
                                },
                                onCreateVoiceNote = {
                                    val target = appendTargetNote?.note?.id
                                    if (target != null) {
                                        throwawayCaptureNoteId = null
                                        navController.navigate(Routes.voice(target))
                                    } else {
                                        scope.launch {
                                            val id = viewModel.createNewNote(title = "Voice Note", noteType = NoteType.TEXT)
                                            throwawayCaptureNoteId = id
                                            withContext(Dispatchers.Main.immediate) {
                                                navController.navigate(Routes.voice(id))
                                            }
                                        }
                                    }
                                },
                                onScanDocument = launchHomeScanner,
                                onCreatePhotoTextNote = launchPhotoTextPicker,
                                onCameraPhotoNote = cameraNote.takePhoto,
                                onCameraVideoNote = cameraNote.recordVideo,
                                onImageNote = cameraNote.pickImages,
                                onWebImageSearch = { showHomeWebImages = true },
                                appendTargetNote = appendTargetNote,
                                onPickAppendTarget = { showPickAppendTarget = true },
                                onClearAppendTarget = { appendTargetId = null },
                                onOpenDriveSync = {
                                    val signedIn = homeState.preferences.signedInEmail != null
                                    val st = homeState.syncOverview.state
                                    val canDirectSync = signedIn &&
                                        st != com.example.domain.AutoSync.State.OFF &&
                                        st != com.example.domain.AutoSync.State.SIGN_IN &&
                                        st != com.example.domain.AutoSync.State.FAILED
                                    if (canDirectSync) {
                                        viewModel.triggerDriveSyncNow(onOpenSyncScreen = { navController.navigate(Routes.SYNC) })
                                    } else {
                                        navController.navigate(Routes.SYNC)
                                    }
                                },
                                onOpenDriveSyncSettings = { navController.navigate(Routes.SYNC) },
                                onOpenTakeoutImport = { navController.navigate(Routes.TAKEOUT) },
                                onClearSelection = viewModel::clearSelection,
                                onBulkPin = viewModel::bulkPinSelected,
                                onBulkColor = viewModel::bulkColorSelected,
                                onBulkTag = viewModel::bulkTagSelected,
                                onBulkArchive = viewModel::bulkArchiveSelected,
                                onBulkDuplicate = viewModel::bulkDuplicateSelected,
                                onBulkTrash = viewModel::bulkTrashSelected,
                                onBulkMerge = viewModel::mergeSelected,
                                onEmptyTrash = viewModel::emptyTrash,
                                onRestoreNote = viewModel::restoreFromTrash,
                                onDeletePermanently = viewModel::deletePermanently,
                                onSelectDateRange = viewModel::setDateRange,
                                onApplySavedSearch = viewModel::applySavedSearch,
                                onDeleteSavedSearch = viewModel::deleteSavedSearch,
                                onClearFilters = viewModel::clearFilters,
                                suggestSearchName = viewModel::suggestSearchName,
                                onSaveSearch = viewModel::saveCurrentSearch,
                                onOpenSwitcher = { showSwitcher = true },
                                onOpenDailyNote = {
                                    val targetId = appendTargetNote?.note?.id
                                    if (targetId != null) {
                                        scope.launch {
                                            val updatedId = viewModel.appendDailyToExistingNote(targetId)
                                            if (updatedId != null) {
                                                withContext(Dispatchers.Main.immediate) {
                                                    navController.navigate(Routes.noteDetail(updatedId, startInEditMode = false, scrollToBottom = true))
                                                }
                                            }
                                        }
                                    } else {
                                        openDailyNote()
                                    }
                                },
                                aiConfigured = aiKeyState.configured,
                                onRunCommand = { id ->
                                    viewModel.setSearchQuery("")
                                    runCommand(id)
                                },
                                onPullToSync = {
                                    viewModel.triggerDriveSyncNow(onOpenSyncScreen = { navController.navigate(Routes.SYNC) })
                                },
                                onSelectAll = viewModel::selectAllVisible,
                                onBulkReminder = viewModel::bulkSetReminder,
                                onBulkLock = viewModel::bulkLockSelected,
                                recentSearches = insightSettingsState.recentSearches,
                                onRememberSearch = viewModel::rememberSearch,
                                onToggleCustomOrder = { viewModel.setCustomOrder(!homeState.filter.customOrder) },
                                onMoveSelected = { delta -> homeState.selectedNoteIds.singleOrNull()?.let { viewModel.moveNote(it, delta) } },
                            )
                            val clipNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            val clipNote = clipNotes.firstOrNull { it.note.sourceFingerprint == com.example.domain.Insights.CLIPBOARD && !it.note.isTrashed }
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp)) {
                                com.example.ui.components.ClipboardBanner(
                                    clipboardBody = clipNote?.note?.body,
                                    clipUpdatedAt = clipNote?.note?.updatedAt ?: 0L,
                                    lastSeen = insightSettingsState.lastClipSeen,
                                    onSeen = viewModel::markClipSeen,
                                )
                            }
                          }
                        }

                        composable(
                            route = Routes.NOTE_DETAIL,
                            arguments = listOf(
                                navArgument("noteId") { type = NavType.StringType },
                                navArgument("edit") { type = NavType.BoolType; defaultValue = false },
                                navArgument("bottom") { type = NavType.BoolType; defaultValue = false },
                            )
                        ) { backStackEntry ->
                            val noteId = backStackEntry.arguments?.getString("noteId") ?: return@composable
                            val startEdit = backStackEntry.arguments?.getBoolean("edit") ?: false
                            val scrollToBottom = backStackEntry.arguments?.getBoolean("bottom") ?: false
                            NoteDetailScreen(
                                noteId = noteId,
                                startInEditMode = startEdit,
                                scrollToBottom = scrollToBottom,
                                viewModel = viewModel,
                                onNavigateBack = {
                                    scope.launch(Dispatchers.Main.immediate) {
                                        navController.popBackStack()
                                    }
                                },
                                onOpenDrawingCanvas = { id -> navController.navigate(Routes.drawing(id)) },
                                onOpenVoiceRecorder = { id -> navController.navigate(Routes.voice(id)) },
                                onLaunchExternalIntent = safeLaunchIntent,
                                onOpenAiAssistant = { navController.navigate(Routes.AI) },
                                onOpenNote = { id, edit ->
                                    scope.launch(Dispatchers.Main.immediate) {
                                        val target = viewModel.repository.getNoteOnce(id)
                                        if (target != null && !edit) {
                                            openNoteRespectingVault(target)
                                        } else {
                                            navController.navigate(Routes.noteDetail(id, startInEditMode = edit))
                                        }
                                    }
                                },
                            )
                        }

                        composable(Routes.TIMELINE) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            TimelineScreen(
                                notes = allNotes,
                                vaultUnlocked = homeState.vaultSessionUnlocked,
                                onBack = { navController.popBackStack() },
                                onOpenNote = ::openNoteRespectingVault,
                            )
                        }

                        composable(Routes.OPEN_TASKS) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            val allTags by viewModel.repository.allTagsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            com.example.ui.screens.OpenTasksScreen(
                                notes = allNotes,
                                tags = allTags,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                                onTickTask = viewModel::tickOpenTask,
                            )
                        }

                        composable(Routes.ASK) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            AskMyKeepScreen(
                                notes = allNotes,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }
                        composable(Routes.DASHBOARD) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            val insightSettings by viewModel.insightSettings.collectAsStateWithLifecycle()
                            DashboardScreen(
                                notes = allNotes,
                                tags = homeState.allTags,
                                settings = insightSettings,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                                onOpenJournal = { viewModel.openJournal() },
                                onToggleHabit = viewModel::toggleHabit,
                                onSetCards = viewModel::setDashboardCards,
                                onOpenScreen = { navController.navigate(it) },
                            )
                        }
                        composable(Routes.HABITS) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            HabitsScreen(
                                notes = allNotes,
                                onBack = { navController.popBackStack() },
                                onCreate = viewModel::createHabit,
                                onToggle = viewModel::toggleHabit,
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }
                        composable(Routes.GRAPH) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            KnowledgeGraphScreen(
                                notes = allNotes,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }
                        composable(Routes.MAP) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            NotesMapScreen(
                                notes = allNotes,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }
                        composable(Routes.STATS) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            StatsScreen(
                                notes = allNotes,
                                tags = homeState.allTags,
                                onBack = { navController.popBackStack() },
                                onOpenSpending = { navController.navigate(Routes.SPENDING) },
                            )
                        }
                        composable(Routes.SPENDING) {
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            com.example.ui.components.SpendingScreen(
                                notes = allNotes,
                                tags = homeState.allTags,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }

                        composable(Routes.TAGS) {
                            HierarchicalTagsScreen(
                                tagTree = homeState.tagTree,
                                allTags = homeState.allTags,
                                tagBreadcrumbs = homeState.tagBreadcrumbs,
                                onBack = { navController.popBackStack() },
                                onFilterByTag = { tagId ->
                                    viewModel.selectTagFilter(tagId)
                                    navController.popBackStack(Routes.HOME, inclusive = false)
                                },
                                onCreateTag = viewModel::createTag,
                                onUpdateTag = viewModel::updateTag,
                                onDeleteTag = viewModel::deleteTag,
                            )
                        }

                        composable(Routes.TEMPLATES) {
                            val snippets by viewModel.snippetsFlow.collectAsStateWithLifecycle()
                            TemplatesScreen(
                                templates = templates,
                                onBack = { navController.popBackStack() },
                                onUseTemplate = { tpl ->
                                    scope.launch {
                                        val id = viewModel.createNoteFromTemplate(tpl)
                                        withContext(Dispatchers.Main.immediate) {
                                            navController.navigate(Routes.noteDetail(id, startInEditMode = true)) {
                                                popUpTo(Routes.HOME)
                                            }
                                        }
                                    }
                                },
                                onSaveCustomTemplate = viewModel::saveCustomTemplate,
                                onDeleteTemplate = viewModel::deleteTemplate,
                                onOpenMeetingNotes = { navController.navigate(Routes.MEETING_NOTES) },
                                snippets = snippets,
                                onSaveSnippet = viewModel::saveSnippet,
                                onDeleteSnippet = viewModel::deleteSnippet,
                            )
                        }

                        composable(Routes.MEETING_NOTES) {
                            MeetingNotesScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onNoteCreated = { id ->
                                    navController.navigate(Routes.noteDetail(id, startInEditMode = true)) {
                                        popUpTo(Routes.HOME)
                                    }
                                },
                            )
                        }

                        composable(Routes.DUPLICATES) {
                            DuplicateFinderScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }

                        composable(Routes.TAKEOUT) {
                            TakeoutImportScreen(
                                state = takeoutState,
                                onBack = { navController.popBackStack() },
                                onSelectFileUri = viewModel::importTakeoutUri,
                                onListDriveFiles = { token, search -> viewModel.listDriveTakeoutFiles(token, search) },
                                onImportFromDrive = viewModel::importTakeoutFromDrive,
                                onLaunchExternalIntent = safeLaunchIntent,
                                onResetState = viewModel::resetTakeoutState,
                                onViewImportedNotes = {
                                    viewModel.setSection(NavSection.NOTES)
                                    navController.popBackStack(Routes.HOME, inclusive = false)
                                }
                            )
                        }

                        composable(Routes.SYNC) {
                            DriveAndCrossAppSyncScreen(
                                preferences = homeState.preferences,
                                syncStatus = homeState.driveSyncStatus,
                                syncOverview = homeState.syncOverview,
                                dirtyNotesCount = homeState.dirtyNotesCount,
                                syncLogs = syncLogs,
                                onBack = { navController.popBackStack() },
                                onConnectDrive = { activity, launch ->
                                    // Signed in before: reconnect that account. Otherwise let the user pick one.
                                    viewModel.connectGoogleDrive(
                                        activity,
                                        launch,
                                        chooseAccount = homeState.preferences.signedInEmail == null,
                                    )
                                },
                                onHandleDriveAuthResult = viewModel::handleDriveAuthResult,
                                onSyncNow = viewModel::triggerDriveSyncNow,
                                onDisconnectDrive = viewModel::disconnectGoogleDrive,
                                onExportVaultJson = { viewModel.driveSyncManager.exportLocalBundleJson() },
                                onImportVaultJson = { json -> viewModel.driveSyncManager.mergeRemoteBundleJson(json) },
                                onToggleAutoSyncCalendar = viewModel::setAutoSyncCalendar,
                                onToggleAutoSyncTasks = viewModel::setAutoSyncTasks,
                                onRunCalendarBatchSync = viewModel::runAutoCrossAppSyncBatch,
                                onClearSyncLogs = { scope.launch { viewModel.repository.clearSyncLogs() } },
                                privacySettings = {
                                    com.example.ui.components.AppLockSettings(
                                        enabled = insightSettingsState.appLock,
                                        minutes = insightSettingsState.appLockMinutes,
                                        onEnabled = viewModel::setAppLock,
                                        onMinutes = viewModel::setAppLockMinutes,
                                    )
                                    HorizontalDivider()
                                    com.example.ui.components.EncryptedBackupCard(viewModel.insights, onMessage = { viewModel.emitMessage(it) })
                                    HorizontalDivider()
                                    com.example.ui.screens.InsightSettingsCard(
                                        settings = insightSettingsState,
                                        onAutoJournal = viewModel::setAutoJournal,
                                        onClearSearches = viewModel::clearRecentSearches,
                                    )
                                },
                                onSetThemeMode = viewModel::setThemeMode,
                                onSetNoteFontScale = { viewModel.updateEditorPrefs(noteFontScale = it) },
                                onSetNoteFontWeight = { viewModel.updateEditorPrefs(noteFontWeight = it) },
                                onSetClipboardCatcher = viewModel::setClipboardCatcherEnabled,
                                onSetLinkPreviews = viewModel::setLinkPreviewsEnabled,
                                onSetGrabImageText = viewModel::setGrabImageTextOnShare,
                                onShowMessage = { msg -> viewModel.emitMessage(msg) },
                            )
                        }

                        composable(Routes.AI) {
                            val vaultSession by com.example.data.vault.VaultSession.state.collectAsStateWithLifecycle()
                            val allNotes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                            com.example.ai.AiAssistantScreen(
                                keys = viewModel.aiKeys,
                                controller = viewModel.aiAssistant,
                                notes = allNotes,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                                onMessage = { viewModel.emitMessage(it) },
                                onWriteJournal = { q -> viewModel.createJournalNote(q) { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = true)) } },
                                vault = com.example.ai.AiVaultAccess(
                                    hasPin = homeState.preferences.hasVaultPin,
                                    unlocked = vaultSession.unlocked,
                                    unlock = viewModel::verifyAndUnlockVault,
                                ),
                                syncActions = com.example.ai.AiSyncActions(
                                    onPushSyncedKey = viewModel::pushSyncedAiKey,
                                    onDeleteRemoteKey = viewModel::deleteSyncedAiKeyFromDrive,
                                    onApplySerperKey = viewModel::applySyncedSerperKey,
                                ),
                            )
                        }
                        composable(
                            route = Routes.ORGANISE,
                            arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        ) { entry ->
                            com.example.power.OrganiseScreen(
                                viewModel = viewModel,
                                initialTab = entry.arguments?.getString("tab"),
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                                onLaunch = { intent -> runCatching { context.startActivity(intent) } },
                            )
                        }
                        composable(Routes.CAPTURE) {
                            val incoming by com.example.ui.screens.CaptureInbox.chat.collectAsStateWithLifecycle()
                            com.example.ui.screens.CaptureHubScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                                incomingChat = incoming,
                                onIncomingChatHandled = { com.example.ui.screens.CaptureInbox.chat.value = null },
                            )
                        }
                        composable(
                            route = Routes.TOOLS,
                            arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null }),
                        ) { entry ->
                            com.example.ui.screens.ToolsScreen(
                                viewModel = viewModel,
                                initialTab = entry.arguments?.getString("tab"),
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }
                        composable(Routes.SHARED_LISTS) {
                            SharedListsScreen(
                                viewModel = viewModel,
                                onBack = { navController.popBackStack() },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }

                        composable(Routes.CONNECT) {
                            ConnectedAppsScreen(
                                repository = viewModel.repository,
                                onBack = { navController.popBackStack() },
                                onShowMessage = { msg -> viewModel.emitMessage(msg) },
                                onOpenNote = { id -> navController.navigate(Routes.noteDetail(id, startInEditMode = false)) },
                            )
                        }

                        composable(Routes.VAULT) {
                            VaultSecurityScreen(
                                preferences = homeState.preferences,
                                vaultUnlocked = homeState.vaultSessionUnlocked,
                                onBack = { navController.popBackStack() },
                                onSetPin = viewModel::setupVaultPin,
                                onVerifyPin = viewModel::verifyAndUnlockVault,
                                onUnlockBiometric = viewModel::unlockVaultViaBiometric,
                                onLockNow = viewModel::lockVaultSession,
                                onClearPin = viewModel::clearVaultPin,
                                onSetBiometricEnabled = viewModel::setBiometricEnabled,
                                onMakeRecoveryKit = viewModel::createVaultRecoveryKit,
                                onRecoverVault = viewModel::recoverVaultWithCode,
                            )
                        }

                        composable(
                            route = Routes.DRAWING,
                            arguments = listOf(navArgument("noteId") { type = NavType.StringType })
                        ) { entry ->
                            val noteId = entry.arguments?.getString("noteId") ?: return@composable
                            val isThrowaway = noteId == throwawayCaptureNoteId
                            BackHandler { cancelCapture(noteId) }
                            DrawingCanvasScreen(
                                noteId = noteId,
                                viewModel = viewModel,
                                onDone = {
                                    val wasAppend = !isThrowaway && navController.previousBackStackEntry?.destination?.route == Routes.HOME
                                    if (isThrowaway) throwawayCaptureNoteId = null
                                    scope.launch(Dispatchers.Main.immediate) {
                                        val popped = navController.popBackStack()
                                        if (!popped || navController.currentDestination?.route == Routes.HOME) {
                                            navController.navigate(Routes.noteDetail(noteId, startInEditMode = false, scrollToBottom = wasAppend))
                                        }
                                    }
                                },
                                onCancel = { cancelCapture(noteId) },
                                onSaveToExisting = if (isThrowaway) ({ pendingMoveFromNoteId = noteId }) else null,
                            )
                        }

                        composable(
                            route = Routes.VOICE,
                            arguments = listOf(navArgument("noteId") { type = NavType.StringType })
                        ) { entry ->
                            val noteId = entry.arguments?.getString("noteId") ?: return@composable
                            val isThrowaway = noteId == throwawayCaptureNoteId
                            BackHandler { cancelCapture(noteId) }
                            VoiceNoteScreen(
                                noteId = noteId,
                                viewModel = viewModel,
                                onDone = {
                                    val wasAppend = !isThrowaway && navController.previousBackStackEntry?.destination?.route == Routes.HOME
                                    if (isThrowaway) throwawayCaptureNoteId = null
                                    scope.launch(Dispatchers.Main.immediate) {
                                        val popped = navController.popBackStack()
                                        if (!popped || navController.currentDestination?.route == Routes.HOME) {
                                            navController.navigate(Routes.noteDetail(noteId, startInEditMode = false, scrollToBottom = wasAppend))
                                        }
                                    }
                                },
                                onCancel = { cancelCapture(noteId) },
                                onSaveToExisting = if (isThrowaway) ({ pendingMoveFromNoteId = noteId }) else null,
                            )
                        }
                    }

                    if (showPickAppendTarget) {
                        com.example.ui.components.ExistingNotePickerDialog(
                            notes = allNotesForSwitcher,
                            tags = allTagsForAppend,
                            title = "Append captures to an existing note",
                            subtitle = "Stays selected on the capture bar until you tap × to switch back to New note.",
                            onPick = { picked ->
                                appendTargetId = picked.note.id
                                showPickAppendTarget = false
                            },
                            onDismiss = { showPickAppendTarget = false },
                        )
                    }
                    if (quickAppendMode == "text" && appendTargetNote != null) {
                        com.example.ui.components.QuickAppendTextDialog(
                            target = appendTargetNote,
                            onDismiss = { quickAppendMode = null },
                            onAppend = { text ->
                                val id = appendTargetNote.note.id
                                quickAppendMode = null
                                scope.launch {
                                    val updatedId = viewModel.appendTextToExistingNote(id, text)
                                    if (updatedId != null) {
                                        withContext(Dispatchers.Main.immediate) {
                                            navController.navigate(Routes.noteDetail(updatedId, startInEditMode = false, scrollToBottom = true))
                                        }
                                    }
                                }
                            },
                        )
                    }
                    if (quickAppendMode == "checklist" && appendTargetNote != null) {
                        com.example.ui.components.QuickAppendChecklistDialog(
                            target = appendTargetNote,
                            onDismiss = { quickAppendMode = null },
                            onAppend = { items ->
                                val id = appendTargetNote.note.id
                                quickAppendMode = null
                                scope.launch {
                                    val updatedId = viewModel.appendChecklistItemsToExistingNote(id, items)
                                    if (updatedId != null) {
                                        withContext(Dispatchers.Main.immediate) {
                                            navController.navigate(Routes.noteDetail(updatedId, startInEditMode = false, scrollToBottom = true))
                                        }
                                    }
                                }
                            },
                        )
                    }
                    if (showHomeWebImages) {
                        val target = appendTargetNote
                        com.example.ui.components.WebImageSearchDialog(
                            keyStore = viewModel.webImageKeys,
                            destDir = viewModel.attachmentsDir(),
                            targetLabel = target?.let { com.example.domain.CaptureAppend.targetLabel(it) },
                            onDismiss = { showHomeWebImages = false },
                            onAdd = { downloaded ->
                                val savedId = viewModel.saveWebImages(downloaded, targetNoteId = target?.note?.id)
                                showHomeWebImages = false
                                if (savedId != null) {
                                    withContext(Dispatchers.Main.immediate) {
                                        // Images render in AttachmentsSection at the top of NoteDetailScreen.
                                        navController.navigate(Routes.noteDetail(savedId, startInEditMode = false, scrollToBottom = false))
                                    }
                                } else {
                                    viewModel.emitMessage("Couldn't add image to that note")
                                }
                            },
                            onAddToExisting = if (target == null) ({ downloaded ->
                                showHomeWebImages = false
                                pendingWebImagesForExisting = downloaded
                            }) else null,
                        )
                    }
                    pendingWebImagesForExisting?.let { pendingImgs ->
                        com.example.ui.components.ExistingNotePickerDialog(
                            notes = allNotesForSwitcher,
                            tags = allTagsForAppend,
                            title = "Add to existing note",
                            subtitle = "Pick the note to append ${if (pendingImgs.size == 1) "this web image" else "these ${pendingImgs.size} web images"} to.",
                            onDismiss = { pendingWebImagesForExisting = null },
                            onPick = { picked ->
                                pendingWebImagesForExisting = null
                                scope.launch {
                                    val savedId = viewModel.saveWebImages(pendingImgs, targetNoteId = picked.note.id)
                                    if (savedId != null) {
                                        withContext(Dispatchers.Main.immediate) {
                                            navController.navigate(Routes.noteDetail(savedId, startInEditMode = false, scrollToBottom = false))
                                        }
                                    } else {
                                        viewModel.emitMessage("Couldn't add image to that note")
                                    }
                                }
                            },
                        )
                    }
                    pendingMoveFromNoteId?.let { srcId ->
                        com.example.ui.components.ExistingNotePickerDialog(
                            notes = allNotesForSwitcher.filter { it.note.id != srcId },
                            tags = allTagsForAppend,
                            title = "Add to existing note",
                            subtitle = "Pick the note to append this capture to.",
                            onDismiss = { pendingMoveFromNoteId = null },
                            onPick = { picked ->
                                pendingMoveFromNoteId = null
                                throwawayCaptureNoteId = null
                                scope.launch {
                                    val dstId = viewModel.moveCapturedToExistingNote(srcId, picked.note.id)
                                    if (dstId != null) {
                                        withContext(Dispatchers.Main.immediate) {
                                            navController.popBackStack()
                                            navController.navigate(Routes.noteDetail(dstId, startInEditMode = false, scrollToBottom = true))
                                        }
                                    }
                                }
                            },
                        )
                    }

                    briefingText?.let { text ->
                        com.example.ui.screens.MorningBriefingDialog(text, onDismiss = { briefingText = null })
                    }
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 72.dp),
                    )
                }
            }

            if (isExpandedScreen) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .statusBarsPadding(),
                    ) {
                        // Scrolls when the rail has more items than fit (e.g. phones in landscape).
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()).testTag("navigation_rail_items"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            NavigationRailItem(
                                selected = homeState.filter.section == NavSection.NOTES,
                                onClick = {
                                    viewModel.setSection(NavSection.NOTES)
                                    navController.popBackStack(Routes.HOME, inclusive = false)
                                },
                                icon = { Icon(Icons.Default.Lightbulb, contentDescription = "Notes") },
                                label = { Text("Notes") },
                            )
                            NavigationRailItem(
                                selected = homeState.filter.section == NavSection.REMINDERS,
                                onClick = {
                                    viewModel.setSection(NavSection.REMINDERS)
                                    navController.popBackStack(Routes.HOME, inclusive = false)
                                },
                                icon = { Icon(Icons.Default.Alarm, contentDescription = "Reminders") },
                                label = { Text("Alerts") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.TIMELINE) },
                                icon = { Icon(Icons.Default.ViewTimeline, contentDescription = "Timeline") },
                                label = { Text("Timeline") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.OPEN_TASKS) },
                                icon = { Icon(Icons.Default.CheckBox, contentDescription = "Open tasks") },
                                label = { Text("Tasks") },
                                modifier = Modifier.testTag("rail_tasks"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.ASK) },
                                icon = { Icon(Icons.Default.QuestionAnswer, contentDescription = "Ask MyKeep") },
                                label = { Text("Ask") },
                                modifier = Modifier.testTag("rail_ask"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.DASHBOARD) },
                                icon = { Icon(Icons.Default.Dashboard, contentDescription = "Dashboard") },
                                label = { Text("Dashboard") },
                                modifier = Modifier.testTag("rail_dashboard"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.GRAPH) },
                                icon = { Icon(Icons.Default.Hub, contentDescription = "Knowledge graph") },
                                label = { Text("Graph") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.TAGS) },
                                icon = { Icon(Icons.Default.AccountTree, contentDescription = "Tags") },
                                label = { Text("Tags") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.TAKEOUT) },
                                icon = { Icon(Icons.Default.FolderZip, contentDescription = "Takeout") },
                                label = { Text("Import Keep") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.SYNC) },
                                icon = { Icon(Icons.Default.CloudSync, contentDescription = "Sync") },
                                label = { Text("Sync") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.organise()) },
                                icon = { Icon(Icons.Default.ViewKanban, contentDescription = "Organise and lists") },
                                label = { Text("Organise") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.SHARED_LISTS) },
                                icon = { Icon(Icons.Default.Groups, contentDescription = "Shared lists") },
                                label = { Text("Shared") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.TEMPLATES) },
                                icon = { Icon(Icons.Default.AutoAwesome, contentDescription = "Templates") },
                                label = { Text("Templates") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.DUPLICATES) },
                                icon = { Icon(Icons.Default.ContentCopy, contentDescription = "Duplicates") },
                                label = { Text("Duplicates") },
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.AI) },
                                icon = { Icon(if (aiKeyState.configured) Icons.Default.AutoAwesome else Icons.Default.Key, contentDescription = if (aiKeyState.configured) "AI assistant" else "Add an AI key") },
                                label = { Text(if (aiKeyState.configured) "AI" else "AI key") },
                                modifier = Modifier.testTag("rail_ai"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { openDailyNote() },
                                icon = { Icon(Icons.Default.Today, contentDescription = "Today's daily note") },
                                label = { Text("Today") },
                                modifier = Modifier.testTag("rail_daily_note"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { showSwitcher = true },
                                icon = { Icon(Icons.Default.ManageSearch, contentDescription = "Jump to a note") },
                                label = { Text("Jump") },
                                modifier = Modifier.testTag("rail_jump_to_note"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.tools("recent")) },
                                icon = { Icon(Icons.Default.FindReplace, contentDescription = "Recent notes, find & replace, activity and privacy") },
                                label = { Text("Tools") },
                                modifier = Modifier.testTag("rail_tools"),
                            )
                            NavigationRailItem(
                                selected = false,
                                onClick = { navController.navigate(Routes.VAULT) },
                                icon = { Icon(Icons.Default.Lock, contentDescription = "Vault") },
                                label = { Text("Vault") },
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        appNavContent()
                    }
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        MyKeepDrawerSheet(
                            homeState = homeState,
                            aiConfigured = aiKeyState.configured,
                            onSelectSection = { section ->
                                viewModel.setSection(section)
                                scope.launch { drawerState.close() }
                                navController.popBackStack(Routes.HOME, inclusive = false)
                            },
                            onSelectTag = { tagId ->
                                viewModel.selectTagFilter(tagId)
                                scope.launch { drawerState.close() }
                                navController.popBackStack(Routes.HOME, inclusive = false)
                            },
                            onNavigate = { route ->
                                scope.launch { drawerState.close() }
                                goTo(route)
                            },
                            onOpenAutoArchive = {
                                scope.launch { drawerState.close() }
                                showAutoArchiveDialog = true
                            },
                            onOpenDailyNote = {
                                scope.launch { drawerState.close() }
                                openDailyNote()
                            },
                            onOpenSwitcher = {
                                scope.launch { drawerState.close() }
                                showSwitcher = true
                            },
                            onOpenWebApp = { safeLaunchIntent(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(WEB_APP_URL))) },
                        )
                    }
                ) {
                    appNavContent()
                }
            }
        }

        if (showSwitcher) {
            QuickSwitcherDialog(
                initialQuery = if (switcherCommandsOnly) ">" else "",
                aiConfigured = aiKeyState.configured,
                onRunCommand = { id ->
                    showSwitcher = false
                    runCommand(id)
                },
                notes = allNotesForSwitcher,
                vaultUnlocked = homeState.vaultSessionUnlocked,
                onOpen = { details ->
                    showSwitcher = false
                    if (details.note.isTrashed) return@QuickSwitcherDialog
                    navigateMain(Routes.noteDetail(details.note.id, startInEditMode = false))
                },
                onCreate = { title ->
                    showSwitcher = false
                    createAndOpen(NoteType.TEXT, title)
                },
                onDismiss = { showSwitcher = false },
            )
        }

        if (showShortcuts) {
            com.example.ui.components.KeyboardShortcutsDialog(onDismiss = { showShortcuts = false })
        }

        if (showAutoArchiveDialog) {
            AutoArchiveDialog(
                currentMonths = homeState.preferences.autoArchiveMonths,
                onSelect = { months ->
                    viewModel.setAutoArchiveMonths(months)
                    showAutoArchiveDialog = false
                },
                onDismiss = { showAutoArchiveDialog = false },
            )
        }

        // Vault Unlock Gate when user clicks a locked note
        pendingLockedNote?.let { locked ->
            VaultUnlockGateDialog(
                hasPin = homeState.preferences.hasVaultPin,
                onSetPinAndUnlock = viewModel::setupVaultPin,
                onVerifyPin = viewModel::verifyAndUnlockVault,
                onUnlocked = {
                    val targetId = locked.note.id
                    pendingLockedNote = null
                    navigateMain(Routes.noteDetail(targetId, startInEditMode = false))
                },
                onDismiss = { pendingLockedNote = null },
            )
        }
        }
        }
    }
}

@Composable
private fun MyKeepDrawerSheet(
    homeState: HomeUiState,
    onSelectSection: (NavSection) -> Unit,
    onSelectTag: (String) -> Unit,
    onNavigate: (String) -> Unit,
    onOpenAutoArchive: () -> Unit,
    onOpenDailyNote: () -> Unit = {},
    onOpenSwitcher: () -> Unit = {},
    onOpenWebApp: () -> Unit = {},
    aiConfigured: Boolean = false,
) {
    val flatTagTree = remember(homeState.tagTree) { NotesRepository.flattenTagTree(homeState.tagTree) }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("navigation_drawer_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("M", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("MyKeep", style = MaterialTheme.typography.headlineSmall)
                        AppVersionLink()
                    }
                    Text(
                        "${homeState.totalActiveNotes} active note(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            NavigationDrawerItem(
                label = { Text("Notes") },
                icon = { Icon(Icons.Default.Lightbulb, contentDescription = null) },
                selected = homeState.filter.section == NavSection.NOTES && homeState.filter.selectedTagId == null,
                onClick = { onSelectSection(NavSection.NOTES) },
                modifier = Modifier.testTag("drawer_notes"),
            )
            NavigationDrawerItem(
                label = { Text("Reminders & Locations") },
                icon = { Icon(Icons.Default.Alarm, contentDescription = null) },
                selected = homeState.filter.section == NavSection.REMINDERS,
                onClick = { onSelectSection(NavSection.REMINDERS) },
                modifier = Modifier.testTag("drawer_reminders"),
            )
            NavigationDrawerItem(
                label = { Text("Timeline") },
                icon = { Icon(Icons.Default.ViewTimeline, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.TIMELINE) },
                modifier = Modifier.testTag("drawer_timeline"),
            )
            NavigationDrawerItem(
                label = { Text("Open tasks") },
                icon = { Icon(Icons.Default.CheckBox, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.OPEN_TASKS) },
                modifier = Modifier.testTag("drawer_tasks"),
            )
            NavigationDrawerItem(
                label = { Text("Archive") },
                icon = { Icon(Icons.Default.Archive, contentDescription = null) },
                selected = homeState.filter.section == NavSection.ARCHIVE,
                onClick = { onSelectSection(NavSection.ARCHIVE) },
                badge = {
                    Text(
                        text = homeState.preferences.autoArchiveMonths.let { if (it > 0) "Auto ${it}mo" else "Auto off" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenAutoArchive)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("drawer_auto_archive"),
                    )
                },
                modifier = Modifier.testTag("drawer_archive"),
            )
            NavigationDrawerItem(
                label = { Text("Trash") },
                icon = { Icon(Icons.Default.Delete, contentDescription = null) },
                selected = homeState.filter.section == NavSection.TRASH,
                onClick = { onSelectSection(NavSection.TRASH) },
                modifier = Modifier.testTag("drawer_trash"),
            )
            NavigationDrawerItem(
                label = { Text("Today's daily note") },
                icon = { Icon(Icons.Default.Today, contentDescription = null) },
                selected = false,
                onClick = onOpenDailyNote,
                modifier = Modifier.testTag("drawer_daily_note"),
            )
            NavigationDrawerItem(
                label = { Text("Jump to a note") },
                icon = { Icon(Icons.Default.ManageSearch, contentDescription = null) },
                badge = { Text("swipe ↓", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                selected = false,
                onClick = onOpenSwitcher,
                modifier = Modifier.testTag("drawer_jump_to_note"),
            )

            NavigationDrawerItem(
                label = { Text("Recent notes") },
                icon = { Icon(Icons.Default.History, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.tools("recent")) },
                modifier = Modifier.testTag("drawer_recent"),
            )
            NavigationDrawerItem(
                label = { Text("Find & replace, activity, privacy") },
                icon = { Icon(Icons.Default.FindReplace, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.tools("replace")) },
                modifier = Modifier.testTag("drawer_tools"),
            )
            NavigationDrawerItem(
                label = { Text("Good morning & today's agenda") },
                icon = { Icon(Icons.Default.WbSunny, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.tools("today")) },
                modifier = Modifier.testTag("drawer_today"),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "TAGS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Manage",
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { onNavigate(Routes.TAGS) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("drawer_manage_tags"),
                )
            }

            if (flatTagTree.isEmpty()) {
                NavigationDrawerItem(
                    label = { Text("Create tags") },
                    icon = { Icon(Icons.Default.AccountTree, contentDescription = null) },
                    selected = false,
                    onClick = { onNavigate(Routes.TAGS) },
                    modifier = Modifier.testTag("drawer_tags_empty_action"),
                )
            } else {
                flatTagTree.forEach { node ->
                    NavigationDrawerItem(
                        label = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (node.depth * 14).dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(node.tag.colorHex))
                                    )
                                    Text(node.tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    text = "${node.totalNoteCount}",
                                    modifier = Modifier.padding(start = 8.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        selected = homeState.filter.selectedTagId == node.tag.id,
                        onClick = { onSelectTag(node.tag.id) },
                        modifier = Modifier.testTag("drawer_tag_${node.tag.name}"),
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            NavigationDrawerItem(
                label = { Text("Templates") },
                icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.TEMPLATES) },
                modifier = Modifier.testTag("drawer_templates"),
            )
            NavigationDrawerItem(
                label = { Text("Meeting Notes from Calendar") },
                icon = { Icon(Icons.Default.Event, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.MEETING_NOTES) },
                modifier = Modifier.testTag("drawer_meeting_notes"),
            )
            // AI is optional: without a key the only trace of it is this "Add an AI key" entry.
            NavigationDrawerItem(
                label = { Text(if (aiConfigured) "AI assistant" else "Add an AI key") },
                icon = { Icon(if (aiConfigured) Icons.Default.AutoAwesome else Icons.Default.Key, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.AI) },
                modifier = Modifier.testTag("drawer_ai"),
            )
            NavigationDrawerItem(
                label = { Text("Duplicates & merges") },
                icon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.DUPLICATES) },
                modifier = Modifier.testTag("drawer_duplicates"),
            )
            NavigationDrawerItem(
                label = { Text("Import from Google Keep") },
                icon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.TAKEOUT) },
                modifier = Modifier.testTag("drawer_takeout"),
            )
            NavigationDrawerItem(
                label = { Text("Organise & lists") },
                icon = { Icon(Icons.Default.ViewKanban, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.organise()) },
                modifier = Modifier.testTag("drawer_organise"),
            )
            NavigationDrawerItem(
                label = { Text("Capture & expiry") },
                icon = { Icon(Icons.Default.Event, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.CAPTURE) },
                modifier = Modifier.testTag("drawer_capture"),
            )
            NavigationDrawerItem(
                label = { Text("Shared lists") },
                icon = { Icon(Icons.Default.Groups, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.SHARED_LISTS) },
                modifier = Modifier.testTag("drawer_shared_lists"),
            )
            NavigationDrawerItem(
                label = { Text("Google Drive sync") },
                icon = { Icon(Icons.Default.CloudSync, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.SYNC) },
                modifier = Modifier.testTag("drawer_sync"),
            )
            NavigationDrawerItem(
                label = { Text("Connected apps") },
                icon = { Icon(Icons.Default.Hub, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.CONNECT) },
                modifier = Modifier.testTag("drawer_connect"),
            )
            NavigationDrawerItem(
                label = { Text("Private vault") },
                icon = { Icon(Icons.Default.Lock, contentDescription = null) },
                selected = false,
                onClick = { onNavigate(Routes.VAULT) },
                modifier = Modifier.testTag("drawer_vault"),
            )
            NavigationDrawerItem(
                label = { Text("MyKeep on your computer") },
                icon = { Icon(Icons.Default.Computer, contentDescription = null) },
                selected = false,
                onClick = onOpenWebApp,
                modifier = Modifier.testTag("drawer_web_app"),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            InsightDrawerItems(onNavigate)

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            val uriHandler = LocalUriHandler.current
            NavigationDrawerItem(
                label = { Text("Privacy policy & terms") },
                icon = { Icon(Icons.Default.Policy, contentDescription = null) },
                selected = false,
                onClick = { runCatching { uriHandler.openUri(PRIVACY_POLICY_URL) } },
                modifier = Modifier.testTag("drawer_privacy"),
            )
        }
    }
}

@Composable
private fun AutoArchiveDialog(
    currentMonths: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Auto-archive") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Quietly move notes you haven't opened in a while to the Archive. Pinned, locked and " +
                        "reminder notes are never archived, and you can undo each run.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AutoArchive.MONTH_OPTIONS.forEach { months ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(months) }
                            .padding(vertical = 4.dp)
                            .testTag("auto_archive_option_$months"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = months == currentMonths, onClick = { onSelect(months) })
                        Text(if (months == 0) "Off" else "After $months months unopened")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** The web version of MyKeep, for computers (same notes through Google Drive). */
const val WEB_APP_URL = "https://ddastoor.github.io/MyKeep/"

/** Privacy policy (and a link to the terms), served with the web app on GitHub Pages. */
internal const val PRIVACY_POLICY_URL = "https://ddastoor.github.io/MyKeep/privacy.html"
