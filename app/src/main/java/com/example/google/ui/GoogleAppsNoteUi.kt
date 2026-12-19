package com.example.google.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteContactEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.data.repository.NotesRepository
import com.example.google.GoogleApiAuth
import com.example.google.GoogleAuthResult
import com.example.google.GoogleScopes
import com.example.google.calendar.EventNotes
import com.example.google.contacts.ContactMentions
import com.example.google.contacts.PickContactPhone
import com.example.google.docs.GoogleDocsExport
import com.example.integrations.MeetingEvent
import com.example.integrations.MeetingNotesFromCalendar
import com.example.ui.components.MyKeepModalDialog
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.launchSafely(intent: Intent, onFail: (String) -> Unit) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { onFail("No app can open that.") }
}

/**
 * Chips under a note for its Google links: the calendar event it is attached to, the Google Doc it
 * was sent to, the email it came from and the people it mentions. Shows nothing when there are none.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoogleLinksStrip(
    note: NoteEntity,
    repository: NotesRepository,
    onShowMessage: (String) -> Unit,
    onOpenPerson: (NoteContactEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val people by remember(note.id) { repository.observeContactsForNote(note.id) }.collectAsState(initial = emptyList())
    val event = EventNotes.describe(note)
    if (event == null && note.googleDocId == null && note.sourceUrl == null && people.isEmpty()) return

    FlowRow(
        modifier = modifier.fillMaxWidth().testTag("google_links_strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (event != null) {
            InputChip(
                selected = false,
                onClick = { note.attachedEventId?.let { context.launchSafely(EventNotes.openEventIntent(it), onShowMessage) } },
                label = { Text(event, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Event, contentDescription = null, modifier = Modifier.size(16.dp)) },
                trailingIcon = {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Detach from event",
                        modifier = Modifier
                            .size(16.dp)
                            .clickable {
                                scope.launch {
                                    EventNotes.detach(context.applicationContext, note.id)
                                    onShowMessage("Detached from ${note.attachedEventTitle ?: "the event"}")
                                }
                            },
                    )
                },
                modifier = Modifier.testTag("chip_attached_event"),
            )
        }
        note.googleDocId?.let { docId ->
            AssistChip(
                onClick = { context.launchSafely(Intent(Intent.ACTION_VIEW, Uri.parse(GoogleDocsExport.docUrl(docId))), onShowMessage) },
                label = { Text("Google Doc") },
                leadingIcon = { Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("chip_google_doc"),
            )
        }
        note.sourceUrl?.let { url ->
            AssistChip(
                onClick = { context.launchSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)), onShowMessage) },
                label = { Text(note.sourceLabel ?: "Source", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("chip_note_source"),
            )
        }
        people.forEach { person ->
            AssistChip(
                onClick = { onOpenPerson(person) },
                label = { Text("@${person.displayName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("chip_person_${person.contactKey}"),
            )
        }
    }
}

/**
 * The note's "Google apps" menu: attach to a calendar event, send to Google Docs, mention a contact.
 * [onMention] adds "@Name" to the note (the screen knows whether it is being edited).
 */
