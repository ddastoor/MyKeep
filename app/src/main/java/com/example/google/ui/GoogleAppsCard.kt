package com.example.google.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.connect.ConnectGraph
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteContactEntity
import com.example.data.repository.NotesRepository
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAppsSettings
import com.example.google.GoogleAppsState
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.google.calendar.EventNotes
import com.example.google.tasks.GoogleTasksSync
import com.example.google.tasks.TasksSyncWorker
import com.example.integrations.MeetingNotesFromCalendar
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** "Google apps" in Connected apps: Tasks sync, event reminders, Gmail links, voice commands and people. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoogleAppsCard(
    repository: NotesRepository,
    onShowMessage: (String) -> Unit,
    onOpenPerson: (NoteContactEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val settings = remember { GoogleAppsSettings(app) }
    val state by settings.state.collectAsState(initial = GoogleAppsState())
    val dao = remember { MyKeepDatabase.getInstance(app).dao() }
    val linkedTasks by remember { repository.observeGoogleTaskLinkCount() }.collectAsState(initial = 0)
    val contacts by remember { repository.observeAllNoteContacts() }.collectAsState(initial = emptyList())
    var syncing by remember { mutableStateOf(false) }

    fun runTasksSync(token: String) {
        syncing = true
        scope.launch {
            val result = GoogleTasksSync(dao, ConnectGraph.repository(app), settings).sync(token)
            result.onSuccess {
                settings.setTasksSyncEnabled(true)
                TasksSyncWorker.schedule(app)
                onShowMessage("Google Tasks: ${it.summary}")
            }.onFailure { onShowMessage(it.message ?: "Google Tasks sync failed") }
            syncing = false
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = context.findActivity()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token != null) runTasksSync(token) else { syncing = false; onShowMessage("Google Tasks access wasn't granted") }
    }

    fun connectTasks() {
        syncing = true
        scope.launch {
            when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.TASKS))) {
                is GoogleAuthResult.Token -> runTasksSync(auth.accessToken)
                is GoogleAuthResult.NeedsConsent -> consent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                is GoogleAuthResult.Failed -> { syncing = false; onShowMessage(auth.message) }
            }
        }
    }

    val gmailConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = context.findActivity()?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        scope.launch { settings.setGmailThreadLookup(token != null) }
        if (token == null) onShowMessage("Gmail access wasn't granted; shared emails get a search link instead")
    }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scope.launch { EventNotes.refreshAll(app) }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth().testTag("google_apps_card"),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Google apps", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Tasks, Calendar, Docs, Gmail, Contacts and \"Hey Google\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Google Tasks
            ToggleRow(
                label = "Sync dated checklist items with Google Tasks",
                detail = "Items with a date (\"call the dentist friday\") go to a \"MyKeep\" list in Google Tasks. " +
                    "Ticking or renaming on either side updates both; tasks you add to that list show up in a \"Google Tasks\" note.",
                checked = state.tasksSyncEnabled,
                tag = "google_tasks_switch",
            ) { on ->
                if (on) connectTasks() else scope.launch {
                    GoogleTasksSync(dao, ConnectGraph.repository(app), settings).disconnect()
                    TasksSyncWorker.cancel(app)
                    onShowMessage("Stopped syncing with Google Tasks. Tasks already there stay.")
                }
            }
            if (state.tasksSyncEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { connectTasks() }, enabled = !syncing, modifier = Modifier.testTag("google_tasks_sync_now")) {
                        Text(if (syncing) "Syncing…" else "Sync now")
                    }
                    Text(
                        buildString {
                            append(if (linkedTasks == 1) "1 item linked" else "$linkedTasks items linked")
                            if (state.tasksLastSyncAt > 0) {
                                append(" · ")
                                append(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(state.tasksLastSyncAt)))
                                append(": ")
                                append(state.tasksLastSummary)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            HorizontalDivider()

            // Calendar
            ToggleRow(
                label = "Remind me 5 minutes before events with a note",
                detail = "Attach a note to an event from the note's menu (Google apps). " +
                    if (MeetingNotesFromCalendar.hasReadPermission(context)) "" else "Needs calendar access.",
                checked = state.eventRemindersEnabled,
                tag = "event_reminders_switch",
            ) { on ->
                scope.launch {
                    settings.setEventRemindersEnabled(on)
                    EventNotes.refreshAll(app)
                }
                if (on && !MeetingNotesFromCalendar.hasReadPermission(context)) {
                    calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                }
            }
            HorizontalDivider()

            // Gmail
            ToggleRow(
                label = "Find the exact email when sharing from Gmail",
                detail = "Notes shared from Gmail keep a link back to the email. With this on, MyKeep looks up the exact " +
                    "thread (needs read-only Gmail access); off, the link searches Gmail for it.",
                checked = state.gmailThreadLookup,
                tag = "gmail_lookup_switch",
            ) { on ->
                if (!on) {
                    scope.launch { settings.setGmailThreadLookup(false) }
                } else scope.launch {
                    when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.GMAIL_READONLY))) {
                        is GoogleAuthResult.Token -> settings.setGmailThreadLookup(true)
                        is GoogleAuthResult.NeedsConsent ->
                            gmailConsent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                        is GoogleAuthResult.Failed -> onShowMessage(auth.message)
                    }
                }
            }
            HorizontalDivider()

            // Voice
            Text("\"Hey Google\" commands", style = MaterialTheme.typography.bodyMedium)
            Text(
                "\"Hey Google, add milk and eggs to my grocery list in MyKeep\"\n" +
                    "\"Hey Google, create a packing list in MyKeep\"\n" +
                    "\"Hey Google, open my trip plan in MyKeep\"",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // People
            val people = contacts.distinctBy { it.contactKey }
            if (people.isNotEmpty()) {
                HorizontalDivider()
                Text("People in your notes", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    people.forEach { person ->
                        val count = contacts.count { it.contactKey == person.contactKey }
                        AssistChip(
                            onClick = { onOpenPerson(person) },
                            label = { Text("${person.displayName} ($count)") },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, detail: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotBlank()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}
