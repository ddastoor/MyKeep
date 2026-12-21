package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import com.example.ui.theme.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.preferences.InsightSettings
import com.example.domain.INote
import com.example.domain.Insights
import com.example.domain.KnowledgeTools
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Screens for the knowledge and insight features; the web has the same in web/src/ui/insights.tsx. */

@Composable
internal fun InsightsScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            actions()
        }
        content()
    }
}

private fun List<NoteWithDetails>.toINotes(): List<INote> = map(INote::from)

// ---------------- Ask MyKeep ----------------

@Composable
fun AskMyKeepScreen(
    notes: List<NoteWithDetails>,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inotes = remember(notes) { notes.toINotes() }
    var question by rememberSaveable { mutableStateOf("") }
    var asked by rememberSaveable { mutableStateOf("") }
    val result = remember(inotes, asked) { if (asked.isBlank()) null else Insights.ask(inotes, asked) }
    InsightsScaffold("Ask MyKeep", onBack, modifier.testTag("ask_screen")) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    "Ask a question in your own words. Answers come from your notes on this phone, with the notes they came from. Locked and sensitive notes are never read.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text("Question") },
                    placeholder = { Text("What is the wifi password?") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { asked = question }),
                    trailingIcon = { IconButton(onClick = { asked = question }) { Icon(Icons.Default.Search, contentDescription = "Ask") } },
                    modifier = Modifier.fillMaxWidth().testTag("ask_input"),
                )
            }
            if (result != null) {
                if (result.sources.isEmpty()) {
                    item { Text("Nothing in your notes matches that question.", modifier = Modifier.testTag("ask_empty")) }
                } else {
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth().testTag("ask_answer")) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("From your notes", style = MaterialTheme.typography.labelLarge)
                                result.answer.forEach { passage ->
                                    val n = result.sources.indexOfFirst { s -> s.passages.any { it.text == passage } } + 1
                                    Text(if (n > 0) "$passage [$n]" else passage, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                    }
                    item { Text("Sources", style = MaterialTheme.typography.titleSmall) }
                    items(result.sources.size) { i ->
                        val s = result.sources[i]
                        Card(modifier = Modifier.fillMaxWidth().clickable { onOpenNote(s.noteId) }.testTag("ask_source_$i")) {
                            Column(Modifier.padding(12.dp)) {
                                Text("[${i + 1}] ${s.title}", style = MaterialTheme.typography.titleSmall)
                                s.passages.forEach { Text("“${it.text}”", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Knowledge graph ----------------

private val EDGE_COLORS = mapOf(
    Insights.EdgeKind.LINK to Color(0xFF3E6B5C),
    Insights.EdgeKind.SIMILAR to Color(0xFF7A6FB0),
    Insights.EdgeKind.TAG to Color(0xFFB08A3E),
)

@Composable
fun KnowledgeGraphScreen(
    notes: List<NoteWithDetails>,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inotes = remember(notes) { notes.toINotes() }
    var showSimilar by rememberSaveable { mutableStateOf(true) }
    var showTags by rememberSaveable { mutableStateOf(true) }
    val graph = remember(inotes, showSimilar, showTags) { Insights.buildGraph(inotes, showSimilar, showTags) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var selected by remember { mutableStateOf<String?>(null) }
    val nodeColor = MaterialTheme.colorScheme.primary
    val selectedColor = MaterialTheme.colorScheme.tertiary
    InsightsScaffold("Knowledge graph", onBack, modifier.testTag("graph_screen")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            FilterChip(selected = true, onClick = {}, label = { Text("Links") })
            FilterChip(selected = showSimilar, onClick = { showSimilar = !showSimilar }, label = { Text("Similar") })
            FilterChip(selected = showTags, onClick = { showTags = !showTags }, label = { Text("Shared tags") })
        }
        Text(
            "${graph.nodes.size} notes, ${graph.edges.size} connections. Pinch to zoom, tap a note to see it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (graph.nodes.isEmpty()) {
            Text("Write a few notes and they'll show up here, joined by their links, tags and shared words.", modifier = Modifier.padding(16.dp))
            return@InsightsScaffold
        }
        val sel = graph.nodes.firstOrNull { it.id == selected }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(0.dp))) {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val minX = graph.nodes.minOf { it.x } - 40f
            val maxX = graph.nodes.maxOf { it.x } + 40f
            val minY = graph.nodes.minOf { it.y } - 40f
            val maxY = graph.nodes.maxOf { it.y } + 40f
            val fit = min(w / (maxX - minX), h / (maxY - minY))
            fun toScreen(x: Int, y: Int) = Offset(
                ((x - minX) * fit - w / 2) * scale + w / 2 + pan.x + (w - (maxX - minX) * fit) / 2,
                ((y - minY) * fit - h / 2) * scale + h / 2 + pan.y + (h - (maxY - minY) * fit) / 2,
            )
            val byId = graph.nodes.associateBy { it.id }
            val density = LocalDensity.current
            val textPaint = remember {
                android.graphics.Paint().apply { isAntiAlias = true; textAlign = android.graphics.Paint.Align.CENTER }
            }
            textPaint.textSize = with(density) { 11.dp.toPx() }
            textPaint.color = android.graphics.Color.argb(220, 60, 60, 60)
            Canvas(
                Modifier.fillMaxSize().testTag("graph_canvas")
                    .pointerInput(Unit) {
                        detectTransformGestures { _, p, zoom, _ ->
                            scale = (scale * zoom).coerceIn(0.4f, 5f)
                            pan += p
                        }
                    }
                    .pointerInput(graph) {
                        detectTapGestures { tap ->
                            val hit = graph.nodes.minByOrNull { (toScreen(it.x, it.y) - tap).getDistance() }
                            selected = if (hit != null && (toScreen(hit.x, hit.y) - tap).getDistance() < 28.dp.toPx()) hit.id else null
                        }
                    },
            ) {
                for (e in graph.edges) {
                    val a = byId[e.from] ?: continue
                    val b = byId[e.to] ?: continue
                    val highlight = selected == e.from || selected == e.to
                    drawLine(
                        color = (EDGE_COLORS[e.kind] ?: Color.Gray).copy(alpha = if (selected == null || highlight) 0.7f else 0.15f),
                        start = toScreen(a.x, a.y),
                        end = toScreen(b.x, b.y),
                        strokeWidth = if (e.kind == Insights.EdgeKind.LINK) 3f else 2f,
                        pathEffect = if (e.kind == Insights.EdgeKind.TAG) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null,
                    )
                }
                for (n in graph.nodes) {
                    val c = toScreen(n.x, n.y)
                    val r = (6 + min(n.degree, 8) * 1.5f).dp.toPx()
                    drawCircle(if (n.id == selected) selectedColor else nodeColor, r, c)
                    drawCircle(Color.White, r, c, style = Stroke(2f))
                    if (scale >= 0.8f || n.id == selected) {
                        drawContext.canvas.nativeCanvas.drawText(n.title.take(24), c.x, c.y + r + textPaint.textSize, textPaint)
                    }
                }
            }
        }
        if (sel != null) {
            Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(sel.title, style = MaterialTheme.typography.titleMedium)
                        Text("${sel.degree} connection(s)", style = MaterialTheme.typography.bodySmall)
                    }
                    Button(onClick = { onOpenNote(sel.id) }, modifier = Modifier.testTag("graph_open")) { Text("Open") }
                }
            }
        }
    }
}

// ---------------- Dashboard ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    notes: List<NoteWithDetails>,
    tags: List<TagEntity>,
    settings: InsightSettings,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenJournal: () -> Unit,
    onToggleHabit: (String, String) -> Unit,
    onSetCards: (List<Insights.DashboardCard>) -> Unit,
    onOpenScreen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inotes = remember(notes) { notes.toINotes() }
    val now = remember { System.currentTimeMillis() }
    var customizing by rememberSaveable { mutableStateOf(false) }
    val summary = remember(inotes) { Insights.dailySummary(inotes, now) }
    val today = Insights.dayKey(now)
    InsightsScaffold(
        "Dashboard", onBack, modifier.testTag("dashboard_screen"),
        actions = {
            IconButton(onClick = { Insights.randomNote(inotes)?.let { onOpenNote(it.id) } }, modifier = Modifier.testTag("dashboard_random")) {
                Icon(Icons.Default.Shuffle, contentDescription = "Random note")
            }
            IconButton(onClick = { customizing = !customizing }, modifier = Modifier.testTag("dashboard_customize")) {
                Icon(if (customizing) Icons.Default.Check else Icons.Default.Edit, contentDescription = if (customizing) "Done" else "Customise")
            }
        },
    ) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (customizing) {
                item { Text("Choose the cards to show and their order.", style = MaterialTheme.typography.bodyMedium) }
                items(Insights.DashboardCard.entries.size) { i ->
                    val card = Insights.DashboardCard.entries[i]
                    val on = card in settings.dashboardCards
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Checkbox(checked = on, onCheckedChange = {
                            onSetCards(if (on) settings.dashboardCards - card else settings.dashboardCards + card)
                        }, modifier = Modifier.testTag("dashboard_card_toggle_${card.name.lowercase()}"))
                        Text(card.label, modifier = Modifier.weight(1f))
                        IconButton(enabled = on, onClick = { onSetCards(Insights.moveCard(settings.dashboardCards, card, -1)) }) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Move ${card.label} up")
                        }
                        IconButton(enabled = on, onClick = { onSetCards(Insights.moveCard(settings.dashboardCards, card, 1)) }) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "Move ${card.label} down")
                        }
                    }
                }
                return@LazyColumn
            }
            if (settings.dashboardCards.isEmpty()) item { Text("No cards. Tap the pencil to choose some.") }
            for (card in settings.dashboardCards) item(key = card.name) {
                DashboardCardBox(card.label, Modifier.testTag("dash_${card.name.lowercase()}")) {
                    when (card) {
                        Insights.DashboardCard.TODAY -> {
                            if (summary.dueToday.isEmpty() && summary.overdue.isEmpty() && summary.openTasks.isEmpty()) Text("Nothing due today.")
                            summary.dueToday.forEach { n -> NoteLine("${time(n.reminderTimeMillis)} · ${Insights.noteTitle(n)}") { onOpenNote(n.id) } }
                            if (summary.overdue.isNotEmpty()) Text("Overdue", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                            summary.overdue.forEach { n -> NoteLine(Insights.noteTitle(n)) { onOpenNote(n.id) } }
                            summary.openTasks.forEach { (n, task) -> NoteLine("☐ $task") { onOpenNote(n.id) } }
                        }
                        Insights.DashboardCard.HABITS -> {
                            val habits = inotes.filter { Insights.isHabit(it) && !it.isArchived }
                            if (habits.isEmpty()) TextButton(onClick = { onOpenScreen("habits") }) { Text("Start a habit") }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                habits.forEach { h ->
                                    val done = today in Insights.habitDays(h.body)
                                    FilterChip(selected = done, onClick = { onToggleHabit(h.id, today) }, label = { Text(Insights.noteTitle(h)) },
                                        leadingIcon = if (done) ({ Icon(Icons.Default.Check, contentDescription = null) }) else null)
                                }
                            }
                        }
                        Insights.DashboardCard.JOURNAL -> {
                            Text(Insights.journalPrompt(now), style = MaterialTheme.typography.bodyLarge)
                            Button(onClick = onOpenJournal, modifier = Modifier.testTag("dash_journal_open")) { Text("Write today's entry") }
                        }
                        Insights.DashboardCard.RESURFACED -> {
                            val n = remember(inotes) { Insights.resurfacedNote(inotes, now) }
                            if (n == null) Text("Older notes you haven't opened in a while will show up here.")
                            else NoteLine(Insights.noteTitle(n), sub = Insights.fullText(n).take(140)) { onOpenNote(n.id) }
                        }
                        Insights.DashboardCard.STATS -> {
                            val s = remember(inotes, tags) { Insights.stats(inotes, tags, now) }
                            Text("${s.total} notes · ${s.words} words · ${s.createdThisMonth} new this month · ${s.currentStreak}-day streak")
                            TextButton(onClick = { onOpenScreen("stats") }) { Text("All statistics") }
                        }
                        Insights.DashboardCard.RECENT -> {
                            inotes.filter { !it.isTrashed && !it.isArchived && !Insights.isHabit(it) }.sortedByDescending { it.updatedAt }.take(5)
                                .forEach { n -> NoteLine(Insights.noteTitle(n)) { onOpenNote(n.id) } }
                        }
                        Insights.DashboardCard.PINNED -> {
                            val pinned = inotes.filter { it.isPinned && !it.isTrashed && !it.isArchived }
                            if (pinned.isEmpty()) Text("No pinned notes.")
                            pinned.take(8).forEach { n -> NoteLine(Insights.noteTitle(n)) { onOpenNote(n.id) } }
                        }
                    }
                }
            }
        }
    }
}

