package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * Asks for the merged note's title (pre-filled) and whether to keep the original notes or move
 * them to Trash. The merge itself can be undone from the snackbar.
 */
@Composable
fun MergeNotesDialog(
    noteCount: Int,
    defaultTitle: String,
    onMerge: (title: String, keepOriginals: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf(defaultTitle) }
    var keepOriginals by remember { mutableStateOf(false) }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge $noteCount notes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "One new note gets their text, checklist items, pictures, recordings and tags, oldest first.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title of the merged note") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("merge_title_input"),
                )
                listOf(false to "Move the originals to Trash", true to "Keep the originals").forEach { (keep, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = keepOriginals == keep, role = Role.RadioButton, onClick = { keepOriginals = keep })
                            .testTag(if (keep) "merge_keep_originals" else "merge_trash_originals"),
                    ) {
                        RadioButton(selected = keepOriginals == keep, onClick = null)
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onMerge(title.trim().ifEmpty { defaultTitle }, keepOriginals) },
                modifier = Modifier.testTag("merge_confirm_button"),
            ) { Text("Merge") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