@Composable
fun GoogleAppsNoteDialog(
    details: NoteWithDetails,
    repository: NotesRepository,
    onDismiss: () -> Unit,
    onMention: (name: String) -> Unit,
    onShowMessage: (String) -> Unit,
    beforeExport: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { MyKeepDatabase.getInstance(context).dao() }
    var pickingEvent by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    fun export(token: String) {
        exporting = true
        scope.launch {
            // Re-read so edits saved just before sending are included (locked notes never get here).
            val fresh = repository.getNoteOnce(details.note.id)?.takeIf { !it.note.isLocked } ?: details
            GoogleDocsExport(dao).send(fresh, token)
                .onSuccess { result ->
                    onShowMessage(if (result.updatedExisting) "Updated the Google Doc" else "Sent to Google Docs")
                    context.launchSafely(Intent(Intent.ACTION_VIEW, Uri.parse(result.url)), onShowMessage)
                    onDismiss()
                }
                .onFailure { onShowMessage(it.message ?: "Couldn't send to Google Docs") }
            exporting = false
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val activity = context.findActivity()
        val token = activity?.let { GoogleApiAuth.tokenFromConsent(it, result.data) }
        if (token != null) export(token) else { exporting = false; onShowMessage("Google Docs access wasn't granted") }
    }
    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pickingEvent = true else onShowMessage("MyKeep needs calendar access to attach notes to events")
    }
    val pickContact = rememberLauncherForActivityResult(PickContactPhone()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val picked = ContactMentions.readPicked(context, uri)
        if (picked == null) {
            onShowMessage("Couldn't read that contact")
        } else {
            scope.launch {
                ContactMentions.link(repository, details.note.id, picked)
                onMention(picked.displayName)
                onShowMessage("Mentioned ${picked.displayName}")
                onDismiss()
            }
        }
    }

    if (pickingEvent) {
        EventPickerDialog(
            onDismiss = { pickingEvent = false },
            onPick = { event ->
                scope.launch {
                    EventNotes.attach(context.applicationContext, details.note.id, event)
                    onShowMessage("Attached to ${event.title.ifBlank { "the event" }}. You'll get a reminder 5 minutes before it starts.")
                    pickingEvent = false
                    onDismiss()
                }
            },
        )
        return
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Google apps") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ActionRow(
                    icon = { Icon(Icons.Default.Event, contentDescription = null) },
                    title = if (details.note.attachedEventId != null) "Attach to a different event" else "Attach to a calendar event",
                    detail = EventNotes.describe(details.note)?.let { "Now: $it" } ?: "Reminds you 5 minutes before it starts",
                    tag = "google_action_attach_event",
                ) {
                    if (MeetingNotesFromCalendar.hasReadPermission(context)) pickingEvent = true
                    else calendarPermission.launch(Manifest.permission.READ_CALENDAR)
                }
                if (details.note.attachedEventId != null) {
                    ActionRow(
                        icon = { Icon(Icons.Default.Close, contentDescription = null) },
                        title = "Detach from ${details.note.attachedEventTitle ?: "event"}",
                        detail = null,
                        tag = "google_action_detach_event",
                    ) {
                        scope.launch {
                            EventNotes.detach(context.applicationContext, details.note.id)
                            onShowMessage("Detached from the event")
                            onDismiss()
                        }
                    }
                }
                HorizontalDivider()
                ActionRow(
                    icon = { Icon(Icons.Default.Description, contentDescription = null) },
                    title = when {
                        exporting -> "Sending to Google Docs…"
                        details.note.googleDocId != null -> "Update Google Doc"
                        else -> "Send to Google Docs"
                    },
                    detail = "A formatted Doc with a link back to this note",
                    tag = "google_action_send_docs",
                ) {
                    if (exporting) return@ActionRow
                    if (details.note.isLocked) {
                        onShowMessage("Vault notes stay on this phone. Unlock the note to send it to Google Docs.")
                        return@ActionRow
                    }
                    beforeExport()
                    exporting = true
                    scope.launch {
                        when (val auth = GoogleApiAuth.request(context, listOf(GoogleScopes.DRIVE_FILE))) {
                            is GoogleAuthResult.Token -> export(auth.accessToken)
                            is GoogleAuthResult.NeedsConsent ->
                                consent.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                            is GoogleAuthResult.Failed -> { exporting = false; onShowMessage(auth.message) }
                        }
                    }
                }
                HorizontalDivider()
                ActionRow(
                    icon = { Icon(Icons.Default.AlternateEmail, contentDescription = null) },
                    title = "Mention a contact",
                    detail = "Adds @Name and lists this note on their page",
                    tag = "google_action_mention",
                ) {
                    runCatching { pickContact.launch(Unit) }.onFailure { onShowMessage("No contacts app found") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun ActionRow(
    icon: @Composable () -> Unit,
    title: String,
    detail: String?,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Upcoming events in the next two weeks to attach a note to. */
@Composable
fun EventPickerDialog(onDismiss: () -> Unit, onPick: (MeetingEvent) -> Unit) {
    val context = LocalContext.current
    var events by remember { mutableStateOf<List<MeetingEvent>?>(null) }
    LaunchedEffect(Unit) { events = EventNotes.upcomingEvents(context.applicationContext) }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Attach to an event") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                when {
                    events == null -> Text("Loading your calendar…")
                    events!!.isEmpty() -> Text("No events in the next two weeks.")
                    else -> events!!.forEach { event ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onPick(event) }
                                .padding(vertical = 8.dp)
                                .testTag("event_option_${event.eventId}"),
                        ) {
                            Text(event.title.ifBlank { "(No title)" }, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                format.format(Date(event.startMillis)) + (event.location.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A person's page: every note that mentions them, with call and WhatsApp. */
@Composable
fun PersonNotesDialog(
    person: NoteContactEntity,
    repository: NotesRepository,
    onDismiss: () -> Unit,
    onOpenNote: (String) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val links by remember { repository.observeAllNoteContacts() }.collectAsState(initial = emptyList())
    val notes by repository.allNotesFlow.collectAsState(initial = emptyList())
    val noteIds = links.filter { it.contactKey == person.contactKey }.map { it.noteId }.toSet()
    val mentioned = notes.filter { it.note.id in noteIds && !it.note.isTrashed }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(person.displayName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (person.phone.isNotBlank()) {
                        OutlinedButton(
                            onClick = { context.launchSafely(ContactMentions.dialIntent(person.phone), onShowMessage) },
                            modifier = Modifier.testTag("person_call"),
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("  Call")
                        }
                        ContactMentions.whatsAppIntent(person.phone)?.let { wa ->
                            OutlinedButton(
                                onClick = { context.launchSafely(wa, onShowMessage) },
                                modifier = Modifier.testTag("person_whatsapp"),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("  WhatsApp")
                            }
                        }
                    }
                    if (!person.contactKey.startsWith("name:")) {
                        IconButton(onClick = { context.launchSafely(ContactMentions.openContactIntent(person.contactKey), onShowMessage) }) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open in Contacts")
                        }
                    }
                }
                Text(
                    if (mentioned.size == 1) "1 note" else "${mentioned.size} notes",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    mentioned.forEach { d ->
                        val locked = d.note.isLocked
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onOpenNote(d.note.id) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(
                                if (locked) "Locked note" else d.note.title.ifBlank { "Untitled" },
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (!locked && d.note.body.isNotBlank()) {
                                Text(
                                    d.note.body.trim(),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