private fun time(ms: Long?): String = if (ms == null) "" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
private fun DashboardCardBox(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun NoteLine(title: String, sub: String? = null, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!sub.isNullOrBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- Habits ----------------

@Composable
fun HabitsScreen(
    notes: List<NoteWithDetails>,
    onBack: () -> Unit,
    onCreate: (String) -> Unit,
    onToggle: (String, String) -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val habits = remember(notes) { notes.toINotes().filter { Insights.isHabit(it) && !it.isArchived } }
    val now = System.currentTimeMillis()
    val today = Insights.dayKey(now)
    val grid = remember(today) { Insights.habitGrid(12, now) }
    var name by rememberSaveable { mutableStateOf("") }
    InsightsScaffold("Habits", onBack, modifier.testTag("habits_screen")) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, singleLine = true, label = { Text("New habit") },
                        placeholder = { Text("Drink 2 litres of water") },
                        modifier = Modifier.weight(1f).testTag("habit_name"),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(enabled = name.isNotBlank(), onClick = { onCreate(name); name = "" }, modifier = Modifier.testTag("habit_add")) { Text("Add") }
                }
            }
            if (habits.isEmpty()) item { Text("Track something you want to do every day. Each habit is a note, so it syncs and backs up like the rest.") }
            items(habits, key = { it.id }) { h ->
                val days = Insights.habitDays(h.body)
                val s = Insights.habitStats(days, now)
                Card(Modifier.fillMaxWidth().testTag("habit_${h.id}")) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { onOpenNote(h.id) }) {
                                Text(Insights.noteTitle(h), style = MaterialTheme.typography.titleMedium)
                                Text("${s.current}-day streak · best ${s.longest} · ${s.last30} of the last 30 days", style = MaterialTheme.typography.bodySmall)
                            }
                            FilterChip(
                                selected = s.doneToday, onClick = { onToggle(h.id, today) },
                                label = { Text(if (s.doneToday) "Done today" else "Mark today") },
                                modifier = Modifier.testTag("habit_today_${h.id}"),
                            )
                        }
                        HabitGrid(grid, days, today) { onToggle(h.id, it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HabitGrid(grid: List<List<String>>, days: Set<String>, today: String, onToggle: (String) -> Unit) {
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.surfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        grid.forEach { week ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                week.forEach { day ->
                    Box(
                        Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(if (day in days) on else off)
                            .then(if (day == today) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp)) else Modifier)
                            .clickable(enabled = day <= today) { onToggle(day) },
                    )
                }
            }
        }
    }
}

