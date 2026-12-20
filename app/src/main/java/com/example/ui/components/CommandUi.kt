package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.AppCommand

fun commandGroupIcon(group: String): ImageVector = when (group) {
    "Create" -> Icons.Default.Add
    "Tools" -> Icons.Default.Build
    "Settings" -> Icons.Default.Settings
    "Help" -> Icons.Default.Info
    "Ask AI" -> Icons.Default.AutoAwesome
    else -> Icons.AutoMirrored.Filled.ArrowForward
}

/** One command: icon, title, its group and the keyboard shortcut, if it has one. */
@Composable
fun CommandRow(c: AppCommand, highlighted: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(if (highlighted) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp)
            .testTag("command_row_${c.id}"),
    ) {
        // A tinted icon tile and a "· command" pill set commands apart from notes.
        Surface(shape = RoundedCornerShape(8.dp), color = if (highlighted) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(28.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(commandGroupIcon(c.group), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Surface(shape = RoundedCornerShape(50), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), color = androidx.compose.ui.graphics.Color.Transparent) {
            Text(
                if (c.group == "Ask AI") "Ask AI" else "${c.group} · command",
                maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        c.shortcut?.let {
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Text(it, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}

/** The "Commands" section under the search bar. */
@Composable
fun CommandResults(commands: List<AppCommand>, highlighted: Int, onRun: (AppCommand) -> Unit, modifier: Modifier = Modifier) {
    if (commands.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 2.dp,
        modifier = modifier.fillMaxWidth().widthIn(max = 840.dp).testTag("search_commands"),
    ) {
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(6.dp)) {
            Text(
                "Commands",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp),
            )
            commands.forEachIndexed { i, c -> CommandRow(c, highlighted = i == highlighted, onClick = { onRun(c) }) }
        }
    }
}

private val SHORTCUTS = listOf(
    "Ctrl+K" to "Jump to a note (and find commands)",
    "Ctrl+Shift+A" to "Find a command (screens, actions, settings)",
    "Ctrl+J" to "AI assistant (or add an AI key)",
    "Ctrl+N" to "New note",
    "Ctrl+L" to "New checklist",
    "Ctrl+T" to "Today's daily note",
    "↑ ↓ Enter" to "Move through and run search bar results",
    "Meta+/" to "Android's list of app shortcuts",
)

/** The keyboard shortcuts, for a hardware keyboard (the web's "?" list). */
@Composable
fun KeyboardShortcutsDialog(onDismiss: () -> Unit) {
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Keyboard shortcuts") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("shortcuts_dialog")) {
                SHORTCUTS.forEach { (k, what) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(k, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(120.dp))
                        Text(what, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
