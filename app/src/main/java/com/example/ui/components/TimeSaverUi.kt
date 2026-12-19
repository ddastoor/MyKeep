package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.domain.QuickSwitcher
import com.example.domain.Snooze
import com.example.integrations.ReadAloudPlayer
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * Jump to a note by typing a few letters (swipe down on the search bar, or Ctrl+K on a keyboard).
 * Same ranking as the web app's Ctrl+K switcher. Private notes only appear while the vault is open.
 */
@Composable
fun QuickSwitcherDialog(
    notes: List<NoteWithDetails>,
    vaultUnlocked: Boolean,
    onOpen: (NoteWithDetails) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val visible = remember(notes, vaultUnlocked) { notes.filter { !it.note.isSensitive && (!it.note.isLocked || vaultUnlocked) } }
    val hits = remember(visible, query) { QuickSwitcher.rank(visible, query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jump to a note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Type a few letters…", maxLines = 1) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        hits.firstOrNull()?.let { onOpen(it.details) } ?: query.trim().takeIf { it.isNotEmpty() }?.let(onCreate)
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .testTag("switcher_input"),
                )
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp).testTag("switcher_results")) {
                    items(hits, key = { it.details.note.id }) { hit ->
                        val n = hit.details.note
                        val title = n.title.trim().ifBlank {
                            n.body.lineSequence().firstOrNull()?.take(60)?.trim().orEmpty()
                                .ifBlank { hit.details.sortedChecklist.firstOrNull()?.text ?: "Untitled note" }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpen(hit.details) }
                                .padding(vertical = 10.dp, horizontal = 4.dp)
                                .testTag("switcher_row"),
                        ) {
                            Icon(
                                when {
                                    n.isLocked -> Icons.Default.Lock
                                    n.noteType == NoteType.CHECKLIST -> Icons.Default.CheckBox
                                    else -> Icons.AutoMirrored.Filled.Notes
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                val sub = if (n.title.isNotBlank() && !n.isLocked) n.body.replace(Regex("\\s+"), " ").take(80) else ""
                                if (sub.isNotBlank()) {
                                    Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (n.isArchived) {
                                Spacer(Modifier.width(8.dp))
                                Text("Archived", maxLines = 1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (query.isNotBlank()) {
                        item(key = "create") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onCreate(query.trim()) }
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                                    .testTag("switcher_create"),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text("Create note \u201c${query.trim()}\u201d", maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Names the current filters before saving them as a search. */
@Composable
fun SaveSearchDialog(initialName: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save this search") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                singleLine = true,
                label = { Text("Name") },
                placeholder = { Text("Receipts this month") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_search_name"),
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("save_search_confirm")) { Text("Save") }
        },
    )
}

/** Picks one reminder time for several notes at once. */
@Composable
fun BulkReminderDialog(count: Int, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val now = remember { System.currentTimeMillis() }
    val nextMonday = remember(now) {
        Calendar.getInstance().apply {
            timeInMillis = now
            do { add(Calendar.DAY_OF_MONTH, 1) } while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val options = Snooze.options(now).map { (o, at) -> o.label to at } + ("Next Monday morning" to nextMonday)
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Remind me" else "Remind me about $count notes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEachIndexed { i, (label, at) ->
                    OutlinedButton(
                        onClick = { onPick(at) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_reminder_option_$i"),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(fmt.format(Date(at)), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Shown on a note while it is read aloud. */
@Composable
fun ReadAloudBar(
    state: ReadAloudPlayer.State,
    rate: Float,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onRate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state == ReadAloudPlayer.State.IDLE) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("read_aloud_bar"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, end = 4.dp)) {
            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when (state) {
                    ReadAloudPlayer.State.PREPARING -> "Starting…"
                    ReadAloudPlayer.State.PAUSED -> "Paused"
                    else -> "Reading aloud…"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            AssistChip(onClick = onRate, label = { Text("${if (rate % 1f == 0f) rate.toInt().toString() else rate.toString()}×", maxLines = 1) })
            if (state == ReadAloudPlayer.State.PAUSED) {
                IconButton(onClick = onResume) { Icon(Icons.Default.PlayArrow, contentDescription = "Resume reading") }
            } else {
                IconButton(onClick = onPause) { Icon(Icons.Default.Pause, contentDescription = "Pause reading") }
            }
            IconButton(onClick = onStop, modifier = Modifier.testTag("read_aloud_stop")) { Icon(Icons.Default.Stop, contentDescription = "Stop reading") }
        }
    }
}
