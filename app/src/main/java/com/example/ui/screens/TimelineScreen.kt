package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.ViewTimeline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteWithDetails
import com.example.domain.Timeline
import com.example.ui.components.FormMaxWidth
import com.example.ui.theme.EditorialSerifFont
import com.example.ui.theme.NoteColorTint
import com.example.ui.theme.LocalIsDarkTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Journal-style view: notes grouped by the day they were written or last edited.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TimelineScreen(
    notes: List<NoteWithDetails>,
    vaultUnlocked: Boolean,
    onBack: () -> Unit,
    onOpenNote: (NoteWithDetails) -> Unit,
    modifier: Modifier = Modifier,
) {
    var field by rememberSaveable { mutableStateOf(Timeline.DateField.CREATED) }
    var includeArchived by rememberSaveable { mutableStateOf(false) }
    val visible = remember(notes, includeArchived) {
        notes.filter { includeArchived || !it.note.isArchived }
    }
    val days = remember(visible, field) { Timeline.group(visible, field) }
    val today = remember { Timeline.startOfDay(System.currentTimeMillis()) }

    Column(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("timeline_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Timeline", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "${visible.count { !it.note.isTrashed }} notes across ${days.size} days",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = field == Timeline.DateField.CREATED,
                onClick = { field = Timeline.DateField.CREATED },
                label = { Text("By date written") },
                modifier = Modifier.testTag("timeline_by_created"),
            )
            FilterChip(
                selected = field == Timeline.DateField.EDITED,
                onClick = { field = Timeline.DateField.EDITED },
                label = { Text("By last edit") },
                modifier = Modifier.testTag("timeline_by_edited"),
            )
            FilterChip(
                selected = includeArchived,
                onClick = { includeArchived = !includeArchived },
                label = { Text("Archived") },
                leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier.testTag("timeline_include_archived"),
            )
        }

        if (days.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.ViewTimeline, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Your notes will appear here, day by day.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .testTag("timeline_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        ) {
            var previousMonth: String? = null
            days.forEach { day ->
                val month = monthLabel(day.dayStartMillis)
                if (month != previousMonth) {
                    val showMonth = previousMonth != null || !isSameMonth(day.dayStartMillis, today)
                    previousMonth = month
                    if (showMonth) {
                        item(key = "month_$month") {
                            Text(
                                month,
                                style = MaterialTheme.typography.titleLarge.copy(fontFamily = EditorialSerifFont),
                                modifier = Modifier.padding(top = 22.dp, bottom = 4.dp),
                            )
                        }
                    }
                }
                stickyHeader(key = "day_${day.dayStartMillis}") {
                    DayHeader(day.dayStartMillis, today, day.notes.size)
                }
                items(day.notes, key = { "note_${day.dayStartMillis}_${it.note.id}" }) { note ->
                    TimelineEntry(
                        details = note,
                        stampMillis = if (field == Timeline.DateField.CREATED) note.note.createdAt else note.note.updatedAt,
                        hideContent = (note.note.isLocked && !vaultUnlocked) || note.note.isSensitive,
                        onClick = { onOpenNote(note) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DayHeader(dayStart: Long, today: Long, count: Int) {
    val diff = Timeline.daysBetween(dayStart, today)
    val date = SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date(dayStart))
    val label = when (diff) {
        0 -> "Today · $date"
        1 -> "Yesterday · $date"
        else -> date
    }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.weight(1f))
            Text(
                "$count note${if (count == 1) "" else "s"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TimelineEntry(
    details: NoteWithDetails,
    stampMillis: Long,
    hideContent: Boolean,
    onClick: () -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val tint = NoteColorTint.fromKey(details.note.colorKey)
    val time = remember(stampMillis) { SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(stampMillis)) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .testTag("timeline_entry_${details.note.id}"),
    ) {
        Column(
            modifier = Modifier.width(64.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                time,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 14.dp, end = 10.dp),
            )
        }
        Column(
            modifier = Modifier.width(12.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .padding(top = 16.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
            Box(
                Modifier
                    .width(1.5.dp)
                    .weight(1f)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = tint.background(isDark),
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp, top = 4.dp, bottom = 8.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (details.note.isPrivate) {
                        Icon(Icons.Default.Lock, contentDescription = "Locked", modifier = Modifier.size(14.dp))
                    }
                    Text(
                        text = if (hideContent) (if (details.note.isSensitive) "Sensitive note" else "Locked note") else details.note.title.ifBlank { "Untitled note" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (details.note.isArchived) {
                        Icon(Icons.Default.Archive, contentDescription = "Archived", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (!hideContent) {
                    val preview = remember(details) { previewText(details) }
                    if (preview.isNotBlank()) {
                        Text(
                            preview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (details.checklistItems.isNotEmpty()) {
                            val (done, total) = details.checklistProgress
                            MetaLabel(Icons.Default.Checklist, "$done/$total")
                        }
                        details.note.reminderTimeMillis?.let {
                            MetaLabel(Icons.Default.Alarm, SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(it)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun previewText(details: NoteWithDetails): String =
    if (details.note.body.isNotBlank()) {
        details.note.body.lines().map { it.trim().trimStart('#', '>', '-', '*', ' ') }.filter { it.isNotEmpty() && !it.startsWith("```") }
            .joinToString(" ")
    } else {
        details.sortedChecklist.joinToString(" · ") { it.text }
    }

private fun monthLabel(millis: Long): String =
    SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(Date(millis))

private fun isSameMonth(a: Long, b: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = a }
    val cb = Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.MONTH) == cb.get(Calendar.MONTH)
}
