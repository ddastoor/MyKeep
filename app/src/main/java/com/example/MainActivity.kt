package com.example

import android.content.Intent
import com.example.domain.CaptureTools
import com.example.ui.capturePlace
import com.example.ui.looksLikeWhatsAppExport
import com.example.ui.readWhatsAppExport
import com.example.ui.startExpiryWatcher
import com.example.ui.screens.CaptureInbox
import com.example.ui.screens.PendingChat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.example.connect.ConnectGraph
import com.example.connect.ConnectSettings
import com.example.connect.export.MarkdownFolderSync
import com.example.connect.wear.WearBridge
import com.example.data.local.MyKeepDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.NotesRepository
import com.example.domain.TakeoutImportEngine
import com.example.integrations.LocationReminderManager
import com.example.capture.ClipboardCatcher
import com.example.capture.QuickCapture
import com.example.gemini.GeminiReplyParser
import com.example.data.local.NoteType
import com.example.ui.OpenNoteRequest
import com.example.integrations.NotificationChannels
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import com.example.ui.openOrCreateAgendaNote
import com.example.google.GoogleAppsHooks
import com.example.google.gmail.GmailCapture
import com.example.ui.screens.SignInScreen
import com.example.ui.theme.MyKeepTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : FragmentActivity() {

    private lateinit var viewModel: MyKeepViewModel
    private var deepLinkNoteId by mutableStateOf<String?>(null)
    private var openRequest by mutableStateOf<OpenNoteRequest?>(null)
    private var photoTextRequests by mutableIntStateOf(0)
    private var briefingRequests by mutableIntStateOf(0)
    private val autoLock = com.example.integrations.AutoLock()
    private val clipboardCatcher by lazy { ClipboardCatcher(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        NotificationChannels.ensureCreated(this)
        com.example.domain.DeviceName.init(applicationContext)
        com.example.ai.AiUsage.attach(applicationContext)

        val db = MyKeepDatabase.getInstance(applicationContext)
        val repository = NotesRepository(db.dao())
        val prefs = UserPreferencesRepository(applicationContext)
        val driveSyncManager = GoogleDriveSyncManager(
            repository = repository,
            preferencesRepository = prefs,
            attachmentsDir = File(applicationContext.filesDir, "attachments"),
            promptLibrary = com.example.ai.PromptLibraryStore.get(applicationContext),
        )
        val takeoutEngine = TakeoutImportEngine(
            repository = repository,
            attachmentsDir = File(applicationContext.filesDir, "attachments"),
        )
        val locationManager = LocationReminderManager(applicationContext)

        viewModel = ViewModelProvider(
            this,
            MyKeepViewModel.Factory(
                repository = repository,
                preferencesRepository = prefs,
                driveSyncManager = driveSyncManager,
                takeoutEngine = takeoutEngine,
                locationManager = locationManager,
                appContext = applicationContext,
            )
        )[MyKeepViewModel::class.java]

        // On recreation (rotation, process restore) the launch intent was already handled.
        if (savedInstanceState == null) handleIncomingIntent(intent)
        startConnectedApps(repository)
        // Notes with an "Expires:" date get a reminder 30 days before.
        viewModel.startExpiryWatcher(applicationContext)
        startAutoLock(prefs)

        // Signed in before: quietly refresh the Google session and sync.
        if (savedInstanceState == null) viewModel.restoreGoogleSession()

        setContent {
            val showSignIn by viewModel.showSignInScreen.collectAsStateWithLifecycle()
            when (showSignIn) {
                // Settings are still loading; this takes a moment at most.
                null -> Unit
                true -> {
                    val syncStatus by viewModel.driveSyncManager.syncStatus.collectAsStateWithLifecycle()
                    MyKeepTheme {
                        SignInScreen(
                            syncStatus = syncStatus,
                            onSignIn = { activity, launch -> viewModel.connectGoogleDrive(activity, launch) },
                            onSignInResult = viewModel::handleDriveAuthResult,
                            onSkip = viewModel::skipGoogleSignIn,
                        )
                    }
                }
                false -> {
                    // Wait for the lock setting before showing any note.
                    val insightSettings by viewModel.insights.prefs.settings.collectAsStateWithLifecycle(initialValue = null)
                    val lock = insightSettings
                    if (lock != null) {
                        MyKeepTheme {
                            com.example.ui.components.AppLockGate(enabled = lock.appLock, relockMinutes = lock.appLockMinutes) {
                                MyKeepApp(
                                    viewModel = viewModel,
                                    initialOpenNoteId = deepLinkNoteId,
                                    openRequest = openRequest,
                                    photoTextRequests = photoTextRequests,
                                    briefingRequests = briefingRequests,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android only lets the focused app read the clipboard, so check for a new copy here.
        if (hasFocus && ::viewModel.isInitialized) {
            viewModel.checkClipboard(
                readClip = clipboardCatcher::readNewClip,
                onSaved = { id -> openRequest = OpenNoteRequest(id, startInEditMode = false) },
            )
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        autoLock.touch()
    }

    /** Locks the vault and open password notes after the chosen idle time; also schedules weekly backups. */
    private fun startAutoLock(prefs: UserPreferencesRepository) {
        lifecycleScope.launch {
            prefs.preferencesFlow.collect { p ->
                autoLock.minutes = p.autoLockMinutes
                com.example.google.drive.DriveExtras.scheduleWeeklyBackup(applicationContext, p.backupWeekly)
            }
        }
        lifecycleScope.launch {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                checkAutoLock()
            }
        }
    }

    private fun checkAutoLock() {
        if (autoLock.check()) viewModel.emitMessage("Locked after ${autoLock.minutes} min idle")
    }

    override fun onResume() {
        super.onResume()
        checkAutoLock()
        autoLock.touch()
        viewModel.runDueRecurringResets()
        GoogleAppsHooks.onAppResumed(this)
    }

    /** Keeps a paired Wear OS watch up to date while the app is open. */
    @OptIn(FlowPreview::class)
    private fun startConnectedApps(repository: NotesRepository) {
        lifecycleScope.launch {
            repository.allNotesFlow
                .debounce(1_500)
                .collect { notes -> WearBridge.publish(applicationContext, notes) }
        }
    }

    override fun onStart() {
        super.onStart()
        // Pull other devices' changes whenever MyKeep comes to the front.
        viewModel.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackground()
        GoogleAppsHooks.onAppStopped(this)
        // Update the Markdown (Obsidian) folder when the user leaves the app, if they turned that on.
        val appContext = applicationContext
        ConnectGraph.appScope.launch {
            val settings = ConnectSettings(appContext)
            val state = settings.current()
            if (state.exportFolderUri != null && state.exportAutomatically) {
                MarkdownFolderSync(appContext, ConnectGraph.repository(appContext), settings).exportNow()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        // Deep-link from GPS Arrival or Time Reminder Notification
        val notifNoteId = intent.getStringExtra(NotificationChannels.EXTRA_NOTE_ID)
        if (!notifNoteId.isNullOrBlank()) {
            deepLinkNoteId = notifNoteId
            return
        }

        // mykeep://note/<id> links, e.g. "Open this note in MyKeep" in a Google Doc
        GoogleAppsHooks.noteIdFromDeepLink(intent)?.let {
            deepLinkNoteId = it
            return
        }

        // Quick Settings tile, home-screen widget and launcher shortcuts
        when (intent.action) {
            QuickCapture.ACTION_NEW_NOTE, QuickCapture.ACTION_NEW_CHECKLIST -> {
                val type = if (intent.action == QuickCapture.ACTION_NEW_CHECKLIST) NoteType.CHECKLIST else NoteType.TEXT
                // Consume the action so a configuration change or relaunch doesn't create another note.
                intent.action = Intent.ACTION_MAIN
                lifecycleScope.launch {
                    val id = viewModel.createNewNote(noteType = type)
                    openRequest = OpenNoteRequest(id, startInEditMode = true)
                }
                return
            }
            QuickCapture.ACTION_DAILY_NOTE -> {
                intent.action = Intent.ACTION_MAIN
                lifecycleScope.launch {
                    val id = viewModel.openOrCreateDailyNote()
                    openRequest = OpenNoteRequest(id, startInEditMode = false)
                }
                return
            }
            // "Save to MyKeep" in another app's text-selection menu.
            Intent.ACTION_PROCESS_TEXT -> {
                intent.action = Intent.ACTION_MAIN
                val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!text.isNullOrBlank()) {
                    lifecycleScope.launch {
                        val id = viewModel.captureSharedContent(sharedTitle = null, sharedText = text, sharedImageUris = emptyList())
                        deepLinkNoteId = id
                        viewModel.emitMessage("Saved the selected text to MyKeep")
                    }
                }
                return
            }
            com.example.ui.TodayActions.ACTION_OPEN_FEATURE -> {
                // Google Assistant passes the feature that was asked for (a shortcut id or its words).
                intent.action = com.example.ui.TodayActions.actionForFeature(intent.getStringExtra("feature"))
                if (intent.action != Intent.ACTION_MAIN) handleIncomingIntent(intent)
                return
            }
            com.example.ui.TodayActions.ACTION_MORNING_BRIEFING -> {
                intent.action = Intent.ACTION_MAIN
                briefingRequests += 1
                return
            }
            com.example.ui.TodayActions.ACTION_TODAYS_AGENDA -> {
                intent.action = Intent.ACTION_MAIN
                lifecycleScope.launch {
                    val id = viewModel.openOrCreateAgendaNote(this@MainActivity)
                    if (id != null) openRequest = OpenNoteRequest(id, startInEditMode = false)
                    else viewModel.emitMessage("Allow calendar access in Notes tools › Today to make the agenda")
                }
                return
            }
            QuickCapture.ACTION_TEXT_FROM_PHOTO -> {
                intent.action = Intent.ACTION_MAIN
                photoTextRequests += 1
                return
            }
        }

        // Incoming Share from Chrome, Gmail, YouTube, Photos, etc.
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val imageUri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                // A WhatsApp "Export chat" file: offer to import it as a list or a note.
                if (looksLikeWhatsAppExport(this, imageUri, intent.type)) {
                    intent.action = Intent.ACTION_MAIN
                    lifecycleScope.launch {
                        val read = readWhatsAppExport(this@MainActivity, imageUri!!)
                        val messages = read?.second?.let(CaptureTools::parseWhatsAppChat).orEmpty()
                        if (read == null || messages.isEmpty()) viewModel.emitMessage("That file doesn't look like a WhatsApp chat export")
                        else CaptureInbox.chat.value = PendingChat(read.first, messages)
                    }
                    return
                }
                // A place shared from Google Maps: name, address and a Directions button.
                val place = if (imageUri == null) CaptureTools.parseMapsShare(text, subject) else null
                if (place != null) {
                    intent.action = Intent.ACTION_MAIN
                    lifecycleScope.launch { deepLinkNoteId = viewModel.capturePlace(place) }
                    return
                }
                if (imageUri == null && GeminiReplyParser.looksLikeReply(text)) {
                    // A reply from the Gemini bridge: review its changes instead of saving it as a note.
                    intent.action = Intent.ACTION_MAIN
                    viewModel.receiveGeminiReply(text.orEmpty())
                    return
                }
                if (!text.isNullOrBlank() || imageUri != null) {
                    lifecycleScope.launch {
                        val id = viewModel.captureSharedContent(
                            sharedTitle = subject,
                            sharedText = text,
                            sharedImageUris = listOfNotNull(imageUri),
                        )
                        deepLinkNoteId = id
                        if (GmailCapture.isFromGmail(referrer?.host, callingPackage)) {
                            GoogleAppsHooks.captureEmailSource(this@MainActivity, id, subject, text)
                        }
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val uris = getParcelableUriList(intent, Intent.EXTRA_STREAM)
                if (!text.isNullOrBlank() || uris.isNotEmpty()) {
                    lifecycleScope.launch {
                        val id = viewModel.captureSharedContent(
                            sharedTitle = subject,
                            sharedText = text,
                            sharedImageUris = uris,
                        )
                        deepLinkNoteId = id
                    }
                }
            }
        }
    }

    /** Ctrl+K, Ctrl+J, Ctrl+N, Ctrl+L, Ctrl+T and Ctrl+Shift+A work everywhere in the app (also while typing in a note). */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.isCtrlPressed && event.isShiftPressed && !event.isAltPressed &&
            event.keyCode == android.view.KeyEvent.KEYCODE_A && ::viewModel.isInitialized
        ) {
            viewModel.keyboardCommand('a') // find a command (search everywhere)
            return true
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed) {
            val key = when (event.keyCode) {
                android.view.KeyEvent.KEYCODE_K -> 'k'
                android.view.KeyEvent.KEYCODE_J -> 'j'
                android.view.KeyEvent.KEYCODE_N -> 'n'
                android.view.KeyEvent.KEYCODE_L -> 'l'
                android.view.KeyEvent.KEYCODE_T -> 't'
                else -> null
            }
            if (key != null && ::viewModel.isInitialized) {
                viewModel.keyboardCommand(key)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** The list shown by Meta + / (or Search + /) on a hardware keyboard. */
    override fun onProvideKeyboardShortcuts(
        data: MutableList<android.view.KeyboardShortcutGroup>?,
        menu: android.view.Menu?,
        deviceId: Int,
    ) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        val ctrl = android.view.KeyEvent.META_CTRL_ON
        fun item(label: String, key: Int, mods: Int = ctrl) = android.view.KeyboardShortcutInfo(label, key, mods)
        data?.add(
            android.view.KeyboardShortcutGroup(
                "MyKeep",
                listOf(
                    item("Jump to a note", android.view.KeyEvent.KEYCODE_K),
                    item("Find a command (screens, actions, settings)", android.view.KeyEvent.KEYCODE_A, ctrl or android.view.KeyEvent.META_SHIFT_ON),
                    item("AI assistant (or add an AI key)", android.view.KeyEvent.KEYCODE_J),
                    item("New note", android.view.KeyEvent.KEYCODE_N),
                    item("New checklist", android.view.KeyEvent.KEYCODE_L),
                    item("Today's daily note", android.view.KeyEvent.KEYCODE_T),
                ),
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }
    }
}
