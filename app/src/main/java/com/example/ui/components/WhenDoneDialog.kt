package com.example.ui.components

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
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteEntity
import com.example.domain.WhenDone
import java.text.DateFormat
import java.util.Date

private const val DAY = 24 * 60 * 60 * 1000L

private enum class ExpiryChoice(val label: String, val days: Int) {
    NONE("No end date", 0), DAY("In 1 day", 1), WEEK("In 1 week", 7), MONTH("In 1 month", 30)
}

/**
 * Picks what happens when a note is done: keep it, archive it, or self-destruct (Trash after 24 h).
 * A note is done when the reminder's Done is tapped, the last checklist item is ticked, or the
 * optional end date passes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WhenDoneDialog(
    note: NoteEntity,
    onSave: (WhenDone.Choice, Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    var choice by remember { mutableStateOf(WhenDone.Choice.of(note.whenDone)) }
    // A saved end date stays selected until another option is picked.
    var expiry by remember { mutableStateOf<ExpiryChoice?>(if (note.expiresAt == null) ExpiryChoice.NONE else null) }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("When done") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Done means tapping Done on the reminder, ticking the last item, or reaching the end date.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WhenDone.Choice.entries.forEach { option ->
                        FilterChip(
                            selected = choice == option,
                            onClick = { choice = option },
                            label = { Text(option.label) },
                            modifier = Modifier.testTag("when_done_${option.name.lowercase()}"),
                        )
                    }
                }
                Text(
                    when (choice) {
                        WhenDone.Choice.KEEP -> "The note stays where it is."
                        WhenDone.Choice.ARCHIVE -> "The note moves to Archive."
                        WhenDone.Choice.SELF_DESTRUCT ->
                            "The note moves to Trash 24 hours later, unless you tap Keep. You can still restore it from Trash. " +
                                "Pinned, locked and password-protected notes ask first."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (choice != WhenDone.Choice.KEEP) {
                    Text("End date", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        note.expiresAt?.let { saved ->
                            FilterChip(
                                selected = expiry == null,
                                onClick = { expiry = null },
                                label = { Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(saved))) },
                            )
                        }
                        ExpiryChoice.entries.forEach { option ->
                            FilterChip(
                                selected = expiry == option,
                                onClick = { expiry = option },
                                label = { Text(option.label) },
                                modifier = Modifier.testTag("when_done_expiry_${option.name.lowercase()}"),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val expiresAt = when (val e = expiry) {
                        null -> note.expiresAt
                        ExpiryChoice.NONE -> null
                        else -> System.currentTimeMillis() + e.days * DAY
                    }
                    onSave(choice, expiresAt)
                },
                modifier = Modifier.testTag("when_done_save_button"),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Banner on a self-destructing note: how long is left, with Keep. */
@Composable
fun SelfDestructBanner(destructAt: Long, onKeep: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().testTag("self_destruct_banner"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Icon(
                Icons.Default.HourglassBottom,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                "${WhenDone.countdownLabel(destructAt, System.currentTimeMillis())}. It moves to Trash.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onKeep, modifier = Modifier.testTag("self_destruct_keep_button")) { Text("Keep") }
        }
    }
}
