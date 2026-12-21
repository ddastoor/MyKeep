package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.KnowledgeTools
import com.example.ui.theme.EditorialMonoFont
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

// =============================================================================
// 1. Quick-Peek Linked Notes Dialog
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickPeekNoteDialog(
    details: NoteWithDetails,
    tags: List<TagEntity>,
    onOpenNote: (String) -> Unit,
    onPinReference: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val preview = remember(details, tags) { KnowledgeTools.buildQuickPeek(details, tags) }
    val updatedLabel = remember(preview.updatedAt) {
        if (preview.updatedAt > 0L) {
            SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault()).format(Date(preview.updatedAt))
        } else {
            ""
        }
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (preview.isPrivate) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    preview.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("quick_peek_title"),
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_peek_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (preview.isPrivate) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "This note is locked. Open it to unlock and view.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(14.dp)
                                .testTag("quick_peek_locked_notice"),
                        )
                    }
                } else {
                    if (updatedLabel.isNotEmpty() || preview.attachmentCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (updatedLabel.isNotEmpty()) {
                                Text(
                                    updatedLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (preview.attachmentCount > 0) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Icon(
                                        Icons.Default.AttachFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        "${preview.attachmentCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    if (preview.tagNames.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            preview.tagNames.forEach { tagName ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        tagName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (preview.bodyPreview.isNotEmpty()) {
                            Text(
                                preview.bodyPreview,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("quick_peek_body"),
                            )
                        }
                        if (preview.checklistPreview.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                preview.checklistPreview.forEach { (text, checked) ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None,
                                            ),
                                            color = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                                val remaining = preview.totalChecklistCount - preview.checklistPreview.size
                                if (remaining > 0) {
                                    Text(
                                        "+$remaining more item${if (remaining == 1) "" else "s"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (preview.bodyPreview.isEmpty() && preview.checklistPreview.isEmpty()) {
                            Text(
                                "This note has no text yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (onPinReference != null) {
                        OutlinedButton(
                            onClick = { onPinReference(preview.noteId) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("quick_peek_reference"),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Open side-by-side", maxLines = 1)
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("quick_peek_close")) {
                Text("Close")
            }
        },
        confirmButton = {
            Button(
                onClick = { onOpenNote(preview.noteId) },
                modifier = Modifier.testTag("quick_peek_open"),
            ) {
                Text("Open note", maxLines = 1)
            }
        },
    )
}

// =============================================================================
// 2. Spending & Receipt Totals Screen
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpendingScreen(
    notes: List<NoteWithDetails>,
    tags: List<TagEntity>,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var period by rememberSaveable { mutableStateOf(KnowledgeTools.SpendingPeriod.ALL) }
    var selectedTagId by rememberSaveable { mutableStateOf<String?>(null) }

    val allTimeSummary = remember(notes, tags) {
        KnowledgeTools.summarizeSpending(notes, tags, period = KnowledgeTools.SpendingPeriod.ALL)
    }
    val summary = remember(notes, tags, period, selectedTagId) {
        KnowledgeTools.summarizeSpending(notes, tags, period = period, tagId = selectedTagId)
    }
    val spendingTagIds = remember(allTimeSummary) {
        allTimeSummary.entries.flatMap { it.tagIds }.toSet()
    }
    val filterTags = remember(tags, spendingTagIds) {
        tags.filter { it.id in spendingTagIds }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("spending_screen"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("spending_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Spending & receipts", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (summary.entries.isEmpty()) "Amounts found across your notes"
                    else "${summary.entries.size} item${if (summary.entries.size == 1) "" else "s"} across ${summary.noteCount} note${if (summary.noteCount == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("spending_subtitle"),
                )
            }
        }

        // Period chips (full-bleed LazyRow for safe horizontal scrolling & LayoutLint)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = FormMaxWidth)
                .testTag("spending_period_bar"),
        ) {
            items(KnowledgeTools.SpendingPeriod.entries, key = { it.name }) { p ->
                FilterChip(
                    selected = period == p,
                    onClick = { period = p },
                    label = { Text(p.label, maxLines = 1) },
                    modifier = Modifier.testTag("spending_period_${p.name.lowercase(Locale.ROOT)}"),
                )
            }
        }

        // Optional Tag filter bar
        if (filterTags.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .testTag("spending_tag_bar"),
            ) {
                item(key = "all") {
                    FilterChip(
                        selected = selectedTagId == null,
                        onClick = { selectedTagId = null },
                        label = { Text("All tags", maxLines = 1) },
                        modifier = Modifier.testTag("spending_tag_all"),
                    )
                }
                items(filterTags, key = { it.id }) { tag ->
                    FilterChip(
                        selected = selectedTagId == tag.id,
                        onClick = { selectedTagId = if (selectedTagId == tag.id) null else tag.id },
                        label = { Text(tag.name, maxLines = 1) },
                        modifier = Modifier.testTag("spending_tag_${tag.id}"),
                    )
                }
            }
        }

        if (summary.entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .padding(32.dp)
                    .testTag("spending_empty"),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ReceiptLong,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (period == KnowledgeTools.SpendingPeriod.ALL && selectedTagId == null) {
                            "No amounts found yet"
                        } else {
                            "No amounts match this filter"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        "Write amounts in any note or scanned receipt — like ₹1,250 Groceries, $49.99 Hosting, or 450 AED Hotel — and totals appear here automatically. Locked and trashed notes stay private.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = FormMaxWidth)
                    .navigationBarsPadding()
                    .testTag("spending_list"),
            ) {
                // Totals by currency
                item(key = "totals") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spending_totals"),
                    ) {
                        summary.byCurrency.forEach { ct ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                modifier = Modifier.widthIn(min = 148.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        ct.formatted,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        "${ct.count} item${if (ct.count == 1) "" else "s"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    )
                                }
                            }
                        }
                    }
                }

                // By month
                if (summary.byMonth.isNotEmpty()) {
                    item(key = "by_month") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("spending_by_month"),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("By month", style = MaterialTheme.typography.titleSmall)
                                summary.byMonth.forEachIndexed { idx, row ->
                                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    if (row.totals.size > 1) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(row.monthLabel, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    "${row.entryCount} item${if (row.entryCount == 1) "" else "s"}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Text(
                                                row.totals.joinToString(" · ") { it.formatted },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(row.monthLabel, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    "${row.entryCount} item${if (row.entryCount == 1) "" else "s"}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Text(
                                                row.totals.joinToString(" · ") { it.formatted },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // By tag
                if (summary.byTag.isNotEmpty()) {
                    item(key = "by_tag") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("spending_by_tag"),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("By tag", style = MaterialTheme.typography.titleSmall)
                                summary.byTag.forEachIndexed { idx, row ->
                                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    val rowModifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (row.tagId != null) {
                                                Modifier.clickable {
                                                    selectedTagId = if (selectedTagId == row.tagId) null else row.tagId
                                                }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(vertical = 2.dp)
                                    if (row.totals.size > 1) {
                                        Column(
                                            modifier = rowModifier,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(row.tagName, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    "${row.entryCount} item${if (row.entryCount == 1) "" else "s"}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Text(
                                                row.totals.joinToString(" · ") { it.formatted },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        Row(
                                            modifier = rowModifier,
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(row.tagName, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    "${row.entryCount} item${if (row.entryCount == 1) "" else "s"}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Text(
                                                row.totals.joinToString(" · ") { it.formatted },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "entries_header") {
                    Text(
                        "Recent items",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                itemsIndexed(summary.entries, key = { idx, e -> "${e.noteId}_${idx}_${e.amount}" }) { idx, entry ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenNote(entry.noteId) }
                            .testTag("spending_entry_$idx"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    entry.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${entry.noteTitle} · ${entry.monthLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                KnowledgeTools.formatMoney(entry.currency, entry.amount),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 3. Reusable Text Snippets (/snippet picker & Templates -> Snippets manager)
// =============================================================================

@Composable
fun SlashSnippetDialog(
    snippets: List<KnowledgeTools.TextSnippet>,
    onPick: (KnowledgeTools.TextSnippet) -> Unit,
    onSaveNew: ((KnowledgeTools.TextSnippet) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var trigger by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Personal") }
    var body by remember { mutableStateOf("") }

    val filtered = remember(snippets, query) { KnowledgeTools.filterSnippets(snippets, query) }

    if (creating) {
        MyKeepModalDialog(
            onDismissRequest = { creating = false },
            title = { Text("New snippet") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        placeholder = { Text("Home address") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_title_input"),
                    )
                    OutlinedTextField(
                        value = trigger,
                        onValueChange = { trigger = it },
                        label = { Text("Shortcut keyword (optional)") },
                        placeholder = { Text("address") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_trigger_input"),
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_category_input"),
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Text to insert") },
                        minLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_body_input"),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) { Text("Back") }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank() && body.isNotBlank(),
                    onClick = {
                        val created = KnowledgeTools.TextSnippet(
                            id = "snip_${UUID.randomUUID().toString().take(8)}",
                            title = title.trim(),
                            trigger = KnowledgeTools.normalizeTrigger(trigger).ifEmpty {
                                KnowledgeTools.normalizeTrigger(title)
                            },
                            body = body.trimEnd(),
                            category = category.trim().ifEmpty { "Personal" },
                            isBuiltIn = false,
                        )
                        onSaveNew?.invoke(created)
                        onPick(created)
                    },
                    modifier = Modifier.testTag("snippet_save_insert_button"),
                ) {
                    Text("Save & insert", maxLines = 1)
                }
            },
        )
        return
    }

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Insert a snippet") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("slash_snippet_dialog"),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Filter snippets…") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("snippet_search_input"),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (filtered.isEmpty()) {
                        Text(
                            "No snippets match.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        filtered.forEach { s ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(s) }
                                    .testTag("slash_snippet_${s.id}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            s.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (s.trigger.isNotBlank()) {
                                            Text(
                                                "/${s.trigger}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = EditorialMonoFont),
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    Text(
                                        s.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (onSaveNew != null) {
                    OutlinedButton(
                        onClick = { creating = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_new_toggle"),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New snippet", maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun SnippetsManagerContent(
    snippets: List<KnowledgeTools.TextSnippet>,
    onSave: (KnowledgeTools.TextSnippet) -> Unit,
    onDelete: (String) -> Unit,
    showCreateDialog: Boolean,
    onDismissCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<KnowledgeTools.TextSnippet?>(null) }
    val visible = remember(snippets, query) { KnowledgeTools.filterSnippets(snippets, query) }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = FormMaxWidth)
            .navigationBarsPadding()
            .testTag("snippets_list"),
    ) {
        item(key = "tip") {
            Text(
                "Type /snippet anywhere inside a note to drop in a reusable block of text.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search snippets…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("snippets_manager_search"),
            )
        }
        if (visible.isEmpty()) {
            item(key = "empty") {
                Text(
                    if (snippets.isEmpty()) "No snippets yet. Tap New to create one." else "No snippets match.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        items(visible, key = { it.id }) { s ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("snippet_card_${s.id}"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${s.category.uppercase(Locale.ROOT)}${if (s.trigger.isNotBlank()) " · /${s.trigger}" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                s.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { editing = s },
                            modifier = Modifier.testTag("edit_snippet_${s.id}"),
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit ${s.title}")
                        }
                        IconButton(
                            onClick = { onDelete(s.id) },
                            modifier = Modifier.testTag("delete_snippet_${s.id}"),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete ${s.title}")
                        }
                    }
                    Text(
                        s.body,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    val editorTarget = editing ?: if (showCreateDialog) {
        KnowledgeTools.TextSnippet(
            id = "snip_${UUID.randomUUID().toString().take(8)}",
            title = "",
            trigger = "",
            body = "",
            category = "Personal",
            isBuiltIn = false,
        )
    } else {
        null
    }

    if (editorTarget != null) {
        val isEditingExisting = editing != null
        var title by remember(editorTarget.id, isEditingExisting) { mutableStateOf(editorTarget.title) }
        var trigger by remember(editorTarget.id, isEditingExisting) { mutableStateOf(editorTarget.trigger) }
        var category by remember(editorTarget.id, isEditingExisting) { mutableStateOf(editorTarget.category) }
        var body by remember(editorTarget.id, isEditingExisting) { mutableStateOf(editorTarget.body) }
        val close = {
            editing = null
            onDismissCreate()
        }
        MyKeepModalDialog(
            onDismissRequest = close,
            title = { Text(if (isEditingExisting) "Edit snippet" else "New snippet") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .testTag("snippet_editor_dialog"),
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_editor_title"),
                    )
                    OutlinedTextField(
                        value = trigger,
                        onValueChange = { trigger = it },
                        label = { Text("Shortcut keyword") },
                        placeholder = { Text("e.g. address") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_editor_trigger"),
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_editor_category"),
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Reusable text") },
                        minLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snippet_editor_body"),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = close) { Text("Cancel") }
            },
            confirmButton = {
                Button(
                    enabled = title.isNotBlank() && body.isNotBlank(),
                    onClick = {
                        onSave(
                            editorTarget.copy(
                                title = title.trim(),
                                trigger = KnowledgeTools.normalizeTrigger(trigger).ifEmpty {
                                    KnowledgeTools.normalizeTrigger(title)
                                },
                                category = category.trim().ifEmpty { "Personal" },
                                body = body.trimEnd(),
                                isBuiltIn = false,
                            ),
                        )
                        close()
                    },
                    modifier = Modifier.testTag("save_snippet_button"),
                ) {
                    Text("Save")
                }
            },
        )
    }
}
