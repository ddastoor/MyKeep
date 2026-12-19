package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.example.data.local.MyKeepDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.remote.GoogleDriveSyncManager
import com.example.data.repository.NotesRepository
import com.example.domain.TakeoutImportEngine
import com.example.integrations.LocationReminderManager
import com.example.integrations.NotificationChannels
import com.example.ui.MyKeepApp
import com.example.ui.MyKeepViewModel
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : FragmentActivity() {

    private lateinit var viewModel: MyKeepViewModel
    private var deepLinkNoteId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        NotificationChannels.ensureCreated(this)

        val db = MyKeepDatabase.getInstance(applicationContext)
        val repository = NotesRepository(db.dao())
        val prefs = UserPreferencesRepository(applicationContext)
        val driveSyncManager = GoogleDriveSyncManager(repository, prefs)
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

        handleIncomingIntent(intent)

        setContent {
            MyKeepApp(
                viewModel = viewModel,
                initialOpenNoteId = deepLinkNoteId,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.runDueRecurringResets()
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

        // Incoming Share from Chrome, Gmail, YouTube, Photos, etc.
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val imageUri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                if (!text.isNullOrBlank() || imageUri != null) {
                    lifecycleScope.launch {
                        val id = viewModel.captureSharedContent(
                            sharedTitle = subject,
                            sharedText = text,
                            sharedImageUris = listOfNotNull(imageUri),
                        )
                        deepLinkNoteId = id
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