// ---------------- Statistics ----------------

@Composable
fun StatsScreen(
    notes: List<NoteWithDetails>,
    tags: List<TagEntity>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSpending: (() -> Unit)? = null,
) {
    val s = remember(notes, tags) { Insights.stats(notes.toINotes(), tags) }
    val spending = remember(notes, tags) { KnowledgeTools.summarizeSpending(notes, tags) }
    InsightsScaffold("Statistics", onBack, modifier.testTag("stats_screen")) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onOpenSpending != null) {
                item(key = "spending_shortcut") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenSpending)
                            .testTag("stats_open_spending"),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "Spending & receipts",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    if (spending.byCurrency.isEmpty()) {
                                        "Roll up totals from receipts and amounts in your notes"
                                    } else {
                                        spending.byCurrency.take(3).joinToString(" · ") { it.formatted } +
                                            " across ${spending.noteCount} note${if (spending.noteCount == 1) "" else "s"}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(onClick = onOpenSpending) { Text("View") }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Notes", s.total, Modifier.weight(1f))
                    StatTile("Words", s.words, Modifier.weight(1f))
                    StatTile("This month", s.createdThisMonth, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Checklists", s.checklists, Modifier.weight(1f))
                    StatTile("Attachments", s.attachments, Modifier.weight(1f))
                    StatTile("Archived", s.archived, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Text("Writing streak: ${s.currentStreak} day(s) now, ${s.longestStreak} at best, ${s.activeDays} active day(s) in all.")
            }
            item { BarChart("Notes created per month", s.perMonth) }
            item { BarChart("Activity by weekday", s.perWeekday) }
            if (s.topTags.isNotEmpty()) item { BarChart("Most used tags", s.topTags, horizontal = true) }
        }
    }
}

