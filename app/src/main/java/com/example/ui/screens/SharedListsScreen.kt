package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.SharedChecklistEntity
import com.example.data.sharing.SharedChecklistMerge
import com.example.ui.MyKeepViewModel
import com.example.ui.components.MyKeepModalDialog

internal fun Context.findHostActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/** Launcher for the Google Drive consent screen that a shared-list action may need. */
@Composable
fun rememberSharedListConsentLauncher(viewModel: MyKeepViewModel): (IntentSenderRequest) -> Unit {
    val activity = LocalContext.current.findHostActivity()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (activity != null) viewModel.onSharedListConsentResult(activity, result.data)
    }
    return { request -> launcher.launch(request) }
}

fun sharedListStatusText(entity: SharedChecklistEntity?, error: String?): String = when {
    entity == null -> ""
    error != null -> "Not synced: $error"
    entity.lastSyncedAt > 0 -> "Synced " + DateUtils.getRelativeTimeSpanString(
        entity.lastSyncedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS,
    )
    else -> "Waiting to sync"
}

/** All live lists on this phone, plus joining a list someone shared. */
@Composable
fun SharedListsScreen(
    viewModel: MyKeepViewModel,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
) {
    val shared by viewModel.sharedLists.collectAsStateWithLifecycle()
    val errors by viewModel.sharedListErrors.collectAsStateWithLifecycle()
    val home by viewModel.homeUiState.collectAsStateWithLifecycle()
    val titles = remember(home) {
        (home.pinnedNotes + home.otherNotes).associate { it.note.id to it.note.title }
    }
    val requestConsent = rememberSharedListConsentLauncher(viewModel)
    var link by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("shared_lists_back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Shared lists", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (shared.isNotEmpty()) {
                    IconButton(onClick = { viewModel.syncSharedListsNow(reportResult = true) }) {
                        Icon(Icons.Default.CloudSync, contentDescription = "Sync all shared lists")
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "A shared list lives in Google Drive. Everyone you invite can tick items off and add " +
                        "new ones from their own phone, and changes show up within about half a minute.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Join a shared list", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Paste the Google Drive link from the invite email.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = link,
                            onValueChange = { link = it },
                            singleLine = true,
                            placeholder = { Text("https://drive.google.com/file/d/…") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("join_shared_list_input"),
                        )
                        Button(
                            enabled = SharedChecklistMerge.parseDriveFileId(link) != null,
                            onClick = {
                                viewModel.joinSharedChecklist(link, requestConsent) { noteId ->
                                    link = ""
                                    onOpenNote(noteId)
                                }
                            },
                            modifier = Modifier.testTag("join_shared_list_button"),
                        ) { Text("Join list") }
                    }
                }
            }
            if (shared.isEmpty()) {
                item {
                    Text(
                        "No shared lists yet. To share one, open a checklist, tap ⋮ and choose Share list live.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            } else {
                item { HorizontalDivider() }
                items(shared.values.toList(), key = { it.noteId }) { entity ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenNote(entity.noteId) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(
                                titles[entity.noteId]?.ifBlank { null } ?: entity.baseTitle.ifBlank { "Untitled list" },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                listOfNotNull(
                                    if (entity.isOwner) "You share this" else "Shared with you",
                                    entity.sharedWith.ifBlank { null },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                sharedListStatusText(entity, errors[entity.noteId]),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (errors[entity.noteId] != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Invite people to a checklist, see who it's shared with, or stop syncing it. */
@Composable
fun ShareLiveListDialog(
    noteId: String,
    viewModel: MyKeepViewModel,
    /** From [rememberSharedListConsentLauncher] in the screen, which outlives this dialog. */
    requestConsent: (IntentSenderRequest) -> Unit,
    onDismiss: () -> Unit,
    onCopyLink: (String) -> Unit,
) {
    val shared by viewModel.sharedLists.collectAsStateWithLifecycle()
    val errors by viewModel.sharedListErrors.collectAsStateWithLifecycle()
    val entity = shared[noteId]
    var emails by remember { mutableStateOf("") }
    val parsed = emails.split(",", ";", " ", "\n").map { it.trim() }.filter { it.contains("@") }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entity == null) "Share list live" else "Live shared list") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (entity == null) {
                    Text(
                        "MyKeep saves this list to your Google Drive and invites people to edit it. " +
                            "Ticks and new items sync both ways.",
                    )
                } else {
                    Text(sharedListStatusText(entity, errors[noteId]), style = MaterialTheme.typography.bodySmall)
                    if (entity.sharedWith.isNotBlank()) Text("Shared with ${entity.sharedWith}")
                }
                OutlinedTextField(
                    value = emails,
                    onValueChange = { emails = it },
                    label = { Text(if (entity == null) "Invite by email (optional)" else "Invite more people") },
                    placeholder = { Text("name@gmail.com, …") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("share_live_emails"),
                )
                if (entity != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onCopyLink(SharedChecklistMerge.driveLinkFor(entity.driveFileId)) }) {
                            Text("Copy link")
                        }
                        TextButton(onClick = { viewModel.syncSharedListsNow(noteId, reportResult = true) }) {
                            Text("Sync now")
                        }
                        TextButton(onClick = {
                            viewModel.stopSharingChecklist(noteId)
                            onDismiss()
                        }) {
                            Text("Stop syncing", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = entity == null || parsed.isNotEmpty(),
                onClick = {
                    viewModel.shareChecklistLive(noteId, parsed, requestConsent)
                    onDismiss()
                },
                modifier = Modifier.testTag("share_live_confirm"),
            ) { Text(if (entity == null) "Share" else "Invite") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
