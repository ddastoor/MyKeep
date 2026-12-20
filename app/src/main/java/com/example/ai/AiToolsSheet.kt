package com.example.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteWithDetails
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The assistant's AI tools: one-tap jobs across all notes (weekly digest, plan my day, memory lane,
 * goals, tidy-up, auto-titles, auto-colour, smart search, expenses, grocery list, trip plan,
 * contacts). The answer is shown first; a note is saved only on Save, and each suggestion only
 * when approved (Undo puts approved ones back). Same dialog on the web (AiToolsDialog.tsx).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiToolsSheet(
    keys: AiKeyStore,
    controller: AiAssistantController,
    notes: List<NoteWithDetails>,
    onOpenNote: (String) -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val keyState by keys.state.collectAsState()
    val scope = rememberCoroutineScope()
    var tool by remember { mutableStateOf<AiWorkflow?>(null) }
    var input by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    var result by remember { mutableStateOf<WorkflowResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val decided = remember { mutableStateMapOf<Int, String>() }
    var fx by remember { mutableStateOf(TurnEffects()) }
    var undone by remember { mutableStateOf(false) }
    val byId = remember(notes) { notes.associateBy { it.note.id } }
    fun titleOf(id: String) = byId[id]?.let { AiTools.title(it) } ?: "Untitled"

    fun run(w: AiWorkflow, text: String = "", ids: List<String> = emptyList()) {
        val cfg = keys.config() ?: return
        result = null
        error = null
        job = scope.launch {
            try {
                result = AiWorkflows.run(cfg, w, controller.notesPort.notes(), controller.notesPort.tags(), input = text, picked = ids)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                job = null
            }
        }
    }
    fun choose(w: AiWorkflow) {
        tool = w; result = null; error = null; decided.clear(); fx = TurnEffects(); undone = false; input = ""; filter = ""
        picked.clear()
        when {
            w.pick -> picked.addAll(AiWorkflows.candidates(w, notes).filter { AiWorkflows.preselected(w, it) }.take(6).map { it.note.id })
            w.input != null -> Unit
            else -> run(w)
        }
    }
    fun back() { job?.cancel(); tool = null; result = null; error = null }
    fun save(locked: Boolean) {
        val w = tool ?: return
        val r = result ?: return
        scope.launch {
            val (id, inVault) = controller.saveWorkflowNote(w, r, locked)
            onMessage(if (locked && !inVault) "Saved. Set up the Private Vault to lock it." else if (inVault) "Saved in the Private Vault" else "Saved as a new note")
            onDismiss()
            onOpenNote(id)
        }
    }
    fun approve(i: Int, s: Suggestion) {
        scope.launch { decided[i] = AiWorkflows.apply(s, controller.notesPort, fx) ?: "done" }
    }

    AlertDialog(
        onDismissRequest = { job?.cancel(); onDismiss() },
        title = { Text(tool?.label ?: "AI tools") },
        confirmButton = {
            val w = tool
            val r = result
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (w == null) TextButton(onClick = onDismiss) { Text("Close") } else TextButton(onClick = { back() }) { Text("Back") }
                if (w != null && r != null && w.output == AiWorkflow.Output.NOTE && (r.text != null || r.items != null)) {
                    if (w == AiWorkflow.CONTACTS) {
                        OutlinedButton(onClick = { save(false) }, modifier = Modifier.testTag("ai_tool_save_plain")) { Text("Save unlocked") }
                        Button(onClick = { save(true) }, modifier = Modifier.testTag("ai_tool_save")) { Text("Save as locked note") }
                    } else {
                        Button(onClick = { save(false) }, modifier = Modifier.testTag("ai_tool_save")) { Text("Save as note") }
                    }
                }
                val sugg = r?.suggestions
                if (w?.output == AiWorkflow.Output.SUGGESTIONS && sugg != null) {
                    Button(
                        enabled = sugg.indices.any { it !in decided },
                        onClick = { scope.launch { sugg.forEachIndexed { i, s -> if (i !in decided) decided[i] = AiWorkflows.apply(s, controller.notesPort, fx) ?: "done" } } },
                        modifier = Modifier.testTag("ai_tool_approve_all"),
                    ) { Text("Approve all") }
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("ai_tools_sheet"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val w = tool
                val r = result
                when {
                    !keyState.unlocked -> AiUnlockCard(keys)
                    w == null -> {
                        Text("Jobs that look across all your notes. Locked notes are never sent. Nothing changes until you save or approve.", style = MaterialTheme.typography.bodyMedium)
                        AiWorkflow.Group.entries.forEach { g ->
                            Text(g.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
                            AiWorkflow.entries.filter { it.group == g }.forEach { x ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth().clickable { choose(x) }.testTag("ai_tool_${x.id}"),
                                ) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                        Text(x.label, style = MaterialTheme.typography.titleSmall)
                                        Text(x.hint, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Make a weekly digest note by itself every Sunday (when the AI key is unlocked)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Switch(checked = keyState.weeklyDigest, onCheckedChange = { keys.setWeeklyDigest(it) }, modifier = Modifier.testTag("ai_weekly_digest"))
                        }
                    }
                    else -> {
                        if (r == null && w.input != null) {
                            OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text(w.input) }, placeholder = { Text(w.hint.replace("\"", "")) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("ai_tool_input"))
                            Button(onClick = { run(w, input) }, enabled = input.isNotBlank() && job == null, modifier = Modifier.testTag("ai_tool_run")) { Text("Search") }
                        }
                        if (r == null && w.pick && job == null) {
                            Text("${if (w == AiWorkflow.GROCERY) "Pick the recipes to cook." else "Pick the notes about this trip."} ${picked.size} picked.")
                            OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("Filter notes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            val shown = AiWorkflows.candidates(w, notes).filter { filter.isBlank() || "${it.note.title}\n${it.note.body}".contains(filter.trim(), ignoreCase = true) }.take(60)
                            Column(Modifier.testTag("ai_tool_picks")) {
                                shown.forEach { d ->
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                                        if (d.note.id in picked) picked.remove(d.note.id) else picked.add(d.note.id)
                                    }) {
                                        Checkbox(checked = d.note.id in picked, onCheckedChange = { on -> if (on) picked.add(d.note.id) else picked.remove(d.note.id) })
                                        Text(AiTools.title(d), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (shown.isEmpty()) Text("No notes match.", style = MaterialTheme.typography.bodySmall)
                            }
                            Button(onClick = { run(w, ids = picked.toList()) }, enabled = picked.isNotEmpty(), modifier = Modifier.testTag("ai_tool_run")) {
                                Text(if (w == AiWorkflow.GROCERY) "Make the list" else "Plan the trip")
                            }
                        }
                        if (job != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("ai_tool_busy")) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Reading your notes…", modifier = Modifier.weight(1f))
                                TextButton(onClick = { job?.cancel() }) { Text("Stop") }
                            }
                        }
                        error?.let { Text(it, color = if (it.contains("Try again") || it.contains("key")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("ai_tool_error")) }
                        if (r != null) Column(Modifier.testTag("ai_tool_result"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            r.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            when (w.output) {
                                AiWorkflow.Output.NOTE -> {
                                    r.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                                    if (r.text != null || r.items != null) {
                                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                                            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                                                r.text?.let { Text(simpleMarkdown(it)) }
                                                r.items?.forEach { Text("☐ $it") }
                                            }
                                        }
                                    }
                                    r.reminders?.let { list ->
                                        Text("Dates found", style = MaterialTheme.typography.titleSmall)
                                        list.forEach { (what, at) -> Text("${what.ifBlank { "Reminder" }} · ${at.replace('T', ' ')}", style = MaterialTheme.typography.bodySmall) }
                                        Text("Save the note, then use ✨ › Find dates & reminders in it to set reminders or add them to your calendar.", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                AiWorkflow.Output.SUGGESTIONS -> {
                                    val list = r.suggestions
                                    if (list == null) {
                                        if (r.message == null) Text("Nothing to suggest. Everything looks tidy.")
                                    } else Column(Modifier.testTag("ai_tool_suggestions")) {
                                        list.forEachIndexed { i, s ->
                                            Column(Modifier.padding(vertical = 6.dp)) {
                                                Text(AiWorkflows.describe(s, ::titleOf), style = MaterialTheme.typography.bodyMedium)
                                                if (s.reason.isNotBlank()) Text(s.reason, style = MaterialTheme.typography.bodySmall)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    when (val d = decided[i]) {
                                                        "done" -> Text("✓ Done", style = MaterialTheme.typography.labelLarge)
                                                        "skipped" -> Text("Skipped", style = MaterialTheme.typography.labelLarge)
                                                        null -> {
                                                            TextButton(onClick = { decided[i] = "skipped" }) { Text("Skip") }
                                                            FilledTonalButton(onClick = { approve(i, s) }, modifier = Modifier.testTag("ai_tool_approve")) { Text("Approve") }
                                                        }
                                                        else -> Text(d, color = MaterialTheme.colorScheme.error)
                                                    }
                                                }
                                            }
                                            HorizontalDivider()
                                        }
                                    }
                                    if (decided.values.any { it == "done" }) {
                                        if (undone) Text("Undone") else TextButton(onClick = {
                                            scope.launch { AiTools.undo(fx, controller.notesPort); undone = true; onMessage("AI changes undone") }
                                        }, modifier = Modifier.testTag("ai_tool_undo")) { Text("Undo approved changes") }
                                    }
                                }
                                AiWorkflow.Output.RESULTS -> {
                                    val f = r.filters
                                    val ids = r.noteIds.orEmpty()
                                    Text(
                                        "${ids.size} found." + (f?.let { x ->
                                            listOfNotNull(
                                                x.words.takeIf { it.isNotEmpty() }?.let { "Words: ${it.joinToString(", ")}" },
                                                if (x.from != null || x.to != null) "Dates: ${x.from ?: "…"} to ${x.to ?: "…"}" else null,
                                                x.tag?.let { "Tag: $it" },
                                            ).joinToString(" · ", prefix = " ")
                                        } ?: ""),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    if (ids.isEmpty()) Text("No notes match.")
                                    ids.mapNotNull { byId[it] }.forEach { d ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                                            modifier = Modifier.fillMaxWidth().clickable { onDismiss(); onOpenNote(d.note.id) }.testTag("ai_tool_hit"),
                                        ) {
                                            Column(Modifier.padding(10.dp)) {
                                                Text(AiTools.title(d), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(d.note.body.replace(Regex("\\s+"), " ").take(90), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
