package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.CaptureAppend
import com.example.domain.INote
import com.example.domain.Insights

/**
 * Searchable Existing Note Picker for appending any capture bar entity to an existing note
 * (1:1 parity with ExistingNotePickerDialog in web/src/ui/CaptureAppendDialogs.tsx).
 */
@Composable
fun ExistingNotePickerDialog(
    notes: List<NoteWithDetails>,
    tags: List<TagEntity>,
    title: String = "Choose an existing note",
    subtitle: String = "Appended neatly at the end of the note.",
    onPick: (NoteWithDetails) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var includeArchived by remember { mutableStateOf(false) }
    val matches = remember(notes, tags, query, includeArchived) {
        CaptureAppend.filterAppendableNotes(notes, tags, query, includeArchived)
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        modifier = Modifier.testTag("existing_note_picker"),
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Search notes by title, text or tag…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.fillMaxWidth().testTag("existing_note_search"),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { includeArchived = !includeArchived }
                        .testTag("existing_note_include_archived_row"),
                ) {
                    Checkbox(
                        checked = includeArchived,
                        onCheckedChange = { includeArchived = it },
                        modifier = Modifier.testTag("existing_note_include_archived"),
                    )
                    Text("Include archived notes", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
                if (matches.isEmpty()) {
                    Text(
                        text = if (query.isNotBlank()) "No notes match “${query.trim()}”." else "No existing notes available yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp).testTag("existing_note_empty"),
                    )
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).testTag("existing_note_list"),
                    ) {
                        items(matches.take(60), key = { it.note.id }) { d ->
                            val preview = remember(d) {
                                (listOf(d.note.body) + d.sortedChecklist.map { it.text })
                                    .joinToString(" ")
                                    .replace(Regex("\\s+"), " ")
                                    .trim()
                                    .take(100)
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onPick(d) }
                                    .testTag("existing_note_option_${d.note.id}"),
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(
                                            if (d.note.noteType == NoteType.CHECKLIST) Icons.Default.CheckBox else Icons.Default.Description,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            Insights.noteTitle(INote.from(d)),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (d.note.isArchived) {
                                            Text("Archived", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    if (preview.isNotEmpty()) {
                                        Text(
                                            preview,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (d.tags.isNotEmpty()) {
                                        Text(
                                            d.tags.take(3).joinToString("  ") { "#${it.name}" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Quick mini-composer for appending text to a pinned existing note (1:1 parity with Web). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickAppendTextDialog(
    target: NoteWithDetails,
    onAppend: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Append to ${CaptureAppend.targetLabel(target)}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.testTag("quick_append_text_dialog"),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (target.note.noteType == NoteType.CHECKLIST) {
                        "Each line will be added as a new unchecked item at the end of this checklist."
                    } else {
                        "Added neatly at the bottom of this note."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 3,
                    maxLines = 8,
                    placeholder = { Text("Type text to append…") },
                    modifier = Modifier.fillMaxWidth().testTag("quick_append_text_input"),
                )
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    onClick = { onAppend(text) },
                    enabled = text.isNotBlank(),
                    modifier = Modifier.testTag("quick_append_text_submit"),
                ) { Text("Append") }
            }
        },
    )
}

/** Quick mini-composer for appending checklist items to a pinned existing note (1:1 parity with Web). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickAppendChecklistDialog(
    target: NoteWithDetails,
    onAppend: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var raw by remember { mutableStateOf("") }
    val items = remember(raw) { CaptureAppend.parseAppendLines(raw) }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add items to ${CaptureAppend.targetLabel(target)}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.testTag("quick_append_checklist_dialog"),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (target.note.noteType == NoteType.CHECKLIST) {
                        "Type one item per line — added to the end of this checklist."
                    } else {
                        "Type one item per line — added neatly as - [ ] tasks at the end of this note."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    minLines = 3,
                    maxLines = 8,
                    placeholder = { Text("Milk\nEggs\nBread") },
                    modifier = Modifier.fillMaxWidth().testTag("quick_append_checklist_input"),
                )
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Button(
                    onClick = { onAppend(items) },
                    enabled = items.isNotEmpty(),
                    modifier = Modifier.testTag("quick_append_checklist_submit"),
                ) {
                    Text(if (items.size == 1) "Add 1 item" else "Add ${items.size} items")
                }
            }
        },
    )
}
