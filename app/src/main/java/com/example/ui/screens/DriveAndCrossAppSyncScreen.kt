@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui.screens

import com.example.ui.components.isTextCramped
import androidx.compose.foundation.layout.FlowRow
import com.example.ui.components.FormMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import android.Manifest
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import com.example.ui.theme.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.CrossAppSyncLogEntity
import com.example.data.preferences.UserPreferences
import com.example.data.remote.DriveSyncStatus
import com.example.domain.AutoSync
import com.example.integrations.CrossAppSyncModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DriveAndCrossAppSyncScreen(
    preferences: UserPreferences,
    syncStatus: DriveSyncStatus,
    syncOverview: AutoSync.Overview? = null,
    dirtyNotesCount: Int,
    syncLogs: List<CrossAppSyncLogEntity>,
    onBack: () -> Unit,
    onConnectDrive: (Activity, (IntentSenderRequest) -> Unit) -> Unit,
    onHandleDriveAuthResult: (Activity, android.content.Intent?) -> Unit,
    onSyncNow: () -> Unit,
    onDisconnectDrive: () -> Unit,
    onExportVaultJson: suspend () -> String,
    onImportVaultJson: suspend (String) -> Int,
    onToggleAutoSyncCalendar: (Boolean) -> Unit,
    onToggleAutoSyncTasks: (Boolean) -> Unit,
    onRunCalendarBatchSync: () -> Unit,
    onClearSyncLogs: () -> Unit,
    onSetThemeMode: (String) -> Unit,
    onSetNoteFontScale: (Float) -> Unit = {},
    onSetNoteFontWeight: (Int) -> Unit = {},
    onShowMessage: (String) -> Unit,
    onSetClipboardCatcher: (Boolean) -> Unit = {},
    onSetLinkPreviews: (Boolean) -> Unit = {},
    onSetGrabImageText: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    privacySettings: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()

    val driveAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (activity != null) {
            onHandleDriveAuthResult(activity, result.data)
        }
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val ok = grants[Manifest.permission.WRITE_CALENDAR] == true && grants[Manifest.permission.READ_CALENDAR] == true
        if (ok) {
            onShowMessage("Calendar sync permissions granted — syncing reminders now")
            onRunCalendarBatchSync()
        } else {
            onShowMessage("Calendar permission denied. Manual 1-tap Calendar export still works.")
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = onExportVaultJson()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                }
                onShowMessage("Exported MyKeep backup JSON")
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                }
                val applied = onImportVaultJson(text)
                onShowMessage("Merged $applied note(s) from backup bundle")
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("sync_back_button")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Google Drive sync", style = MaterialTheme.typography.headlineSmall)
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Google Drive AppData Cloud Storage Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("google_drive_sync_card"),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val icon = when (syncStatus) {
                            is DriveSyncStatus.Synced -> Icons.Default.CloudDone
                            is DriveSyncStatus.Syncing -> Icons.Default.CloudSync
                            else -> Icons.Default.CloudOff
                        }
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = if (syncStatus is DriveSyncStatus.Synced) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Private Google Drive folder", style = MaterialTheme.typography.titleMedium)
                            val subtitle = when (syncStatus) {
                                is DriveSyncStatus.Syncing -> "Syncing with your Google Drive appDataFolder…"
                                is DriveSyncStatus.Synced -> {
                                    val ts = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(syncStatus.syncedAtMillis))
                                    "Synced $ts • ${syncStatus.uploadedNotes} notes"
                                }
                                is DriveSyncStatus.SetupRequired -> "Android OAuth Client ID setup needed in Google Cloud Console."
                                is DriveSyncStatus.Error -> syncStatus.message
                                DriveSyncStatus.Disconnected -> {
                                    if (preferences.driveLastSyncedAt > 0L) {
                                        val ts = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(preferences.driveLastSyncedAt))
                                        "Last synced $ts • Reconnect to sync now"
                                    } else {
                                        "Notes are kept in a hidden MyKeep folder in your own Google Drive."
                                    }
                                }
                            }
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (syncOverview != null && syncOverview.state != AutoSync.State.OFF) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    Icon(syncOverview.icon(), contentDescription = null, tint = syncOverview.tint(), modifier = Modifier.size(16.dp))
                                    Text(
                                        syncOverview.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = syncOverview.tint(),
                                        modifier = Modifier.testTag("sync_overview"),
                                    )
                                }
                                Text(
                                    "Syncs on its own a few seconds after each change, when you open MyKeep, every few minutes while it's open, and in the background.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            preferences.signedInEmail?.let { email ->
                                Text(
                                    "Signed in as $email",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.testTag("signed_in_account"),
                                )
                            }
                        }
                    }

                    if (syncStatus is DriveSyncStatus.SetupRequired) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("drive_oauth_setup_guide"),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "One-time Android OAuth Client setup required",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "In Google Cloud Console (project mykeep-518207), enable the Google Drive API, set up the OAuth consent screen (add your account as a test user), then check that an Android OAuth 2.0 Client ID exists with the exact values below.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Package name", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(syncStatus.packageName, style = MaterialTheme.typography.bodySmall)
                                    }
                                    IconButton(
                                        onClick = {
                                            clipboard.setPrimaryClip(ClipData.newPlainText("Package", syncStatus.packageName))
                                            onShowMessage("Copied package name")
                                        },
                                        modifier = Modifier.testTag("copy_package_name_button"),
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy package name", modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (!syncStatus.sha1Fingerprint.isNullOrBlank()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("APK Signing SHA-1", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            Text(syncStatus.sha1Fingerprint, style = MaterialTheme.typography.bodySmall)
                                        }
                                        IconButton(
                                            onClick = {
                                                clipboard.setPrimaryClip(ClipData.newPlainText("SHA-1", syncStatus.sha1Fingerprint))
                                                onShowMessage("Copied APK SHA-1 fingerprint")
                                            },
                                            modifier = Modifier.testTag("copy_sha1_button"),
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy SHA-1 fingerprint", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        val intent = Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://console.cloud.google.com/apis/credentials?project=mykeep-518207")
                                        )
                                        runCatching { context.startActivity(intent) }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_gcp_credentials_button"),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open Google Cloud credentials")
                                }
                            }
                        }
                    }

                    Text(
                        text = "$dirtyNotesCount local change(s) pending cloud push",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (syncStatus is DriveSyncStatus.Synced) {
                                    onSyncNow()
                                } else if (activity != null) {
                                    onConnectDrive(activity) { req -> driveAuthLauncher.launch(req) }
                                }
                            },
                            enabled = syncStatus !is DriveSyncStatus.Syncing,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("connect_drive_button"),
                        ) {
                            if (syncStatus is DriveSyncStatus.Syncing) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                when {
                                    syncStatus is DriveSyncStatus.Syncing -> "Syncing…"
                                    syncStatus is DriveSyncStatus.Synced -> "Sync Now"
                                    preferences.driveAccountEmail != null -> "Reconnect"
                                    else -> "Sign in with Google"
                                }
                            )
                        }

                        if (syncStatus is DriveSyncStatus.Synced || preferences.driveAccountEmail != null) {
                            OutlinedButton(
                                onClick = onDisconnectDrive,
                                modifier = Modifier.testTag("disconnect_drive_button"),
                            ) {
                                Text("Sign out")
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Side by side normally; stacked when large text would squeeze the labels.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = if (isTextCramped(420)) 1 else 2,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedButton(
                            onClick = { exportBackupLauncher.launch("mykeep_vault_backup.json") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("export_backup_json_button"),
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export JSON")
                        }
                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("restore_backup_json_button"),
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Restore JSON")
                        }
                    }
                }
            }

            // 2. Cross-App Synchronization Module (Google Calendar & Device Task Managers)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cross_app_sync_card"),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Text("Calendar and task apps", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "Put MyKeep reminders on your Google Calendar and send checklists to your task app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-sync reminders to Google Calendar", style = MaterialTheme.typography.titleSmall)
                            Text("Adds and updates events in your calendar automatically", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = preferences.autoSyncCalendar,
                            onCheckedChange = onToggleAutoSyncCalendar,
                            modifier = Modifier.testTag("toggle_auto_calendar_sync"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Send checklists to your task app", style = MaterialTheme.typography.titleSmall)
                            Text("One tap sends a checklist or reminder to your default task app", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = preferences.autoSyncTasks,
                            onCheckedChange = onToggleAutoSyncTasks,
                            modifier = Modifier.testTag("toggle_auto_tasks_sync"),
                        )
                    }

                    val hasCalPerms = CrossAppSyncModule.hasCalendarPermissions(context)
                    Button(
                        onClick = {
                            if (hasCalPerms) {
                                onRunCalendarBatchSync()
                            } else {
                                calendarPermissionLauncher.launch(
                                    arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync_all_calendar_button"),
                    ) {
                        Text(if (hasCalPerms) "Sync reminders to Google Calendar now" else "Allow calendar access and sync reminders")
                    }
                }
            }

            // 3. Appearance (Theme + Note text size & boldness)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Appearance", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("SYSTEM" to "System", "LIGHT" to "Light", "DARK" to "Dark").forEach { (key, label) ->
                            FilterChip(
                                selected = preferences.themeMode == key,
                                onClick = { onSetThemeMode(key) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("theme_chip_${key.lowercase()}"),
                            )
                        }
                    }
                    HorizontalDivider()
                    com.example.ui.components.NoteTypographySettingsSection(
                        fontScale = preferences.noteFontScale,
                        fontWeight = preferences.noteFontWeight,
                        onScaleChange = onSetNoteFontScale,
                        onWeightChange = onSetNoteFontWeight,
                    )
                }
            }

            QuickCaptureSettingsCard(
                preferences = preferences,
                onSetClipboardCatcher = onSetClipboardCatcher,
                onSetLinkPreviews = onSetLinkPreviews,
                onSetGrabImageText = onSetGrabImageText,
            )

            // Privacy, password-protected backups and insight settings
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth().testTag("privacy_settings_card"),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Privacy and backups", style = MaterialTheme.typography.titleMedium)
                    privacySettings()
                }
            }

            // 4. Recent Cross-App Sync Activity Log
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Recent sync activity", style = MaterialTheme.typography.titleMedium)
                        if (syncLogs.isNotEmpty()) {
                            TextButton(onClick = onClearSyncLogs) { Text("Clear") }
                        }
                    }
                    if (syncLogs.isEmpty()) {
                        Text(
                            "No sync events yet. Connect Google Drive or push a reminder to Google Calendar / Task Manager to see logs here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        syncLogs.take(10).forEach { log ->
                            val ts = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(log.timestamp))
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Text(
                                    text = "${log.targetApp} • ${log.status} • $ts",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                                Text(log.noteTitle, style = MaterialTheme.typography.titleSmall)
                                Text(log.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}
