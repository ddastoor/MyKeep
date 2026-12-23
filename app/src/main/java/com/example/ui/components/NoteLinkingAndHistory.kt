package com.example.ui.components

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteVersionEntity
import com.example.data.local.NoteWithDetails
import com.example.domain.NoteLinks
import com.example.domain.SmartDateParser
import com.example.domain.VersionDiff
import com.example.ui.theme.EditorialMonoFont
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Holds a [TextFieldValue] for a plain-String draft so the cursor position is known, while
 * staying in step when the draft changes from outside (undo, restore, focus mode).
 */
@Composable
fun rememberSyncedFieldValue(text: String): androidx.compose.runtime.MutableState<TextFieldValue> {
    val state = remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (state.value.text != text) {
        val cursor = state.value.selection.end.coerceAtMost(text.length)
        state.value = TextFieldValue(text, TextRange(cursor))
    }
    return state
}

/**
 * Note body editor that suggests notes to link when the user types `[[`.
 */
@Composable
fun LinkingBodyField(
    value: String,
    onValueChange: (String) -> Unit,
    allNotes: List<NoteWithDetails>,
    currentNoteId: String,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    minLines: Int = 8,
    fieldTestTag: String = "note_body_input",
    placeholder: @Composable (() -> Unit)? = null,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    /** Templates offered by the "/template" slash command, as name to text. */
    slashTemplates: List<Pair<String, String>> = emptyList(),
    /** Reusable text snippets offered by the "/snippet" slash command. */
    slashSnippets: List<com.example.domain.KnowledgeTools.TextSnippet> = emptyList(),
    /** Saves a newly created snippet from the "/snippet" dialog. */
    onSaveSnippet: ((com.example.domain.KnowledgeTools.TextSnippet) -> Unit)? = null,
    /** Told where the selection is, e.g. so ✨ AI can work on just the selected text. */
    onSelectionChange: ((TextRange) -> Unit)? = null,
    /** Title of the current note, so self-links are prevented in `[[` autocomplete. */
    currentNoteTitle: String = "",
    /** Checklist item texts in the same note, so notes linked there aren't offered again. */
    checklistTexts: List<String> = emptyList(),
    /** Optional visual transformation (e.g., in-note find highlights). */
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    var field by rememberSyncedFieldValue(value)
    if (onSelectionChange != null) {
        androidx.compose.runtime.LaunchedEffect(field.selection) { onSelectionChange(field.selection) }
    }
    // Slash commands: "/" at the start of a line or after a space opens the insert menu.
    val slashQuery = remember(field) {
        if (field.selection.collapsed) com.example.domain.CaptureTools.slashQuery(field.text, field.selection.end) else null
    }
    var templateInsertAt by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    var snippetInsertAt by remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    fun runSlash(cmd: com.example.domain.CaptureTools.SlashCommand) {
        val q = slashQuery ?: return
        val r = com.example.domain.CaptureTools.applySlash(cmd.id, field.text, q.start, field.selection.end)
        field = TextFieldValue(r.text, TextRange(r.cursor))
        onValueChange(r.text)
        if (r.needsTemplate) templateInsertAt = r.cursor
        if (r.needsSnippet) snippetInsertAt = r.cursor
    }
    val linkQuery = remember(field) {
        if (field.selection.collapsed) NoteLinks.activeLinkQuery(field.text, field.selection.end) else null
    }
    val linkedTitles = remember(field.text, checklistTexts) {
        NoteLinks.linkedTitleKeys(field.text, checklistTexts)
    }
    val excludedTitles = remember(linkedTitles, currentNoteTitle) {
        val selfKey = NoteLinks.normalize(currentNoteTitle)
        if (selfKey.isEmpty()) linkedTitles else linkedTitles + selfKey
    }
    val suggestions = remember(linkQuery, allNotes, excludedTitles) {
        linkQuery?.let { NoteLinks.suggestions(it.query, allNotes, excludeNoteId = currentNoteId, excludeTitles = excludedTitles) }.orEmpty()
    }

    fun complete(title: String) {
        val q = linkQuery ?: return
        if (NoteLinks.alreadyLinked(field.text, checklistTexts, title, currentNoteTitle)) return
        val completion = NoteLinks.complete(field.text, field.selection.end, q, title)
        field = TextFieldValue(completion.text, TextRange(completion.cursor))
        onValueChange(completion.text)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = field,
            onValueChange = { newValue ->
                val textChanged = newValue.text != field.text
                field = newValue
                if (textChanged) onValueChange(newValue.text)
            },
            visualTransformation = visualTransformation,
            label = label,
            placeholder = placeholder,
            minLines = minLines,
            textStyle = textStyle,
            colors = colors,
            keyboardOptions = keyboardOptions,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(fieldTestTag),
        )
        if (linkQuery != null) {
            LinkSuggestionPanel(
                query = linkQuery.query,
                suggestions = suggestions,
                linkedTitles = linkedTitles,
                currentNoteTitle = currentNoteTitle,
                onPick = ::complete,
            )
        } else if (slashQuery != null) {
            SlashCommandPanel(query = slashQuery.query, onPick = ::runSlash)
        }
    }
    templateInsertAt?.let { at ->
        SlashTemplateDialog(
            templates = slashTemplates,
            onPick = { block ->
                val pos = at.coerceIn(0, field.text.length)
                val text = field.text.substring(0, pos) + block + field.text.substring(pos)
                field = TextFieldValue(text, TextRange(pos + block.length))
                onValueChange(text)
                templateInsertAt = null
            },
            onDismiss = { templateInsertAt = null },
        )
    }
    snippetInsertAt?.let { at ->
        SlashSnippetDialog(
            snippets = slashSnippets,
            onPick = { snippet ->
                val pos = at.coerceIn(0, field.text.length)
                val text = field.text.substring(0, pos) + snippet.body + field.text.substring(pos)
                field = TextFieldValue(text, TextRange(pos + snippet.body.length))
                onValueChange(text)
                snippetInsertAt = null
            },
            onSaveNew = onSaveSnippet,
            onDismiss = { snippetInsertAt = null },
        )
    }
}

