package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.CaptureTools
import com.example.ui.MyKeepViewModel
import com.example.ui.capturePlace
import com.example.ui.components.ExpiryRow
import com.example.ui.components.rememberGooglePhotosPicker
import com.example.ui.importWhatsAppChat
import com.example.ui.newNoteFromImages
import com.example.ui.readWhatsAppExport
import kotlinx.coroutines.launch

/** A WhatsApp chat waiting for "import as list or note". */
data class PendingChat(val name: String, val messages: List<CaptureTools.ChatMessage>)

/** A chat export shared to MyKeep from WhatsApp, waiting for the capture screen to pick it up. */
object CaptureInbox {
    val chat = kotlinx.coroutines.flow.MutableStateFlow<PendingChat?>(null)
}

/**
 * Capture and expiry: new notes from Google Photos, places from Google Maps, WhatsApp chat
 * imports, and the expiry tracker. The web app has the same in its "+" menu and Expiry tracker.
 */
@Composable
fun CaptureHubScreen(
    viewModel: MyKeepViewModel,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    incomingChat: PendingChat? = null,
    onIncomingChatHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notes by viewModel.repository.allNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var showPlace by remember { mutableStateOf(false) }
    var chat by remember { mutableStateOf<PendingChat?>(null) }
    LaunchedEffect(incomingChat) { if (incomingChat != null) { chat = incomingChat; onIncomingChatHandled() } }
    val pickPhotos = rememberGooglePhotosPicker { uris -> scope.launch { viewModel.newNoteFromImages(uris)?.let(onOpenNote) } }
    val pickChat = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val read = readWhatsAppExport(context, uri)
            val messages = read?.second?.let(CaptureTools::parseWhatsAppChat).orEmpty()
            if (read == null || messages.isEmpty()) viewModel.emitMessage("That file doesn't look like a WhatsApp chat export")
            else chat = PendingChat(read.first, messages)
        }
    }
    val now = System.currentTimeMillis()
    val expiring = remember(notes) { CaptureTools.expiringNotes(notes) }

    Scaffold(
        topBar = {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("capture_hub_back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Text("Capture & expiry", style = MaterialTheme.typography.headlineSmall)
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("capture_hub"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                ListItem(
                    headlineContent = { Text("New note from Google Photos") },
                    supportingContent = { Text("Pick photos from your Google Photos library") },
                    leadingContent = { Icon(Icons.Default.Photo, contentDescription = null) },
                    modifier = Modifier.testTag("hub_google_photos").clickable { pickPhotos() },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text("Save a place from Google Maps") },
                    supportingContent = { Text("Or share a place from Google Maps straight to MyKeep") },
                    leadingContent = { Icon(Icons.Default.Place, contentDescription = null) },
                    modifier = Modifier.testTag("hub_place").clickable { showPlace = true },
                )
            }
            item {
                ListItem(
                    headlineContent = { Text("Import a WhatsApp chat") },
                    supportingContent = { Text("WhatsApp › chat › ⋮ › More › Export chat › share to MyKeep, or pick the file here") },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                    modifier = Modifier.testTag("hub_whatsapp").clickable { pickChat.launch(arrayOf("text/plain", "application/zip")) },
                )
            }
            item {
                Text("Expiry tracker", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
                Text(
                    "Notes with a line like “Expires: 12 Mar 2027” (type /expiry, or ⋮ › Send & capture › Set expiry date). MyKeep reminds you 30 days before.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expiring.isEmpty()) item { Text("Nothing expiring yet.", modifier = Modifier.padding(vertical = 8.dp).testTag("expiry_empty")) }
            items(expiring, key = { it.details.note.id }) { e -> ExpiryRow(e.details.note, e.expiry, now) { onOpenNote(e.details.note.id) } }
        }
    }

    if (showPlace) PlacePasteDialog(onDismiss = { showPlace = false }) { place ->
        showPlace = false
        scope.launch { onOpenNote(viewModel.capturePlace(place)) }
    }
    chat?.let { c ->
        WhatsAppImportDialog(c, onDismiss = { chat = null }) { asChecklist, sender ->
            chat = null
            scope.launch { onOpenNote(viewModel.importWhatsAppChat(c.name, c.messages.filter { sender == null || it.sender == sender }, asChecklist)) }
        }
    }
}

@Composable
private fun PlacePasteDialog(onDismiss: () -> Unit, onSave: (CaptureTools.MapsPlace) -> Unit) {
    var text by remember { mutableStateOf("") }
    val place = remember(text) { CaptureTools.parseMapsShare(text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save a place from Google Maps") },
        text = {
            Column {
                Text("In Google Maps, open a place › Share › Copy link, and paste it here.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth().testTag("place_text"), placeholder = { Text("https://maps.app.goo.gl/…") })
                place?.let { Text("${it.name}${if (it.address.isNotBlank()) " · ${it.address}" else ""}", style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(enabled = place != null, onClick = { onSave(place!!) }, modifier = Modifier.testTag("place_save")) { Text("Save place") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun WhatsAppImportDialog(chat: PendingChat, onDismiss: () -> Unit, onImport: (asChecklist: Boolean, sender: String?) -> Unit) {
    var asChecklist by remember { mutableStateOf(true) }
    var sender by remember { mutableStateOf<String?>(null) }
    val senders = remember(chat) { chat.messages.map { it.sender }.distinct() }
    val chosen = chat.messages.filter { sender == null || it.sender == sender }
    val preview = remember(chosen) { CaptureTools.chatToChecklistItems(chosen) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import a WhatsApp chat") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("whatsapp_import_dialog"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${chat.name} · ${chat.messages.size} messages")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = asChecklist, onClick = { asChecklist = true }, label = { Text("Checklist") })
                    FilterChip(selected = !asChecklist, onClick = { asChecklist = false }, label = { Text("Whole chat") })
                }
                if (senders.size > 1) {
                    Text("From", style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = sender == null, onClick = { sender = null }, label = { Text("Everyone") })
                        senders.forEach { s -> FilterChip(selected = sender == s, onClick = { sender = s }, label = { Text(s) }) }
                    }
                }
                if (asChecklist) Text(
                    "${preview.size} items: ${preview.take(6).joinToString(", ") { it.text }}${if (preview.size > 6) "…" else ""}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("whatsapp_preview"),
                )
            }
        },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onImport(asChecklist, sender) }, modifier = Modifier.testTag("whatsapp_import_save")) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
