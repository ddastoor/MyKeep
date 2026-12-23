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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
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
    var busy by remember { mutableStateOf(false) }
    var useTitle by remember { mutableStateOf(true) }
    var compareMode by remember { mutableStateOf(false) }
    var lastRestructureStyle by remember { mutableStateOf(AiPreset.RESTRUCTURE_STYLE_LABELS.first()) }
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
        compareMode = false
        if (p.input != AiPreset.Input.NONE && given.isBlank()) return
        val cfg = keys.config() ?: return
        if (p == AiPreset.RESTRUCTURE) lastRestructureStyle = given
        busy = true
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
                busy = false
                job = null
            }
        }
    }

    fun runRestructureRestore(draft: PresetResult, missing: List<String>) {
        val cfg = keys.config() ?: return
        error = null
        busy = true
        job = scope.launch {
            try {
                result = AiPresets.runRestructureFix(
                    cfg = cfg,
                    originalNoteText = AiPresets.noteForPrompt(note, noteTags, selected),
                    draft = draft,
                    missingItems = missing,
                    style = lastRestructureStyle,
                    allTags = allTags,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                busy = false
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
                    r == null && preset == AiPreset.RESTRUCTURE -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth().testTag("ai_restructure_panel"),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(8.dp))
                                    Text("Restructure note (lossless)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    TextButton(
                                        onClick = { job?.cancel(); preset = null; input = ""; error = null },
                                        modifier = Modifier.testTag("ai_restructure_back"),
                                    ) { Text("Back") }
                                }
                                Text(
                                    "Reorganises cleanly into headings, bullets or tables while preserving every link, number, date, code and checked item.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = {
                                        val auto = AiPreset.RESTRUCTURE_STYLE_LABELS.first()
                                        input = auto
                                        run(AiPreset.RESTRUCTURE, auto)
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth().testTag("ai_restructure_auto"),
                                ) {
                                    Text("Restructure automatically (best fit)")
                                }
                                Text("Or pick a structure style:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    AiPreset.RESTRUCTURE_STYLE_LABELS.drop(1).forEachIndexed { idx, styleLabel ->
                                        AssistChip(
                                            onClick = { input = styleLabel; run(AiPreset.RESTRUCTURE, styleLabel) },
                                            enabled = !busy,
                                            label = { Text(styleLabel) },
                                            modifier = Modifier.testTag("ai_restructure_style_${idx + 1}"),
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = input,
                                    onValueChange = { input = it },
                                    label = { Text("Optional focus, e.g. Group by city") },
                                    singleLine = true,
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth().testTag("ai_preset_input"),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = { run(AiPreset.RESTRUCTURE, input.ifBlank { AiPreset.RESTRUCTURE_STYLE_LABELS.first() }) },
                                        enabled = input.isNotBlank() && !busy,
                                        modifier = Modifier.testTag("ai_preset_run"),
                                    ) { Text("Restructure") }
                                }
                            }
                        }
                        if (busy) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Restructuring without losing details…", modifier = Modifier.weight(1f))
                                TextButton(onClick = { job?.cancel() }) { Text("Stop") }
                            }
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("ai_note_error")) }
                    }
                    r == null -> {
                        if (selected == null && onDeepInsights != null && !details.note.isPrivate && !details.note.isTrashed) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !busy) {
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
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !busy) {
                                    preset = AiPreset.RESTRUCTURE
                                    input = ""
                                    error = null
                                }
                                .testTag("ai_sheet_restructure"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.FormatListBulleted,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(top = 2.dp).size(18.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Restructure note",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        "Reorganise cleanly into sections or tables without losing any details",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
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
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy) { run(p) }.testTag("ai_preset_${p.name.lowercase()}"),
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
                                    choices.forEach { l -> AssistChip(onClick = { input = l; run(chosen, l) }, enabled = !busy, label = { Text(l) }) }
                                }
                            }
                            if (chosen == AiPreset.CUSTOM && keyState.savedPrompts.isNotEmpty()) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    keyState.savedPrompts.forEach { p -> AssistChip(onClick = { input = p }, label = { Text(p, maxLines = 1) }) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { run(chosen) }, enabled = input.isNotBlank() && !busy, modifier = Modifier.testTag("ai_preset_run")) { Text("Go") }
                                if (chosen.input == AiPreset.Input.PROMPT) TextButton(onClick = { keys.savePrompt(input) }, enabled = input.isNotBlank()) { Text("Save prompt") }
                            }
                        }
                        if (busy) {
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
                        val audit = remember(preset, r, body, details.checklistItems, selected) {
                            if (preset == AiPreset.RESTRUCTURE) {
                                AiPresets.auditRestructurePreservation(
                                    originalBody = selected ?: body,
                                    originalChecklist = if (selected != null) emptyList() else details.sortedChecklist.map { it.text to it.isChecked },
                                    result = r,
                                )
                            } else null
                        }
                        if (audit != null) {
                            if (audit.passed) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.fillMaxWidth().testTag("ai_restructure_audit_ok"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                                        Text(
                                            "Verified: all links, numbers, dates & details preserved",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                    modifier = Modifier.fillMaxWidth().testTag("ai_restructure_audit_warn"),
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                                            Text(
                                                "Some details may have been dropped (${audit.missingItems.size})",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                        audit.missingItems.take(8).forEach { m ->
                                            Text("• $m", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                        }
                                        if (audit.missingItems.size > 8) {
                                            Text("…and ${audit.missingItems.size - 8} more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                        }
                                        FilledTonalButton(
                                            onClick = { runRestructureRestore(r, audit.missingItems) },
                                            enabled = !busy,
                                            modifier = Modifier.testTag("ai_restructure_fix"),
                                        ) {
                                            Text(if (busy) "Restoring…" else "Restore missing details")
                                        }
                                    }
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = !compareMode,
                                    onClick = { compareMode = false },
                                    label = { Text("Preview") },
                                    modifier = Modifier.testTag("ai_restructure_preview_tab"),
                                )
                                FilterChip(
                                    selected = compareMode,
                                    onClick = { compareMode = true },
                                    label = { Text("Compare before / after") },
                                    modifier = Modifier.testTag("ai_restructure_compare_tab"),
                                )
                            }
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("ai_note_error")) }
                        r.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        r.title?.let { t ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = useTitle, onCheckedChange = { useTitle = it })
                                Text("Title: $t", style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        if (r.text != null || r.items != null) {
                            if (compareMode && preset == AiPreset.RESTRUCTURE) {
                                val origPreview = remember(selected, body, details.checklistItems) {
                                    selected ?: buildList {
                                        if (body.isNotBlank()) add(body)
                                        details.sortedChecklist.forEach { add("${if (it.isChecked) "☑" else "☐"} ${it.text}") }
                                    }.joinToString("\n")
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().testTag("ai_restructure_compare_view")) {
                                    Text("Before (current)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp)) {
                                        Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                                            Text(origPreview.ifBlank { "(empty)" }, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    Text("After (restructured)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp).testTag("ai_note_result")) {
                                        Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                                            r.text?.let { Text(simpleMarkdown(it)) }
                                            r.items?.forEach { raw ->
                                                val (txt, done) = AiPresets.parseChecklistLine(raw)
                                                Text("${if (done) "☑" else "☐"} $txt")
                                            }
                                        }
                                    }
                                }
                            } else {
                                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("ai_note_result")) {
                                    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                                        r.text?.let { Text(simpleMarkdown(it)) }
                                        r.items?.forEach { raw ->
                                            val (txt, done) = AiPresets.parseChecklistLine(raw)
                                            Text("${if (done) "☑" else "☐"} $txt")
                                        }
                                    }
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