@Composable
private fun StatTile(label: String, value: Int, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(value.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BarChart(title: String, bars: List<Insights.Bar>, horizontal: Boolean = false) {
    val maxCount = max(1, bars.maxOfOrNull { it.count } ?: 1)
    val color = MaterialTheme.colorScheme.primary
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            if (horizontal) {
                bars.forEach { b ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                        Text(b.label, modifier = Modifier.width(96.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        Box(Modifier.weight(1f).height(14.dp)) {
                            Box(Modifier.fillMaxWidth(b.count.toFloat() / maxCount).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(color))
                        }
                        Text(" ${b.count}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().height(120.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    bars.forEach { b ->
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                            if (b.count > 0) Text("${b.count}", style = MaterialTheme.typography.labelSmall)
                            Box(Modifier.fillMaxWidth().fillMaxHeight(0.8f * b.count / maxCount + 0.005f).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(color))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    bars.forEach { b -> Text(b.label.take(3), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), maxLines = 1) }
                }
            }
        }
    }
}

// ---------------- Map ----------------

@Composable
fun NotesMapScreen(notes: List<NoteWithDetails>, onBack: () -> Unit, onOpenNote: (String) -> Unit, modifier: Modifier = Modifier) {
    val points = remember(notes) { Insights.mapPoints(notes.toINotes()) }
    var selected by remember { mutableStateOf<Insights.MapPoint?>(null) }
    val context = LocalContext.current
    InsightsScaffold("Map", onBack, modifier.testTag("map_screen")) {
        if (points.isEmpty()) {
            Text("Notes with a place will show up here. Add a location or a location reminder to a note.", modifier = Modifier.padding(16.dp))
            return@InsightsScaffold
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(0.dp)).background(Color(0xFFE8E4DA))) {
            val density = LocalDensity.current.density
            // Work in dp-sized map pixels so tiles stay readable on dense screens.
            val w = constraints.maxWidth / density.toDouble()
            val h = constraints.maxHeight / density.toDouble()
            val initial = remember(points, w, h) { Insights.fitMap(points, w, h) }
            var view by remember(initial) { mutableStateOf(initial) }
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        var v = view.copy(cx = view.cx - pan.x / density, cy = view.cy - pan.y / density)
                        if (zoom > 1.15f && v.zoom < 18) v = Insights.MapView(v.zoom + 1, v.cx * 2, v.cy * 2)
                        else if (zoom < 0.87f && v.zoom > 1) v = Insights.MapView(v.zoom - 1, v.cx / 2, v.cy / 2)
                        view = v
                    }
                },
            ) {
                for (t in Insights.visibleTiles(view, w, h)) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(t.url).addHeader("User-Agent", "MyKeep-Android (notes map)").crossfade(false).build(),
                        contentDescription = null,
                        modifier = Modifier.offset { IntOffset((t.left * density).roundToInt(), (t.top * density).roundToInt()) }.size(Insights.TILE_SIZE.dp),
                    )
                }
                for (p in points) {
                    val (px, py) = Insights.project(p.lat, p.lng, view.zoom)
                    val x = px - (view.cx - w / 2)
                    val y = py - (view.cy - h / 2)
                    Box(
                        Modifier.offset { IntOffset(((x - 12) * density).roundToInt(), ((y - 24) * density).roundToInt()) }
                            .size(24.dp).clip(CircleShape).background(if (selected?.id == p.id) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                            .border(2.dp, Color.White, CircleShape)
                            .clickable { selected = p }
                            .testTag("map_pin_${p.id}"),
                    )
                }
                Text(
                    "© OpenStreetMap contributors",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).background(Color.White.copy(alpha = 0.8f)).padding(horizontal = 4.dp),
                )
                Column(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Surface(shape = CircleShape, tonalElevation = 3.dp) {
                        Column {
                            TextButton(onClick = { if (view.zoom < 18) view = Insights.MapView(view.zoom + 1, view.cx * 2, view.cy * 2) }) { Text("+") }
                            HorizontalDivider()
                            TextButton(onClick = { if (view.zoom > 1) view = Insights.MapView(view.zoom - 1, view.cx / 2, view.cy / 2) }) { Text("−") }
                        }
                    }
                }
            }
        }
        val sel = selected
        if (sel != null) {
            Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(sel.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Button(onClick = { onOpenNote(sel.id) }) { Text("Open") }
                }
            }
        } else {
            Text("${points.size} note(s) with a place", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
        }
    }
}

// ---------------- Settings card ----------------

@Composable
fun InsightSettingsCard(
    settings: InsightSettings,
    onAutoJournal: (Boolean) -> Unit,
    onClearSearches: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Open today's journal on start")
                Text("Makes the day's entry with a writing prompt.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = settings.autoJournal, onCheckedChange = onAutoJournal, modifier = Modifier.testTag("auto_journal_switch"))
        }
        if (settings.recentSearches.isNotEmpty()) {
            TextButton(onClick = onClearSearches) { Text("Clear ${settings.recentSearches.size} recent search(es)") }
        }
    }
}