@Composable
private fun LinkSuggestionPanel(
    query: String,
    suggestions: List<NoteWithDetails>,
    linkedTitles: Set<String> = emptySet(),
    currentNoteTitle: String = "",
    onPick: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("link_suggestions"),
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            Text(
                text = "Link to a note",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
            suggestions.forEachIndexed { idx, note ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(note.note.title) }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("link_suggestion_$idx"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(note.note.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val trimmed = query.trim()
            val normTrimmed = NoteLinks.normalize(trimmed)
            val exact = suggestions.any { NoteLinks.normalize(it.note.title) == normTrimmed }
            val isSelf = trimmed.isNotEmpty() && currentNoteTitle.isNotBlank() && normTrimmed == NoteLinks.normalize(currentNoteTitle)
            val isDuplicate = trimmed.isNotEmpty() && normTrimmed in linkedTitles
            if (isSelf) {
                Text(
                    text = "This is the current note",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).testTag("link_already_linked"),
                )
            } else if (isDuplicate) {
                Text(
                    text = "Already linked to “$trimmed”",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp).testTag("link_already_linked"),
                )
            } else if (trimmed.isNotEmpty() && !exact) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(trimmed) }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("link_suggestion_new"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Link “$trimmed” (creates the note when you open the link)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (suggestions.isEmpty()) {
                Text(
                    text = "Type a note title",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * Links written in this note and notes that link back to it, shown under the note.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoteConnectionsSection(
    outgoing: List<NoteLinks.OutgoingLink>,
    backlinks: List<NoteWithDetails>,
    onOpenNote: (String) -> Unit,
    onCreateLinkedNote: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPeekNote: ((NoteWithDetails) -> Unit)? = null,
) {
    if (outgoing.isEmpty() && backlinks.isEmpty()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("note_connections"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (outgoing.isNotEmpty()) {
            Text("LINKS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                outgoing.forEach { link ->
                    val target = link.note
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AssistChip(
                            onClick = { if (target != null) onOpenNote(target.note.id) else onCreateLinkedNote(link.target) },
                            label = {
                                Text(
                                    if (target != null) target.note.title else "${link.target} (new)",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (target != null) Icons.Default.Link else Icons.AutoMirrored.Filled.NoteAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("outgoing_link_${link.target}"),
                        )
                        if (target != null && onPeekNote != null) {
                            IconButton(
                                onClick = { onPeekNote(target) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("peek_outgoing_${link.target}"),
                            ) {
                                Icon(
                                    Icons.Default.Visibility,
                                    contentDescription = "Quick peek ${target.note.title}",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (backlinks.isNotEmpty()) {
            Text(
                "LINKED FROM ${backlinks.size} NOTE${if (backlinks.size == 1) "" else "S"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            backlinks.forEach { other ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenNote(other.note.id) }
                        .testTag("backlink_${other.note.title}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.CallReceived,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(other.note.title.ifBlank { "Untitled note" }, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val context = backlinkContext(other)
                            if (context.isNotBlank()) {
                                Text(
                                    context,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (onPeekNote != null) {
                            IconButton(
                                onClick = { onPeekNote(other) },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("peek_backlink_${other.note.title}"),
                            ) {
                                Icon(
                                    Icons.Default.Visibility,
                                    contentDescription = "Quick peek ${other.note.title.ifBlank { "Untitled note" }}",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The line around the first link in [note], so a backlink shows why it links here. */
private fun backlinkContext(note: NoteWithDetails): String =
    NoteLinks.linkableText(note).lines().firstOrNull { it.contains("[[") }?.trim()?.take(140).orEmpty()

/**
 * Offers to set a reminder for a date found in the note, such as "tomorrow 6pm".
 */
@Composable
fun SmartDateSuggestionCard(
    match: SmartDateParser.Match,
    onSetReminder: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = remember(match.triggerAtMillis) { formatReminder(match.triggerAtMillis) }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_date_suggestion"),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Alarm, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Remind me $label?",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    "From “${match.phrase}”",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onSetReminder, modifier = Modifier.testTag("smart_date_set")) { Text("Set") }
            IconButton(onClick = onDismiss, modifier = Modifier.testTag("smart_date_dismiss")) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss reminder suggestion", modifier = Modifier.size(18.dp))
            }
        }
    }
}

fun formatReminder(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
    val day = com.example.domain.Timeline.startOfDay(millis)
    val today = com.example.domain.Timeline.startOfDay(nowMillis)
    val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))
    return when (com.example.domain.Timeline.daysBetween(today, day)) {
        0 -> "today at $time"
        1 -> "tomorrow at $time"
        in 2..6 -> SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(millis)) + " at $time"
        else -> SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(millis)) + " at $time"
    }
}

/**
 * Version history with a per-version summary of what changed against the note as it is now,
 * a side-by-side style preview, and restore.
 */
@Composable
fun VersionHistoryDialog(
    versions: List<NoteVersionEntity>,
    currentTitle: String,
    currentText: String,
    versionText: (NoteVersionEntity) -> String,
    onRestore: (NoteVersionEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var previewing by remember { mutableStateOf<NoteVersionEntity?>(null) }
    val preview = previewing
    if (preview != null) {
        VersionPreviewDialog(
            version = preview,
            currentTitle = currentTitle,
            currentText = currentText,
            versionText = versionText(preview),
            onRestore = {
                previewing = null
                onRestore(preview)
            },
            onBack = { previewing = null },
        )
        return
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Version history") },
        text = {
            if (versions.isEmpty()) {
                Text("No saved versions yet. A version is saved each time you finish editing.")
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    versions.forEachIndexed { idx, ver ->
                        val ts = remember(ver.savedAt) {
                            SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(ver.savedAt))
                        }
                        val summary = remember(ver.id, currentText) {
                            VersionDiff.summarize(VersionDiff.diffLines(versionText(ver), currentText))
                        }
                        val sameAsNow = summary.isUnchanged && ver.titleSnapshot == currentTitle
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "$ts • ${ver.changeLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = ver.titleSnapshot.ifBlank { "(Untitled)" },
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = when {
                                        sameAsNow -> "Same as now"
                                        summary.isUnchanged -> "Only the title differs"
                                        else -> "Restoring brings back ${summary.removed} line(s) and removes ${summary.added}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(modifier = Modifier.align(Alignment.End)) {
                                    TextButton(
                                        onClick = { previewing = ver },
                                        modifier = Modifier.testTag("preview_version_$idx"),
                                    ) { Text("Compare") }
                                    TextButton(
                                        onClick = { onRestore(ver) },
                                        enabled = !sameAsNow,
                                        modifier = Modifier.testTag("restore_version_$idx"),
                                    ) { Text("Restore") }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun VersionPreviewDialog(
    version: NoteVersionEntity,
    currentTitle: String,
    currentText: String,
    versionText: String,
    onRestore: () -> Unit,
    onBack: () -> Unit,
) {
    val lines = remember(version.id, currentText) { VersionDiff.diffLines(currentText, versionText) }
    val ts = remember(version.savedAt) {
        SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault()).format(Date(version.savedAt))
    }
    MyKeepModalDialog(
        onDismissRequest = onBack,
        title = { Text("Version from $ts") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("version_diff"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    "Green lines come back if you restore. Struck-through lines go away.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(6.dp))
                if (version.titleSnapshot != currentTitle) {
                    DiffLine(VersionDiff.Line(VersionDiff.Kind.REMOVED, "Title: $currentTitle"))
                    DiffLine(VersionDiff.Line(VersionDiff.Kind.ADDED, "Title: ${version.titleSnapshot}"))
                }
                if (lines.none { it.kind != VersionDiff.Kind.SAME } && version.titleSnapshot == currentTitle) {
                    Text("This version is the same as the note now.", style = MaterialTheme.typography.bodyMedium)
                }
                lines.forEach { DiffLine(it) }
            }
        },
        confirmButton = { TextButton(onClick = onRestore, modifier = Modifier.testTag("confirm_restore_version")) { Text("Restore this version") } },
        dismissButton = { TextButton(onClick = onBack) { Text("Back") } },
    )
}

@Composable
private fun DiffLine(line: VersionDiff.Line) {
    val (bg, prefix, decoration) = when (line.kind) {
        VersionDiff.Kind.ADDED -> Triple(MaterialTheme.colorScheme.primaryContainer, "+ ", TextDecoration.None)
        VersionDiff.Kind.REMOVED -> Triple(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f), "− ", TextDecoration.LineThrough)
        VersionDiff.Kind.SAME -> Triple(androidx.compose.ui.graphics.Color.Transparent, "  ", TextDecoration.None)
    }
    Text(
        text = prefix + line.text.ifEmpty { " " },
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = EditorialMonoFont, textDecoration = decoration),
        color = if (line.kind == VersionDiff.Kind.SAME) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
