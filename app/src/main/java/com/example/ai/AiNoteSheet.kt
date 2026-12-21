package com.example.ai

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.AttachmentType
import com.example.data.local.NoteWithDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What ✨ wants to change in the note; the note screen applies it as one version, "Before AI" kept first. */
data class AiNoteEdit(
    val title: String?,
    val body: String?,
    /** New checklist entries; with [keepItems] they go after the existing ones. */
    val items: List<String>?,
    val keepItems: Boolean,
    /** When a text note becomes a checklist on Replace, its text is cleared. */
    val clearBody: Boolean,
    val tagPaths: List<String>,
    val label: String,
)

/**
 * ✨ in a note: one-tap AI actions (write, organise, create, share and photo presets, grouped) or
 * your own prompt, on the whole note or the selected text. The
 * answer is shown first; nothing changes until you pick Replace, Insert below or New note.
 * Same dialog on the web (AiNoteDialog.tsx).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiNoteSheet(
    keys: AiKeyStore,
    details: NoteWithDetails,
    /** The note's text as it is in the editor right now. */
    body: String,
    /** Selected range of [body], when the user selected some before tapping ✨. */
    selection: IntRange?,
    allTags: List<String>,
    noteTags: List<String>,
    onApply: (AiNoteEdit) -> Unit,
    onSetReminder: (Long) -> Unit,
    onNewNote: (title: String, body: String, items: List<String>) -> Unit,
    /** Each found date as its own note with a reminder (bills, medicines, services), so several can ring. */
    onReminderNotes: (List<Pair<String, Long>>) -> Unit,
    onAskAssistant: () -> Unit,
    onDeepInsights: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val keyState by keys.state.collectAsState()
    val scope = rememberCoroutineScope()
    var preset by remember { mutableStateOf<AiPreset?>(null) }
    var input by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<PresetResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var useTitle by remember { mutableStateOf(true) }
    val selected = selection?.let { body.substring(it.first, it.last + 1) }
    val images = details.attachments.filter { it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING }
    val presets = AiPreset.entries.filter {
        (!it.usesImages || (images.isNotEmpty() && selected == null)) &&
            !(selected != null && (it == AiPreset.TITLE_TAGS || it == AiPreset.DATES || it == AiPreset.TRIP || it == AiPreset.MINUTES || it in AiPreset.DATE_HELPERS))
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val note = details.copy(note = details.note.copy(body = body))

    fun run(p: AiPreset, given: String = input) {
        preset = p
        result = null
        error = null
        if (p.input != AiPreset.Input.NONE && given.isBlank()) return
        val cfg = keys.config() ?: return
        job = scope.launch {
            try {
                val imgs = if (p.usesImages || (p.photosToo && selected == null)) withContext(Dispatchers.IO) { images.take(6).mapNotNull { AiImages.fromFile(it.localPath) } } else emptyList()
                result = AiPresets.run(cfg, p, given, AiPresets.noteForPrompt(note, noteTags, selected), allTags, imgs)
                useTitle = p in setOf(AiPreset.TITLE_TAGS, AiPreset.IMAGES, AiPreset.PHOTO_NOTE, AiPreset.HANDWRITING, AiPreset.TEMPLATE, AiPreset.RECIPE) || (p == AiPreset.TRANSLATE && selected == null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                job = null
            }
        }
    }
    val label = "AI: ${preset?.label ?: "edit"}"

    fun apply(replace: Boolean) {
        val r = result ?: return
        val title = r.title?.takeIf { useTitle }
        val edit = when {
            selected != null && selection != null -> {
                val text = r.asText()
                val newBody = if (replace) body.substring(0, selection.first) + text + body.substring(selection.last + 1)
                else body.substring(0, selection.last + 1) + "\n\n" + text + body.substring(selection.last + 1)
                AiNoteEdit(title, newBody, null, false, false, r.tags.orEmpty(), label)
            }
            r.items != null -> AiNoteEdit(title, null, r.items, keepItems = !replace, clearBody = replace && details.note.noteType != com.example.data.local.NoteType.CHECKLIST, r.tags.orEmpty(), label)
            r.text != null -> AiNoteEdit(title, if (replace) r.text else body.trimEnd() + (if (body.isNotBlank()) "\n\n" else "") + r.text, null, false, false, r.tags.orEmpty(), label)
            else -> AiNoteEdit(title, null, null, false, false, r.tags.orEmpty(), label)
        }
        onApply(edit)
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = { job?.cancel(); onDismiss() },
        title = { Row(verticalAlignment = Alignment.CenterVertically) { Icon(AiIcon, null); Spacer(Modifier.size(8.dp)); Text(if (selected != null) "AI · selected text" else "AI") } },
        confirmButton = {
            val r = result
            if (r != null && r.hasEdit) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { result = null; preset = null }) { Text("Discard") }
                    OutlinedButton(onClick = {
                        onNewNote(r.title ?: details.note.title.takeIf { it.isNotBlank() }?.let { "$it (${preset?.label?.lowercase()})" }.orEmpty(), if (r.items != null) "" else r.asText(), r.items.orEmpty())
                        onDismiss()
                    }, modifier = Modifier.testTag("ai_apply_new")) { Text("New note") }
                    if (r.text != null || r.items != null) OutlinedButton(onClick = { apply(replace = false) }, modifier = Modifier.testTag("ai_apply_insert")) { Text("Insert below") }
                    Button(onClick = { apply(replace = true) }, modifier = Modifier.testTag("ai_apply_replace")) { Text(if (r.text != null || r.items != null) "Replace" else "Apply") }
                }
            } else if (r != null) {
                TextButton(onClick = { result = null; preset = null }) { Text("Back") }
            } else {
                TextButton(onClick = { job?.cancel(); onDismiss() }) { Text("Close") }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("ai_note_sheet"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val r = result
                when {
                    !keyState.unlocked -> AiUnlockCard(keys)
                    r == null -> {
                        if (selected == null && onDeepInsights != null && !details.note.isPrivate && !details.note.isTrashed) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = job == null) {
                                        onDismiss()
                                        onDeepInsights()
                                    }
                                    .testTag("ai_sheet_deep_insights"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        AiIcon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(top = 2.dp).size(18.dp),
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "Deeper insights",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                        Text(
                                            "Research this note on the web: facts, links, next steps and related notes",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                            }
                        }
                        presets.groupBy { it.group }.toSortedMap().forEach { (group, list) ->
                          Text(group.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                          list.forEach { p ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                // Outlined tiles on the sheet, like the web's; the chosen one fills in.
                                color = if (preset == p) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                                border = if (preset == p) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = job == null) { run(p) }.testTag("ai_preset_${p.name.lowercase()}"),
                            ) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(p.label, style = MaterialTheme.typography.titleSmall)
                                    Text(p.hint, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                          }
                        }
                        val chosen = preset
                        if (chosen != null && chosen.input != AiPreset.Input.NONE) {
                            OutlinedTextField(
                                value = input, onValueChange = { input = it },
                                label = {
                                    Text(
                                        when (chosen.input) {
                                            AiPreset.Input.LANGUAGE -> "Language, e.g. Hindi"
                                            AiPreset.Input.TONE -> "Tone, e.g. Professional"
                                            AiPreset.Input.TEMPLATE -> "Template, e.g. Meeting notes"
                                            AiPreset.Input.SCALE -> "e.g. for 6 people, or in grams"
                                            else -> if (chosen == AiPreset.ASK_PHOTO) "e.g. When does the warranty end?" else "What should the AI do?"
                                        },
                                    )
                                },
                                minLines = if (chosen.input == AiPreset.Input.PROMPT) 2 else 1,
                                modifier = Modifier.fillMaxWidth().testTag("ai_preset_input"),
                            )
                            val choices = AiPreset.choices(chosen.input)
                            if (choices.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    choices.forEach { l -> AssistChip(onClick = { input = l; run(chosen, l) }, enabled = job == null, label = { Text(l) }) }
                                }
                            }
                            if (chosen == AiPreset.CUSTOM && keyState.savedPrompts.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    keyState.savedPrompts.forEach { p -> AssistChip(onClick = { input = p }, label = { Text(p, maxLines = 1) }) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { run(chosen) }, enabled = input.isNotBlank() && job == null, modifier = Modifier.testTag("ai_preset_run")) { Text("Go") }
                                if (chosen.input == AiPreset.Input.PROMPT) TextButton(onClick = { keys.savePrompt(input) }, enabled = input.isNotBlank()) { Text("Save prompt") }
                            }
                        }
                        if (job != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Working…", modifier = Modifier.weight(1f))
                                TextButton(onClick = { job?.cancel() }) { Text("Stop") }
                            }
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("ai_note_error")) }
                        TextButton(onClick = { onDismiss(); onAskAssistant() }) { Text("Ask the assistant about this note") }
                    }
                    else -> {
                        r.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        r.title?.let { t ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = useTitle, onCheckedChange = { useTitle = it })
                                Text("Title: $t", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        if (r.text != null || r.items != null) {
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("ai_note_result")) {
                                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                                    r.text?.let { Text(simpleMarkdown(it)) }
                                    r.items?.forEach { Text("☐ $it") }
                                }
                            }
                        }
                        if ((preset == AiPreset.EMAIL || preset == AiPreset.MESSAGE) && r.text != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("ai_share_row")) {
                                if (preset == AiPreset.EMAIL) {
                                    FilledTonalButton(onClick = { AiShare.email(context, r.title ?: details.note.title, r.text) }, modifier = Modifier.testTag("ai_open_email")) { Text("Open in email") }
                                } else {
                                    FilledTonalButton(onClick = { AiShare.whatsApp(context, r.text) }, modifier = Modifier.testTag("ai_open_whatsapp")) { Text("Send on WhatsApp") }
                                }
                                TextButton(onClick = { AiShare.copy(context, if (preset == AiPreset.EMAIL && r.title != null) "${r.title}\n\n${r.text}" else r.text) }) { Text("Copy") }
                            }
                        }
                        r.tags?.let { Text("Tags: ${it.joinToString(", ")}") }
                        r.reminders?.let { list ->
                            Text("Dates found", style = MaterialTheme.typography.titleSmall)
                            list.forEach { (what, at) ->
                                val ms = AiTools.parseLocalTime(at)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(what.ifBlank { "Reminder" }, style = MaterialTheme.typography.bodyMedium)
                                        Text(ms?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: at, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (ms != null && ms > System.currentTimeMillis()) {
                                        FilledTonalButton(onClick = { onSetReminder(ms) }, modifier = Modifier.testTag("ai_set_reminder")) {
                                            Icon(Icons.Default.Alarm, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text("Set")
                                        }
                                    }
                                    if (ms != null) {
                                        IconButton(onClick = { AiShare.addToCalendar(context, what.ifBlank { "Reminder" }, ms, details.note.title) }, modifier = Modifier.testTag("ai_add_calendar")) {
                                            Icon(Icons.Default.Event, contentDescription = "Add to calendar")
                                        }
                                    }
                                }
                            }
                            val future = list.mapNotNull { (what, at) -> AiTools.parseLocalTime(at)?.takeIf { it > System.currentTimeMillis() }?.let { what.ifBlank { "Reminder" } to it } }
                            if (future.size > 1) {
                                FilledTonalButton(onClick = { onReminderNotes(future) }, modifier = Modifier.testTag("ai_reminder_notes")) {
                                    Icon(Icons.Default.Alarm, null, Modifier.size(18.dp)); Spacer(Modifier.size(4.dp)); Text("Add each as a reminder note")
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
