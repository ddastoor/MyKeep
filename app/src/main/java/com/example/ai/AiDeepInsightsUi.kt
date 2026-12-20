package com.example.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import com.example.domain.Insights
import com.example.domain.INote
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** What the note screen does with a Deeper insights answer. */
class DeepInsightsActions(
    val onOpenNote: (String) -> Unit,
    /** Adds [[title]] to the note; null when the note can't be changed. */
    val onLinkNote: ((String) -> Unit)?,
    val onAddTag: (String) -> Unit,
    val onSetReminder: (Long) -> Unit,
    /** Adds the to-dos to this note (list items, or "- [ ]" lines in a text note); null when it can't be changed. */
    val onAddTodos: ((List<String>) -> Unit)?,
    val onNewChecklist: (List<String>) -> Unit,
)

/**
 * ✨ Deeper insights inside a note's Connections panel: only with an AI key, and only when tapped,
 * so opening a note never spends quota. Shows a one-line summary, notes related in meaning, tags,
 * dates and to-dos, each with a one-tap action. Same section on the web (insights.tsx).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeepInsightsSection(
    keys: AiKeyStore,
    details: NoteWithDetails,
    allNotes: List<NoteWithDetails>,
    noteTagPaths: List<String>,
    allTagPaths: List<String>,
    actions: DeepInsightsActions,
) {
    val keyState by keys.state.collectAsState()
    if (!keyState.configured || details.note.isPrivate) return
    val scope = rememberCoroutineScope()
    var result by remember(details.note.id) { mutableStateOf(AiDeepInsights.cached(details)) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Separate from [job]: a request that finishes before launch returns must still end "busy".
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var wantUnlock by remember { mutableStateOf(false) }
    val done = remember(details.note.id) { mutableStateListOf<String>() }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    LaunchedEffect(keyState.unlocked) { if (!keyState.unlocked) AiDeepInsights.clearCache() }

    fun run() {
        val cfg = keys.config()
        if (cfg == null) { wantUnlock = true; return }
        wantUnlock = false
        error = null
        busy = true
        job = scope.launch {
            try {
                val r = AiDeepInsights.run(cfg, details, allNotes, noteTagPaths, allTagPaths)
                AiDeepInsights.remember(details, r)
                result = r
                done.clear()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong."
            } finally {
                busy = false
            }
        }
    }
    // Unlocking from here carries straight on with the request.
    LaunchedEffect(wantUnlock, keyState.unlocked) { if (wantUnlock && keyState.unlocked) run() }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("deep_insights"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val r = result
            if (r == null && !busy) {
                FilledTonalButton(onClick = { run() }, modifier = Modifier.testTag("deep_insights_run")) {
                    Icon(AiIcon, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Deeper insights")
                }
                Text(
                    "Uses your AI key to find notes related in meaning, tags, a summary, dates and to-dos. Locked notes are never sent.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (wantUnlock && !keyState.unlocked) AiUnlockCard(keys)
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("deep_insights_busy")) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Reading your notes…", modifier = Modifier.weight(1f))
                    TextButton(onClick = { job?.cancel() }) { Text("Stop") }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("deep_insights_error")) }
            if (r != null && !busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AiIcon, null, Modifier.size(16.dp)); Spacer(Modifier.size(6.dp))
                    Text("Deeper insights", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { run() }, modifier = Modifier.testTag("deep_insights_refresh")) { Text("Refresh") }
                }
                r.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("deep_summary")) }
                val byId = allNotes.associateBy { it.note.id }
                val related = r.related.filter { byId.containsKey(it.first) }
                if (related.isNotEmpty()) {
                    Text("Related in meaning", style = MaterialTheme.typography.labelLarge)
                    related.forEach { (id, why) ->
                        val n = byId.getValue(id)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("deep_related_$id")) {
                            Column(Modifier.weight(1f).clickable { actions.onOpenNote(id) }.padding(vertical = 4.dp)) {
                                Text(Insights.noteTitle(INote.from(n)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (why.isNotBlank()) Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                            val link = actions.onLinkNote
                            if (link != null && n.note.title.isNotBlank()) TextButton(onClick = { link(n.note.title.trim()) }) { Text("Link it") }
                        }
                    }
                }
                if (r.tags.isNotEmpty()) {
                    Text("Suggested tags", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("deep_tags")) {
                        r.tags.forEach { t ->
                            val added = "tag:$t" in done
                            AssistChip(
                                onClick = { if (!added) { actions.onAddTag(t); done += "tag:$t" } },
                                enabled = !added,
                                label = { Text(if (added) "✓ $t" else "+ $t") },
                                modifier = Modifier.testTag("deep_tag_$t"),
                            )
                        }
                    }
                }
                if (r.dates.isNotEmpty()) {
                    Text("Dates", style = MaterialTheme.typography.labelLarge)
                    r.dates.forEachIndexed { i, (what, at) ->
                        val ms = AiTools.parseLocalTime(at)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(what.ifBlank { "Date" }, style = MaterialTheme.typography.bodyMedium)
                                Text(ms?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: at, style = MaterialTheme.typography.bodySmall)
                            }
                            if (ms != null && ms > System.currentTimeMillis()) {
                                if ("date$i" in done) Text("Reminder set", style = MaterialTheme.typography.bodySmall)
                                else TextButton(onClick = { actions.onSetReminder(ms); done += "date$i" }, modifier = Modifier.testTag("deep_set_reminder")) {
                                    Icon(Icons.Default.Alarm, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp)); Text("Remind me")
                                }
                            }
                        }
                    }
                }
                if (r.todos.isNotEmpty()) {
                    Text("To-dos", style = MaterialTheme.typography.labelLarge)
                    r.todos.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    if ("todos" in done) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Check, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp))
                            Text("Added", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("deep_todos_done"))
                        }
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            actions.onAddTodos?.let { add -> TextButton(onClick = { add(r.todos); done += "todos" }, modifier = Modifier.testTag("deep_todos_add")) { Text("Add to this note") } }
                            TextButton(onClick = { actions.onNewChecklist(r.todos); done += "todos" }, modifier = Modifier.testTag("deep_todos_new")) { Text("New checklist") }
                        }
                    }
                }
                if (r.summary == null && related.isEmpty() && r.tags.isEmpty() && r.dates.isEmpty() && r.todos.isEmpty()) {
                    Text("The AI found nothing more to add.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
