package com.example.ai

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.INote
import com.example.domain.Insights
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
    /** Adds Markdown text (facts, links) at the end of the note, as one version; null when it can't be changed. */
    val onAppendText: ((text: String, label: String) -> Unit)? = null,
)

private fun fmt(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

/**
 * ✨ Deeper insights inside a note's Connections panel: only with an AI key, and only when tapped,
 * so opening a note never spends quota. The AI researches the note on the web and shows a summary,
 * facts and official links (each can be added to the note), suggested next steps, notes related in
 * meaning, tags, dates and to-dos, plus the sources it used and what was sent. Optional masking of
 * personal details. Same section on the web (insights.tsx).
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
    tags: List<TagEntity> = emptyList(),
    /** When true, starts Deeper insights once (e.g. opened from the ✨ AI menu) and calls [onAutoRunConsumed]. */
    autoRun: Boolean = false,
    onAutoRunConsumed: () -> Unit = {},
) {
    val keyState by keys.state.collectAsState()
    if (!keyState.configured || details.note.isPrivate) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var result by remember(details.note.id) { mutableStateOf(AiDeepInsights.cached(details)) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Separate from [job]: a request that finishes before launch returns must still end "busy".
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var wantUnlock by remember { mutableStateOf(false) }
    var pendingUnmasked by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showSent by remember { mutableStateOf(false) }
    val done = remember(details.note.id) { mutableStateListOf<String>() }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    LaunchedEffect(keyState.unlocked) { if (!keyState.unlocked) AiDeepInsights.clearCache() }
    val mask = keyState.maskPersonal
    val activeProvider = keyState.provider
    val activeModel = keyState.model.ifBlank { activeProvider?.defaultModel.orEmpty() }
    val linkedKeys = remember(details) {
        com.example.domain.NoteLinks.linkedTitleKeys(details.note.body, details.checklistItems.map { it.text })
    }

    fun run(unmasked: Boolean = false) {
        val cfg = keys.config()
        if (cfg == null) {
            wantUnlock = true
            pendingUnmasked = unmasked
            // Prompt fingerprint / face / screen lock immediately on phones so tapping Deeper
            // insights never looks stuck waiting below the fold; AiUnlockCard stays visible if dismissed.
            aiAuthenticate(
                context,
                "Unlock your AI key",
                onSuccess = {
                    if (!keys.unlock()) {
                        error = "Couldn't open the key. If you changed your screen lock, delete the key in AI settings and add it again."
                    }
                },
                onError = { /* Keep AiUnlockCard visible so the user can retry or unlock manually. */ },
            )
            return
        }
        wantUnlock = false
        pendingUnmasked = false
        error = null
        busy = true
        job = scope.launch {
            try {
                val opts = AiDeepInsights.Options(mask = mask && !unmasked, maskNames = keyState.maskNames)
                val r = AiDeepInsights.run(cfg, details, allNotes, tags, noteTagPaths, allTagPaths, opts)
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
    LaunchedEffect(wantUnlock, keyState.unlocked) { if (wantUnlock && keyState.unlocked) run(unmasked = pendingUnmasked) }
    LaunchedEffect(autoRun) {
        if (autoRun) {
            onAutoRunConsumed()
            if (result == null && !busy) run()
        }
    }

    @Composable
    fun MaskControls() {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("deep_mask")) {
            Checkbox(checked = mask, onCheckedChange = { keys.setMaskPersonal(it) }, modifier = Modifier.testTag("deep_mask_toggle"))
            Text("Mask personal details", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        if (mask) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(checked = keyState.maskNames, onCheckedChange = { keys.setMaskNames(it) })
                Text("Also mask names", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }
        }
    }

    @Composable
    fun DoneMark(tag: String? = null, label: String = "Done") {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = if (tag != null) Modifier.testTag(tag) else Modifier) {
            Icon(Icons.Default.Check, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp))
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }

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
                if (wantUnlock && !keyState.unlocked) AiUnlockCard(keys)
                if (activeProvider != null) {
                    Text(
                        "Using ${activeProvider.label} · $activeModel" +
                            if (!keyState.unlocked) " (locked — tap to unlock)" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("deep_insights_model_info"),
                    )
                }
                Text(
                    "Your AI researches this note on the web: facts, official links, next steps and related notes. Locked notes are never sent.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MaskControls()
            } else if (wantUnlock && !keyState.unlocked) {
                AiUnlockCard(keys)
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("deep_insights_busy")) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Searching the web and reading your notes…", modifier = Modifier.weight(1f))
                    TextButton(onClick = { job?.cancel() }) { Text("Stop") }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("deep_insights_error")) }
            if (r != null && !busy) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(AiIcon, null, Modifier.size(16.dp)); Spacer(Modifier.size(6.dp))
                        Text("Deeper insights" + (r.kind?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleSmall)
                    }
                    TextButton(onClick = { run() }, modifier = Modifier.testTag("deep_insights_refresh")) { Text("Refresh") }
                }
                if (r.usedBackupKey) {
                    Text(
                        "Your main key is out of credits or quota, so your backup key answered.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("deep_used_backup"),
                    )
                }
                r.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("deep_summary")) }

                if (r.facts.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Key facts", style = MaterialTheme.typography.labelLarge)
                        actions.onAppendText?.let { add ->
                            if ("web" in done) DoneMark("deep_add_all_done")
                            else TextButton(onClick = { add(AiDeepInsights.asMarkdown(r), "Facts and links added by AI"); done += "web" }, modifier = Modifier.testTag("deep_add_all")) { Text("Add facts and links to note") }
                        }
                    }
                    Column(Modifier.testTag("deep_facts")) {
                        r.facts.forEachIndexed { i, (label, value) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(value, style = MaterialTheme.typography.bodyMedium)
                                }
                                val add = actions.onAppendText
                                if (add != null && "web" !in done && "fact$i" !in done) {
                                    TextButton(onClick = { add("- **$label:** $value", "Fact added by AI"); done += "fact$i" }) { Text("Add") }
                                }
                            }
                        }
                    }
                }

                if (r.links.isNotEmpty()) {
                    Text("Useful links", style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.testTag("deep_links")) {
                        r.links.forEachIndexed { i, (title, url, why) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f).clickable { runCatching { uri.openUri(url) } }.padding(vertical = 4.dp)) {
                                    Text(title, color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(AiProviders.hostOf(url) + if (why.isNotBlank()) " · $why" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                }
                                val add = actions.onAppendText
                                if (add != null && "web" !in done && "link$i" !in done) {
                                    TextButton(onClick = { add("[$title]($url)", "Link added by AI"); done += "link$i" }) { Text("Add") }
                                }
                            }
                        }
                    }
                }

                if (r.suggestions.isNotEmpty()) {
                    Text("Suggestions", style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.testTag("deep_suggestions")) {
                        r.suggestions.forEachIndexed { i, s ->
                            val key = "sug$i"
                            val ms = if (s.type == "reminder") s.at?.let { AiTools.parseLocalTime(it) } else null
                            val target = s.noteId?.let { id -> allNotes.firstOrNull { it.note.id == id } }
                            Text("• ${s.text}", style = MaterialTheme.typography.bodyMedium)
                            when {
                                key in done -> DoneMark()
                                ms != null && ms > System.currentTimeMillis() -> TextButton(onClick = { actions.onSetReminder(ms); done += key }) {
                                    Icon(Icons.Default.Alarm, null, Modifier.size(16.dp)); Spacer(Modifier.size(4.dp)); Text("Remind me ${fmt(ms)}")
                                }
                                s.type == "todo" && s.value != null && actions.onAddTodos != null -> TextButton(onClick = { actions.onAddTodos.invoke(listOf(s.value)); done += key }) { Text("Add to-do") }
                                s.type == "tag" && s.value != null -> TextButton(onClick = { actions.onAddTag(s.value); done += key }) { Text("Add tag ${s.value}") }
                                s.type == "link_note" && target != null && target.note.title.isNotBlank() && actions.onLinkNote != null -> {
                                    if (com.example.domain.NoteLinks.normalize(target.note.title) in linkedKeys) {
                                        DoneMark("deep_sug_linked_${target.note.id}", "Linked")
                                    } else {
                                        TextButton(onClick = { actions.onLinkNote.invoke(target.note.title.trim()); done += key }) { Text("Link ${target.note.title.trim()}") }
                                    }
                                }
                                else -> {}
                            }
                        }
                    }
                }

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
                            val relKey = "rel:$id"
                            val alreadyLinked = n.note.title.isNotBlank() &&
                                (relKey in done || com.example.domain.NoteLinks.normalize(n.note.title) in linkedKeys)
                            if (alreadyLinked) {
                                DoneMark("deep_related_linked_$id", "Linked")
                            } else if (link != null && n.note.title.isNotBlank()) {
                                TextButton(onClick = { link(n.note.title.trim()); done += relKey }) { Text("Link it") }
                            }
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
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(what.ifBlank { "Date" }, style = MaterialTheme.typography.bodyMedium)
                                Text(ms?.let { fmt(it) } ?: at, style = MaterialTheme.typography.bodySmall)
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
                        DoneMark("deep_todos_done")
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            actions.onAddTodos?.let { add -> TextButton(onClick = { add(r.todos); done += "todos" }, modifier = Modifier.testTag("deep_todos_add")) { Text("Add to this note") } }
                            TextButton(onClick = { actions.onNewChecklist(r.todos); done += "todos" }, modifier = Modifier.testTag("deep_todos_new")) { Text("New checklist") }
                        }
                    }
                }
                if (r.summary == null && r.facts.isEmpty() && r.links.isEmpty() && r.suggestions.isEmpty() && related.isEmpty() && r.tags.isEmpty() && r.dates.isEmpty() && r.todos.isEmpty()) {
                    Text("The AI found nothing more to add.", style = MaterialTheme.typography.bodySmall)
                }

                if (r.sources.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showSources = !showSources }.testTag("deep_sources_toggle")) {
                        val searched = if (r.queries.isEmpty()) "" else " · searched for " + r.queries.take(3).joinToString(", ") { "“$it”" }
                        Text("Sources (${r.sources.size})$searched", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Icon(if (showSources) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    if (showSources) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).testTag("deep_sources")) {
                            r.sources.take(12).forEachIndexed { i, s ->
                                Text("${i + 1}. ${s.title}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { runCatching { uri.openUri(s.url) } }.padding(vertical = 2.dp))
                            }
                        }
                    }
                }
                r.searchWidget?.let { SearchSuggestions(it) }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showSent = !showSent }.testTag("deep_sent_toggle")) {
                    val masked = if (r.masked.isEmpty()) "" else " (${r.masked.size} detail${if (r.masked.size == 1) "" else "s"} masked)"
                    Text("What was sent$masked" + (r.model?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Icon(if (showSent) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                }
                if (showSent) {
                    if (r.masked.isNotEmpty()) {
                        Text("Masked before sending: " + r.masked.joinToString(", ") { "${it.token} ${it.kind.label}" } + ". The real values were put back on this phone.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().testTag("deep_sent")) {
                        Text(r.sent, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(8.dp))
                    }
                }
                MaskControls()
                if (mask) TextButton(onClick = { run(unmasked = true) }, modifier = Modifier.testTag("deep_run_unmasked")) { Text("Send without masking this time") }
            }
        }
    }
}

/** Google's Search suggestions for a grounded Gemini answer, shown as Google provides them; links open in the browser. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SearchSuggestions(html: String) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url?.scheme in setOf("http", "https")) {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        return true
                    }
                }
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        modifier = Modifier.fillMaxWidth().height(64.dp).testTag("deep_search_widget"),
    )
}
