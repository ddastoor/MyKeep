package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.NoteWithDetails
import com.example.domain.CaptureTools
import com.example.domain.EditingTools
import com.example.domain.KnowledgeTools
import com.example.domain.NoteLinks
import com.example.domain.RichMarkdown
import com.example.ui.theme.EditorialMonoFont
import com.example.ui.theme.EditorialSerifFont
import com.example.ui.theme.LocalIsDarkTheme

/**
 * Shared state controller between [RichMarkdownEditor] and [RichFormattingBar], synced
 * bidirectionally with canonical Markdown in NoteDetailScreen's `bodyDraft`.
 */
class RichEditorState(initialMarkdown: String) {
    var blocks by mutableStateOf(RichMarkdown.fromMarkdown(initialMarkdown))
        private set

    var focusedBlockId by mutableStateOf(blocks.firstOrNull()?.id ?: "")
        internal set

    /** Per-block cursor/selection inside each block's visible plain text. */
    internal val selections = mutableStateMapOf<String, TextRange>()

    /** Pending inline marks toggled while cursor is collapsed (applies to next typed characters). */
    var pendingMarks by mutableStateOf<Set<RichMarkdown.InlineMark>?>(null)
        internal set

    /** Pending focus target `(blockId, cursorOffset)` after block split/merge/insert. */
    internal var focusRequest by mutableStateOf<Pair<String, Int>?>(null)

    internal var lastEmittedMarkdown: String = initialMarkdown
    private var emitCallback: ((String) -> Unit)? = null

    fun attachEmitter(onMarkdownChange: (String) -> Unit) {
        emitCallback = onMarkdownChange
    }

    /** Re-syncs from external Markdown changes (undo/redo, AI, Quick Math, Focus log, etc.). */
    fun syncFromExternal(markdown: String) {
        if (markdown == lastEmittedMarkdown) return
        lastEmittedMarkdown = markdown
        val parsed = RichMarkdown.fromMarkdown(markdown)
        blocks = parsed
        if (parsed.none { it.id == focusedBlockId }) {
            focusedBlockId = parsed.firstOrNull()?.id ?: ""
        }
        pendingMarks = null
    }

    internal fun updateBlocks(next: List<RichMarkdown.RichBlock>, focusId: String? = null, focusOffset: Int? = null) {
        val safe = if (next.isEmpty()) listOf(RichMarkdown.RichBlock()) else next
        blocks = safe
        if (focusId != null) {
            focusedBlockId = focusId
            val off = focusOffset ?: 0
            selections[focusId] = TextRange(off)
            focusRequest = focusId to off
        } else if (safe.none { it.id == focusedBlockId }) {
            focusedBlockId = safe.first().id
        }
        val md = RichMarkdown.toMarkdown(safe)
        lastEmittedMarkdown = md
        emitCallback?.invoke(md)
    }

    val activeBlockIndex: Int
        get() = blocks.indexOfFirst { it.id == focusedBlockId }.let { if (it >= 0) it else 0 }

    val activeBlock: RichMarkdown.RichBlock
        get() = blocks.getOrElse(activeBlockIndex) { RichMarkdown.RichBlock() }

    val activeSelection: TextRange
        get() {
            val b = activeBlock
            val len = b.plainText.length
            val sel = selections[b.id] ?: TextRange(len)
            return TextRange(sel.start.coerceIn(0, len), sel.end.coerceIn(0, len))
        }

    val activeMarks: Set<RichMarkdown.InlineMark>
        get() {
            pendingMarks?.let { return it }
            val b = activeBlock
            if (b.type == RichMarkdown.BlockType.CODE || !b.type.isEditableText) return emptySet()
            val sel = activeSelection
            return RichMarkdown.marksAt(b.spans, sel.min, sel.max)
        }

    val activeLinkUrl: String?
        get() {
            val b = activeBlock
            if (!b.type.isEditableText || b.type == RichMarkdown.BlockType.CODE) return null
            val sel = activeSelection
            return RichMarkdown.linkUrlAt(b.spans, sel.min, sel.max)
        }

    val selectedPlainText: String
        get() {
            val b = activeBlock
            val sel = activeSelection
            return if (sel.collapsed) "" else b.plainText.substring(sel.min, sel.max)
        }

    fun toggleInlineMark(mark: RichMarkdown.InlineMark) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        if (!b.type.isEditableText || b.type == RichMarkdown.BlockType.CODE) return
        val sel = activeSelection
        if (sel.collapsed) {
            val current = activeMarks
            pendingMarks = if (mark in current) current - mark else current + mark
            return
        }
        pendingMarks = null
        val updatedSpans = RichMarkdown.toggleMark(b.spans, sel.min, sel.max, mark)
        val next = blocks.toMutableList().also { it[idx] = b.copy(spans = updatedSpans) }
        updateBlocks(next)
    }

    fun toggleBlockType(target: RichMarkdown.BlockType) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        if (target == RichMarkdown.BlockType.DIVIDER) {
            insertDivider()
            return
        }
        if (target == RichMarkdown.BlockType.CODE) {
            insertCodeBlock()
            return
        }
        if (!b.type.isEditableText) {
            val created = RichMarkdown.RichBlock(type = target)
            val next = blocks.toMutableList().also { it.add((idx + 1).coerceAtMost(it.size), created) }
            updateBlocks(next, focusId = created.id, focusOffset = 0)
            return
        }
        val toggled = RichMarkdown.toggleBlockType(b, target)
        val next = blocks.toMutableList().also { it[idx] = toggled }
        updateBlocks(next, focusId = toggled.id, focusOffset = activeSelection.end.coerceAtMost(toggled.plainText.length))
    }

    fun indentActive(delta: Int) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        val nextType = if (b.type.isListLike) b.type else if (delta > 0) RichMarkdown.BlockType.BULLET else b.type
        val nextIndent = (b.indent + delta).coerceIn(0, RichMarkdown.MAX_INDENT)
        val next = blocks.toMutableList().also { it[idx] = b.copy(type = nextType, indent = nextIndent) }
        updateBlocks(next)
    }

    fun insertCodeBlock(language: String = "") {
        val idx = activeBlockIndex
        val cur = blocks.getOrNull(idx)
        val next = blocks.toMutableList()
        if (cur != null && cur.type == RichMarkdown.BlockType.CODE) {
            val para = cur.copy(type = RichMarkdown.BlockType.PARAGRAPH, language = "")
            next[idx] = para
            updateBlocks(next, focusId = para.id, focusOffset = para.plainText.length)
        } else if (cur != null && cur.type == RichMarkdown.BlockType.PARAGRAPH) {
            val plain = cur.plainText
            val codeBlock = cur.copy(
                type = RichMarkdown.BlockType.CODE,
                language = language,
                spans = if (plain.isEmpty()) emptyList() else listOf(RichMarkdown.RichSpan(plain)),
            )
            next[idx] = codeBlock
            updateBlocks(next, focusId = codeBlock.id, focusOffset = plain.length)
        } else {
            val codeBlock = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.CODE, language = language)
            val insertAt = (idx + 1).coerceAtMost(next.size)
            next.add(insertAt, codeBlock)
            updateBlocks(next, focusId = codeBlock.id, focusOffset = 0)
        }
    }

    fun insertDivider() {
        val idx = activeBlockIndex
        val next = blocks.toMutableList()
        val divider = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.DIVIDER)
        val afterPara = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.PARAGRAPH)
        val insertAt = (idx + 1).coerceAtMost(next.size)
        next.add(insertAt, divider)
        next.add(insertAt + 1, afterPara)
        updateBlocks(next, focusId = afterPara.id, focusOffset = 0)
    }

    fun insertOrUpdateTable(rows: List<List<String>>, blockId: String? = null) {
        val next = blocks.toMutableList()
        if (blockId != null) {
            val pos = next.indexOfFirst { it.id == blockId }
            if (pos >= 0) {
                next[pos] = next[pos].copy(rows = rows)
                updateBlocks(next)
                return
            }
        }
        val idx = activeBlockIndex
        val tableBlock = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.TABLE, rows = rows)
        val afterPara = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.PARAGRAPH)
        val insertAt = (idx + 1).coerceAtMost(next.size)
        next.add(insertAt, tableBlock)
        next.add(insertAt + 1, afterPara)
        updateBlocks(next, focusId = afterPara.id, focusOffset = 0)
    }

    fun applyLink(url: String?, label: String?) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        if (!b.type.isEditableText || b.type == RichMarkdown.BlockType.CODE) return
        val sel = activeSelection
        val (newSpans, caret) = RichMarkdown.applyLink(b.spans, sel.min, sel.max, url, label)
        val next = blocks.toMutableList().also { it[idx] = b.copy(spans = newSpans) }
        updateBlocks(next, focusId = b.id, focusOffset = caret)
    }

    fun insertNoteLink(title: String) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        if (!b.type.isEditableText || b.type == RichMarkdown.BlockType.CODE) return
        val sel = activeSelection
        val (newSpans, caret) = RichMarkdown.insertNoteLink(b.spans, sel.min, sel.max, title)
        val next = blocks.toMutableList().also { it[idx] = b.copy(spans = newSpans) }
        updateBlocks(next, focusId = b.id, focusOffset = caret)
    }

    fun clearFormatting() {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        pendingMarks = null
        if (!b.type.isEditableText) return
        val sel = activeSelection
        val clearedSpans = RichMarkdown.clearFormatting(b.spans, sel.min, sel.max)
        val clearedBlock = if (sel.collapsed) {
            b.copy(type = RichMarkdown.BlockType.PARAGRAPH, indent = 0, spans = clearedSpans)
        } else {
            b.copy(spans = clearedSpans)
        }
        val next = blocks.toMutableList().also { it[idx] = clearedBlock }
        updateBlocks(next)
    }

    fun removeBlock(blockId: String) {
        val idx = blocks.indexOfFirst { it.id == blockId }
        if (idx < 0) return
        val next = blocks.toMutableList().also { it.removeAt(idx) }
        if (next.isEmpty()) {
            val fresh = RichMarkdown.RichBlock()
            updateBlocks(listOf(fresh), focusId = fresh.id, focusOffset = 0)
        } else {
            val target = next[(idx - 1).coerceAtLeast(0)]
            updateBlocks(next, focusId = target.id, focusOffset = target.plainText.length)
        }
    }

    /** Inserts raw Markdown snippet/template at the active block's cursor cleanly as rich blocks. */
    fun insertMarkdownAtCursor(markdownBlock: String) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        val parsed = RichMarkdown.fromMarkdown(markdownBlock)
        val next = blocks.toMutableList()
        if (b.type == RichMarkdown.BlockType.PARAGRAPH && b.plainText.isEmpty()) {
            next.removeAt(idx)
            next.addAll(idx, parsed)
            val last = parsed.last()
            updateBlocks(next, focusId = last.id, focusOffset = last.plainText.length)
        } else if (parsed.size == 1 && parsed[0].type == RichMarkdown.BlockType.PARAGRAPH && b.type.isEditableText) {
            val sel = activeSelection
            val before = RichMarkdown.sliceSpans(b.spans, 0, sel.min)
            val after = RichMarkdown.sliceSpans(b.spans, sel.max, b.plainText.length)
            val merged = RichMarkdown.normalizeSpans(before + parsed[0].spans + after)
            next[idx] = b.copy(spans = merged)
            updateBlocks(next, focusId = b.id, focusOffset = sel.min + parsed[0].plainText.length)
        } else {
            next.addAll((idx + 1).coerceAtMost(next.size), parsed)
            val last = parsed.last()
            updateBlocks(next, focusId = last.id, focusOffset = last.plainText.length)
        }
    }
}

@Composable
fun rememberRichEditorState(markdown: String): RichEditorState {
    val state = remember { RichEditorState(markdown) }
    state.syncFromExternal(markdown)
    return state
}

// ------------------------------------------------------------------ Identity VisualTransformation

private class RichSpanVisualTransformation(
    private val spans: List<RichMarkdown.RichSpan>,
    private val primaryColor: Color,
    private val codeBg: Color,
    private val highlightBg: Color,
    private val forceStrike: Boolean,
) : VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): TransformedText {
        val annotated = buildRichAnnotatedString(
            spans = spans,
            primaryColor = primaryColor,
            codeBg = codeBg,
            highlightBg = highlightBg,
            forceStrike = forceStrike,
        )
        // Guard length equality so OffsetMapping.Identity is always 100% invariant-safe.
        return if (annotated.length == text.length) {
            TransformedText(annotated, OffsetMapping.Identity)
        } else {
            TransformedText(text, OffsetMapping.Identity)
        }
    }
}

// ------------------------------------------------------------------ RichMarkdownEditor composable

@Composable
fun RichMarkdownEditor(
    state: RichEditorState,
    value: String,
    onValueChange: (String) -> Unit,
    allNotes: List<NoteWithDetails>,
    currentNoteId: String,
    currentNoteTitle: String,
    checklistTexts: List<String>,
    keyboardOptions: KeyboardOptions,
    onEditTable: (blockId: String, rows: List<List<String>>) -> Unit,
    modifier: Modifier = Modifier,
    slashTemplates: List<Pair<String, String>> = emptyList(),
    slashSnippets: List<KnowledgeTools.TextSnippet> = emptyList(),
    onSaveSnippet: ((KnowledgeTools.TextSnippet) -> Unit)? = null,
    onSelectionChange: ((TextRange) -> Unit)? = null,
) {
    state.attachEmitter(onValueChange)
    state.syncFromExternal(value)

    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val isDark = LocalIsDarkTheme.current
    val highlightBg = highlightBgColor(isDark)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var showTemplateDialog by remember { mutableStateOf(false) }
    var showSnippetDialog by remember { mutableStateOf(false) }
    var slashTriggerNonce by remember { mutableIntStateOf(0) }

    // Honor pending focus transfer after Enter / Backspace / Block insert.
    LaunchedEffect(state.focusRequest) {
        val req = state.focusRequest ?: return@LaunchedEffect
        focusRequesters[req.first]?.let { runCatching { it.requestFocus() } }
        state.focusRequest = null
    }

    // Active block queries for `[[` note links & `/` slash commands.
    val activeIdx = state.activeBlockIndex
    val activeBlock = state.blocks.getOrNull(activeIdx)
    val activePlain = activeBlock?.plainText.orEmpty()
    val activeSel = state.activeSelection

    LaunchedEffect(activeSel, activeBlock?.id, value) {
        if (onSelectionChange != null && activeBlock != null) {
            if (activeSel.collapsed) {
                onSelectionChange(TextRange.Zero)
            } else {
                val selectedText = activePlain.substring(activeSel.min, activeSel.max)
                val pos = value.indexOf(selectedText)
                onSelectionChange(if (pos >= 0) TextRange(pos, pos + selectedText.length) else TextRange.Zero)
            }
        }
    }

    val linkQuery = remember(activeBlock?.id, activePlain, activeSel) {
        if (activeBlock != null && activeBlock.type != RichMarkdown.BlockType.CODE && activeSel.collapsed) {
            NoteLinks.activeLinkQuery(activePlain, activeSel.end)
        } else {
            null
        }
    }
    val slashQuery = remember(activeBlock?.id, activePlain, activeSel, slashTriggerNonce) {
        if (activeBlock != null && activeBlock.type != RichMarkdown.BlockType.CODE && activeSel.collapsed) {
            CaptureTools.slashQuery(activePlain, activeSel.end)
        } else {
            null
        }
    }
    val linkedTitles = remember(value, checklistTexts) { NoteLinks.linkedTitleKeys(value, checklistTexts) }
    val excludedTitles = remember(linkedTitles, currentNoteTitle) {
        val selfKey = NoteLinks.normalize(currentNoteTitle)
        if (selfKey.isEmpty()) linkedTitles else linkedTitles + selfKey
    }
    val suggestions = remember(linkQuery, allNotes, excludedTitles) {
        linkQuery?.let { NoteLinks.suggestions(it.query, allNotes, excludeNoteId = currentNoteId, excludeTitles = excludedTitles) }.orEmpty()
    }

    fun completeNoteLink(title: String) {
        val b = activeBlock ?: return
        val q = linkQuery ?: return
        if (NoteLinks.alreadyLinked(value, checklistTexts, title, currentNoteTitle)) return
        val before = RichMarkdown.sliceSpans(b.spans, 0, q.start)
        val after = RichMarkdown.sliceSpans(b.spans, activeSel.end, activePlain.length)
        val linkSpan = RichMarkdown.RichSpan(title.trim(), noteLink = title.trim())
        val merged = RichMarkdown.normalizeSpans(before + linkSpan + after)
        val next = state.blocks.toMutableList().also { it[activeIdx] = b.copy(spans = merged) }
        state.updateBlocks(next, focusId = b.id, focusOffset = q.start + title.trim().length)
    }

    fun runSlashCommand(cmd: CaptureTools.SlashCommand) {
        val b = activeBlock ?: return
        val q = slashQuery ?: return
        // Remove the `/query` trigger from the active block first.
        val before = RichMarkdown.sliceSpans(b.spans, 0, q.start)
        val after = RichMarkdown.sliceSpans(b.spans, activeSel.end, activePlain.length)
        val strippedSpans = RichMarkdown.normalizeSpans(before + after)
        val next = state.blocks.toMutableList()
        next[activeIdx] = b.copy(spans = strippedSpans)

        when (cmd.id) {
            "heading" -> {
                next[activeIdx] = next[activeIdx].copy(type = RichMarkdown.BlockType.H2, indent = 0)
                state.updateBlocks(next, focusId = b.id, focusOffset = q.start)
            }
            "checklist" -> {
                next[activeIdx] = next[activeIdx].copy(type = RichMarkdown.BlockType.TASK_OPEN, indent = 0)
                state.updateBlocks(next, focusId = b.id, focusOffset = q.start)
            }
            "quote" -> {
                next[activeIdx] = next[activeIdx].copy(type = RichMarkdown.BlockType.QUOTE, indent = 0)
                state.updateBlocks(next, focusId = b.id, focusOffset = q.start)
            }
            "divider" -> {
                state.updateBlocks(next)
                state.insertDivider()
            }
            "code" -> {
                state.updateBlocks(next)
                state.insertCodeBlock()
            }
            "table" -> {
                state.updateBlocks(next)
                state.insertOrUpdateTable(EditingTools.blankTable(2, 3))
            }
            "template" -> {
                state.updateBlocks(next, focusId = b.id, focusOffset = q.start)
                showTemplateDialog = true
            }
            "snippet" -> {
                state.updateBlocks(next, focusId = b.id, focusOffset = q.start)
                showSnippetDialog = true
            }
            else -> {
                // /date, /time, /expires, etc.
                val res = CaptureTools.applySlash(cmd.id, activePlain, q.start, activeSel.end)
                val inserted = res.text.substring(q.start, res.cursor)
                val merged = RichMarkdown.normalizeSpans(before + RichMarkdown.RichSpan(inserted) + after)
                next[activeIdx] = b.copy(spans = merged)
                state.updateBlocks(next, focusId = b.id, focusOffset = q.start + inserted.length)
            }
        }
        slashTriggerNonce++
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("rich_markdown_editor"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        state.blocks.forEachIndexed { idx, block ->
            val isPrimaryTag = block.id == state.focusedBlockId || (state.blocks.none { it.id == state.focusedBlockId } && idx == 0)
            val requester = focusRequesters.getOrPut(block.id) { FocusRequester() }

            when (block.type) {
                RichMarkdown.BlockType.DIVIDER -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .testTag("rich_block_$idx"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { state.removeBlock(block.id) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Remove divider", modifier = Modifier.size(16.dp), tint = onSurfaceVariant)
                        }
                    }
                }

                RichMarkdown.BlockType.TABLE -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rich_block_$idx"),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Table", style = MaterialTheme.typography.labelSmall, color = primaryColor)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        onClick = { onEditTable(block.id, block.rows) },
                                        modifier = Modifier.testTag("rich_edit_table_$idx"),
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Edit table")
                                    }
                                    IconButton(
                                        onClick = { state.removeBlock(block.id) },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove table", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            MarkdownTable(block.rows)
                        }
                    }
                }

                RichMarkdown.BlockType.CODE -> {
                    val plain = block.plainText
                    val sel = state.selections[block.id]?.let {
                        TextRange(it.start.coerceIn(0, plain.length), it.end.coerceIn(0, plain.length))
                    } ?: TextRange(plain.length)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rich_block_$idx"),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                BasicTextField(
                                    value = block.language,
                                    onValueChange = { lang ->
                                        val next = state.blocks.toMutableList()
                                        next[idx] = block.copy(language = lang.replace("\n", "").take(24))
                                        state.updateBlocks(next)
                                    },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.labelSmall.copy(
                                        color = primaryColor,
                                        fontFamily = EditorialMonoFont,
                                    ),
                                    cursorBrush = SolidColor(primaryColor),
                                    decorationBox = { inner ->
                                        if (block.language.isEmpty()) {
                                            Text(
                                                "CODE (language)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = onSurfaceVariant,
                                            )
                                        }
                                        inner()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { state.removeBlock(block.id) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove code block", modifier = Modifier.size(16.dp), tint = onSurfaceVariant)
                                }
                            }
                            BasicTextField(
                                value = TextFieldValue(plain, sel),
                                onValueChange = { tfv ->
                                    state.focusedBlockId = block.id
                                    state.selections[block.id] = tfv.selection
                                    if (tfv.text != plain) {
                                        val next = state.blocks.toMutableList()
                                        next[idx] = block.copy(
                                            spans = if (tfv.text.isEmpty()) emptyList() else listOf(RichMarkdown.RichSpan(tfv.text)),
                                        )
                                        state.updateBlocks(next)
                                    }
                                },
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = EditorialMonoFont,
                                    color = onSurface,
                                ),
                                cursorBrush = SolidColor(primaryColor),
                                decorationBox = { inner ->
                                    if (plain.isEmpty()) {
                                        Text(
                                            "Paste or write code…",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = EditorialMonoFont),
                                            color = onSurfaceVariant,
                                        )
                                    }
                                    inner()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(requester)
                                    .onFocusChanged { if (it.isFocused) state.focusedBlockId = block.id }
                                    .then(if (isPrimaryTag) Modifier.testTag("note_body_input") else Modifier),
                            )
                        }
                    }
                }

                else -> {
                    val plain = block.plainText
                    val sel = state.selections[block.id]?.let {
                        TextRange(it.start.coerceIn(0, plain.length), it.end.coerceIn(0, plain.length))
                    } ?: TextRange(plain.length)

                    val baseStyle: TextStyle = when (block.type) {
                        RichMarkdown.BlockType.H1 -> MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = EditorialSerifFont, fontWeight = FontWeight.SemiBold, color = onSurface,
                        )
                        RichMarkdown.BlockType.H2 -> MaterialTheme.typography.titleLarge.copy(
                            fontFamily = EditorialSerifFont, fontWeight = FontWeight.SemiBold, color = onSurface,
                        )
                        RichMarkdown.BlockType.H3 -> MaterialTheme.typography.titleMedium.copy(
                            fontFamily = EditorialSerifFont, fontWeight = FontWeight.SemiBold, color = onSurface,
                        )
                        RichMarkdown.BlockType.H4,
                        RichMarkdown.BlockType.H5,
                        RichMarkdown.BlockType.H6 -> MaterialTheme.typography.titleSmall.copy(
                            fontFamily = EditorialSerifFont, fontWeight = FontWeight.SemiBold, color = onSurface,
                        )
                        RichMarkdown.BlockType.QUOTE -> MaterialTheme.typography.bodyLarge.copy(
                            fontStyle = FontStyle.Italic, color = onSurfaceVariant,
                        )
                        RichMarkdown.BlockType.TASK_DONE -> MaterialTheme.typography.bodyLarge.copy(color = onSurfaceVariant)
                        else -> MaterialTheme.typography.bodyLarge.copy(color = onSurface)
                    }

                    val visual = remember(block.spans, primaryColor, codeBg, highlightBg, block.type) {
                        RichSpanVisualTransformation(
                            spans = block.spans,
                            primaryColor = primaryColor,
                            codeBg = codeBg,
                            highlightBg = highlightBg,
                            forceStrike = block.type == RichMarkdown.BlockType.TASK_DONE,
                        )
                    }

                    fun handleBackspaceAtStart(): Boolean {
                        if (!sel.collapsed || sel.start != 0) return false
                        if (block.indent > 0) {
                            state.indentActive(-1)
                            return true
                        }
                        if (block.type != RichMarkdown.BlockType.PARAGRAPH) {
                            val next = state.blocks.toMutableList()
                            next[idx] = block.copy(type = RichMarkdown.BlockType.PARAGRAPH, indent = 0)
                            state.updateBlocks(next, focusId = block.id, focusOffset = 0)
                            return true
                        }
                        if (idx > 0) {
                            val prev = state.blocks[idx - 1]
                            val next = state.blocks.toMutableList()
                            if (prev.type.isEditableText && prev.type != RichMarkdown.BlockType.CODE) {
                                val (merged, caret) = RichMarkdown.mergeBlocks(prev, block)
                                next[idx - 1] = merged
                                next.removeAt(idx)
                                state.updateBlocks(next, focusId = merged.id, focusOffset = caret)
                            } else {
                                next.removeAt(idx - 1)
                                state.updateBlocks(next, focusId = block.id, focusOffset = 0)
                            }
                            return true
                        }
                        return false
                    }

                    fun handleTextEdit(tfv: TextFieldValue) {
                        state.focusedBlockId = block.id
                        val newText = tfv.text
                        if (newText == plain) {
                            state.selections[block.id] = tfv.selection
                            state.pendingMarks = null
                            return
                        }

                        // Handle Enter key OR multi-line paste gracefully!
                        if ('\n' in newText) {
                            val singleNewline = newText.count { it == '\n' } == 1 && newText.length == plain.length + 1
                            if (singleNewline) {
                                val nlPos = newText.indexOf('\n')
                                val split = RichMarkdown.splitBlock(block, nlPos)
                                val next = state.blocks.toMutableList()
                                next.removeAt(idx)
                                next.addAll(idx, split)
                                val focusTarget = split.last()
                                state.pendingMarks = null
                                state.updateBlocks(next, focusId = focusTarget.id, focusOffset = 0)
                                return
                            }
                            // Multi-line paste (could be raw Markdown like "## Header\n- **Bold:** val"!)
                            val parsed = RichMarkdown.fromMarkdown(newText)
                            val next = state.blocks.toMutableList()
                            next.removeAt(idx)
                            next.addAll(idx, parsed)
                            val focusTarget = parsed.last()
                            state.pendingMarks = null
                            state.updateBlocks(next, focusId = focusTarget.id, focusOffset = focusTarget.plainText.length)
                            return
                        }

                        // Live Markdown block shortcut while typing at start of a Paragraph (e.g. "## ", "- ", "1. ", "[] ", "> ", "---").
                        if (block.type == RichMarkdown.BlockType.PARAGRAPH) {
                            RichMarkdown.detectBlockShortcut(newText)?.let { (shortcutType, rest) ->
                                val next = state.blocks.toMutableList()
                                if (shortcutType == RichMarkdown.BlockType.DIVIDER) {
                                    val para = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.PARAGRAPH)
                                    next[idx] = block.copy(type = RichMarkdown.BlockType.DIVIDER, spans = emptyList())
                                    next.add(idx + 1, para)
                                    state.pendingMarks = null
                                    state.updateBlocks(next, focusId = para.id, focusOffset = 0)
                                } else {
                                    val restSpans = RichMarkdown.parseInlineSpans(rest)
                                    val updated = block.copy(type = shortcutType, spans = restSpans)
                                    next[idx] = updated
                                    state.pendingMarks = null
                                    state.updateBlocks(next, focusId = updated.id, focusOffset = updated.plainText.length)
                                }
                                return
                            }
                        }

                        val activePending = state.pendingMarks
                        val nextSpans = RichMarkdown.applyPlainTextDiff(block.spans, plain, newText, activePending)
                        state.selections[block.id] = tfv.selection
                        val next = state.blocks.toMutableList()
                        next[idx] = block.copy(spans = nextSpans)
                        state.updateBlocks(next)
                    }

                    val fieldModifier = Modifier
                        .weight(1f)
                        .focusRequester(requester)
                        .onFocusChanged {
                            if (it.isFocused) {
                                state.focusedBlockId = block.id
                                state.pendingMarks = null
                            }
                        }
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Backspace) {
                                handleBackspaceAtStart()
                            } else {
                                false
                            }
                        }
                        .testTag(if (isPrimaryTag) "note_body_input" else "rich_input_$idx")

                    val placeholderText = when {
                        idx == 0 && state.blocks.size == 1 && plain.isEmpty() -> "Start writing…  ·  [[ to link a note, / for tools"
                        block.type.isHeading -> "Heading ${block.type.headingLevel}"
                        block.type == RichMarkdown.BlockType.QUOTE -> "Quote"
                        block.type.isTask -> "Task"
                        block.type.isListLike -> "List item"
                        else -> ""
                    }

                    @Composable
                    fun BlockInput(mod: Modifier) {
                        BasicTextField(
                            value = TextFieldValue(plain, sel),
                            onValueChange = ::handleTextEdit,
                            textStyle = baseStyle,
                            cursorBrush = SolidColor(primaryColor),
                            visualTransformation = visual,
                            keyboardOptions = keyboardOptions,
                            decorationBox = { inner ->
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    if (plain.isEmpty() && placeholderText.isNotEmpty()) {
                                        Text(
                                            text = placeholderText,
                                            style = baseStyle,
                                            color = onSurfaceVariant.copy(alpha = 0.65f),
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = mod,
                        )
                    }

                    when (block.type) {
                        RichMarkdown.BlockType.QUOTE -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                    .padding(end = 10.dp, top = 8.dp, bottom = 8.dp)
                                    .testTag("rich_block_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .fillMaxHeight()
                                        .background(primaryColor),
                                )
                                Spacer(Modifier.width(12.dp))
                                BlockInput(fieldModifier)
                            }
                        }

                        RichMarkdown.BlockType.BULLET -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (block.indent * 18).dp, top = 2.dp, bottom = 2.dp)
                                    .testTag("rich_block_$idx"),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = primaryColor,
                                    modifier = Modifier.padding(end = 10.dp),
                                )
                                BlockInput(fieldModifier)
                            }
                        }

                        RichMarkdown.BlockType.NUMBERED -> {
                            val num = RichMarkdown.displayNumberAt(state.blocks, idx)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (block.indent * 18).dp, top = 2.dp, bottom = 2.dp)
                                    .testTag("rich_block_$idx"),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = "$num.",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = primaryColor,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                                BlockInput(fieldModifier)
                            }
                        }

                        RichMarkdown.BlockType.TASK_OPEN,
                        RichMarkdown.BlockType.TASK_DONE -> {
                            val checked = block.type == RichMarkdown.BlockType.TASK_DONE
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (block.indent * 18).dp)
                                    .testTag("rich_block_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isDone ->
                                        val next = state.blocks.toMutableList()
                                        next[idx] = block.copy(
                                            type = if (isDone) RichMarkdown.BlockType.TASK_DONE else RichMarkdown.BlockType.TASK_OPEN,
                                        )
                                        state.updateBlocks(next)
                                    },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("rich_task_check_$idx"),
                                )
                                Spacer(Modifier.width(4.dp))
                                BlockInput(fieldModifier)
                            }
                        }

                        else -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = if (block.type.isHeading && idx > 0) 6.dp else 2.dp, bottom = 2.dp)
                                    .testTag("rich_block_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BlockInput(fieldModifier)
                            }
                        }
                    }
                }
            }
        }

        // Tapping empty space below blocks adds or focuses the last paragraph.
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .semantics { contentDescription = "Continue writing" }
                .clickable {
                    val last = state.blocks.lastOrNull()
                    if (last != null && last.type == RichMarkdown.BlockType.PARAGRAPH) {
                        state.focusedBlockId = last.id
                        state.focusRequest = last.id to last.plainText.length
                    } else {
                        val para = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.PARAGRAPH)
                        state.updateBlocks(state.blocks + para, focusId = para.id, focusOffset = 0)
                    }
                },
        )

        // Inline `[[` link suggestions & `/` slash commands right under the editor
        if (linkQuery != null) {
            RichLinkSuggestionPanel(
                query = linkQuery.query,
                suggestions = suggestions,
                linkedTitles = linkedTitles,
                currentNoteTitle = currentNoteTitle,
                onPick = ::completeNoteLink,
            )
        } else if (slashQuery != null) {
            SlashCommandPanel(query = slashQuery.query, onPick = ::runSlashCommand)
        }
    }

    if (showTemplateDialog) {
        SlashTemplateDialog(
            templates = slashTemplates,
            onPick = { block ->
                state.insertMarkdownAtCursor(block)
                showTemplateDialog = false
            },
            onDismiss = { showTemplateDialog = false },
        )
    }

    if (showSnippetDialog) {
        SlashSnippetDialog(
            snippets = slashSnippets,
            onPick = { snippet ->
                state.insertMarkdownAtCursor(snippet.body)
                showSnippetDialog = false
            },
            onSaveNew = onSaveSnippet,
            onDismiss = { showSnippetDialog = false },
        )
    }
}

@Composable
private fun RichLinkSuggestionPanel(
    query: String,
    suggestions: List<NoteWithDetails>,
    linkedTitles: Set<String>,
    currentNoteTitle: String,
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
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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

// ------------------------------------------------------------------ Rich Formatting Toolbar

@Composable
fun RichFormattingBar(
    richState: RichEditorState,
    rawMarkdownMode: Boolean,
    onToggleRawMode: () -> Unit,
    onPushUndo: () -> Unit,
    onOpenLinkDialog: () -> Unit,
    onOpenNoteLinkDialog: () -> Unit,
    onOpenNewTable: () -> Unit,
    onRawSnippet: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeMarks = if (rawMarkdownMode) emptySet() else richState.activeMarks
    val activeType = if (rawMarkdownMode) RichMarkdown.BlockType.PARAGRAPH else richState.activeBlock.type

    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("rich_format_bar"),
    ) {
        if (rawMarkdownMode) {
            FilterChip(
                selected = true,
                onClick = onToggleRawMode,
                label = { Text("Rich text", maxLines = 1) },
                modifier = Modifier.testTag("toggle_raw_markdown"),
            )
            FilterChip(
                selected = false,
                onClick = onOpenNewTable,
                label = { Text("Table", maxLines = 1) },
                modifier = Modifier.testTag("format_table"),
            )
            val rawSnippets = listOf(
                "H1" to "\n# ",
                "H2" to "\n## ",
                "H3" to "\n### ",
                "Bold" to "**bold**",
                "Italic" to "*italic*",
                "Underline" to "<u>underline</u>",
                "Strike" to "~~strike~~",
                "Highlight" to "==highlight==",
                "Code" to "`code`",
                "Quote" to "\n> ",
                "Bullet" to "\n- ",
                "Numbered" to "\n1. ",
                "Task" to "\n- [ ] ",
                "Divider" to "\n---\n",
            )
            rawSnippets.forEach { (label, snippet) ->
                FilterChip(
                    selected = false,
                    onClick = { onPushUndo(); onRawSnippet(snippet) },
                    label = { Text(label, maxLines = 1) },
                )
            }
            return@Row
        }

        // Inline styles
        FilterChip(
            selected = RichMarkdown.InlineMark.BOLD in activeMarks,
            onClick = { onPushUndo(); richState.toggleInlineMark(RichMarkdown.InlineMark.BOLD) },
            label = { Icon(Icons.Default.FormatBold, contentDescription = "Bold", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_bold"),
        )
        FilterChip(
            selected = RichMarkdown.InlineMark.ITALIC in activeMarks,
            onClick = { onPushUndo(); richState.toggleInlineMark(RichMarkdown.InlineMark.ITALIC) },
            label = { Icon(Icons.Default.FormatItalic, contentDescription = "Italic", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_italic"),
        )
        FilterChip(
            selected = RichMarkdown.InlineMark.UNDERLINE in activeMarks,
            onClick = { onPushUndo(); richState.toggleInlineMark(RichMarkdown.InlineMark.UNDERLINE) },
            label = { Icon(Icons.Default.FormatUnderlined, contentDescription = "Underline", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_underline"),
        )
        FilterChip(
            selected = RichMarkdown.InlineMark.STRIKE in activeMarks,
            onClick = { onPushUndo(); richState.toggleInlineMark(RichMarkdown.InlineMark.STRIKE) },
            label = { Icon(Icons.Default.FormatStrikethrough, contentDescription = "Strikethrough", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_strike"),
        )
        FilterChip(
            selected = RichMarkdown.InlineMark.HIGHLIGHT in activeMarks,
            onClick = { onPushUndo(); richState.toggleInlineMark(RichMarkdown.InlineMark.HIGHLIGHT) },
            label = { Icon(Icons.Default.Highlight, contentDescription = "Highlight", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_highlight"),
        )
        FilterChip(
            selected = RichMarkdown.InlineMark.CODE in activeMarks,
            onClick = { onPushUndo(); richState.toggleInlineMark(RichMarkdown.InlineMark.CODE) },
            label = { Icon(Icons.Default.Code, contentDescription = "Inline code", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_inline_code"),
        )
        FilterChip(
            selected = richState.activeLinkUrl != null,
            onClick = onOpenLinkDialog,
            label = { Icon(Icons.Default.AddLink, contentDescription = "Insert or edit link", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_link"),
        )

        // Headings
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.H1,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.H1) },
            label = { Text("H1", maxLines = 1) },
            modifier = Modifier.testTag("format_h1"),
        )
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.H2,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.H2) },
            label = { Text("H2", maxLines = 1) },
            modifier = Modifier.testTag("format_h2"),
        )
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.H3,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.H3) },
            label = { Text("H3", maxLines = 1) },
            modifier = Modifier.testTag("format_h3"),
        )
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.H4,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.H4) },
            label = { Text("H4", maxLines = 1) },
            modifier = Modifier.testTag("format_h4"),
        )

        // Lists, Quote, Code Block, Table, Divider
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.BULLET,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.BULLET) },
            label = { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = "Bulleted list", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_bullet"),
        )
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.NUMBERED,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.NUMBERED) },
            label = { Icon(Icons.Default.FormatListNumbered, contentDescription = "Numbered list", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_numbered"),
        )
        FilterChip(
            selected = activeType.isTask,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.TASK_OPEN) },
            label = { Icon(Icons.Default.CheckBox, contentDescription = "Task checkbox", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_task"),
        )
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.QUOTE,
            onClick = { onPushUndo(); richState.toggleBlockType(RichMarkdown.BlockType.QUOTE) },
            label = { Icon(Icons.Default.FormatQuote, contentDescription = "Quote", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_quote"),
        )
        FilterChip(
            selected = activeType == RichMarkdown.BlockType.CODE,
            onClick = { onPushUndo(); richState.insertCodeBlock() },
            label = { Text("Code block", maxLines = 1) },
            modifier = Modifier.testTag("format_code_block"),
        )
        FilterChip(
            selected = false,
            onClick = onOpenNewTable,
            label = { Text("Table", maxLines = 1) },
            leadingIcon = { Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp)) },
            modifier = Modifier.testTag("format_table"),
        )
        FilterChip(
            selected = false,
            onClick = { onPushUndo(); richState.insertDivider() },
            label = { Icon(Icons.Default.HorizontalRule, contentDescription = "Horizontal divider", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_divider"),
        )
        FilterChip(
            selected = false,
            onClick = { onPushUndo(); richState.indentActive(1) },
            label = { Icon(Icons.AutoMirrored.Filled.FormatIndentIncrease, contentDescription = "Indent", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_indent"),
        )
        FilterChip(
            selected = false,
            onClick = { onPushUndo(); richState.indentActive(-1) },
            label = { Icon(Icons.AutoMirrored.Filled.FormatIndentDecrease, contentDescription = "Outdent", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_outdent"),
        )
        FilterChip(
            selected = false,
            onClick = onOpenNoteLinkDialog,
            label = { Text("Note link", maxLines = 1) },
            leadingIcon = { Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
            modifier = Modifier.testTag("format_note_link"),
        )
        FilterChip(
            selected = false,
            onClick = { onPushUndo(); richState.clearFormatting() },
            label = { Icon(Icons.Default.FormatClear, contentDescription = "Clear formatting", modifier = Modifier.size(18.dp)) },
            modifier = Modifier.testTag("format_clear"),
        )
        FilterChip(
            selected = false,
            onClick = onToggleRawMode,
            label = { Text("Markdown", maxLines = 1) },
            modifier = Modifier.testTag("toggle_raw_markdown"),
        )
    }
}

// ------------------------------------------------------------------ Insert / Edit Link Dialog

@Composable
fun RichLinkDialog(
    initialLabel: String,
    initialUrl: String?,
    onApply: (url: String?, label: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by remember(initialLabel) { mutableStateOf(initialLabel) }
    var url by remember(initialUrl) { mutableStateOf(initialUrl.orEmpty()) }
    val normalizedUrl = remember(url) {
        val t = url.trim()
        when {
            t.isEmpty() -> ""
            t.startsWith("https://", true) || t.startsWith("http://", true) || t.startsWith("mailto:", true) -> t
            '@' in t && ' ' !in t -> "mailto:$t"
            else -> "https://$t"
        }
    }
    val valid = RichMarkdown.isSafeLinkUrl(normalizedUrl)

    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialUrl != null) "Edit link" else "Insert link") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.testTag("rich_link_dialog"),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display text") },
                    placeholder = { Text("Link label") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rich_link_label"),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("URL") },
                    placeholder = { Text("https://example.com") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rich_link_url"),
                )
            }
        },
        dismissButton = {
            Row {
                if (initialUrl != null) {
                    TextButton(
                        onClick = { onApply(null, null) },
                        modifier = Modifier.testTag("rich_link_remove"),
                    ) { Text("Remove") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        confirmButton = {
            Button(
                enabled = valid,
                onClick = { onApply(normalizedUrl, label.trim().ifEmpty { null }) },
                modifier = Modifier.testTag("rich_link_save"),
            ) {
                Text("Apply")
            }
        },
    )
}

@Composable
fun RichNoteLinkPickerDialog(
    notes: List<NoteWithDetails>,
    currentNoteId: String,
    currentNoteTitle: String,
    linkedTitles: Set<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val excluded = remember(linkedTitles, currentNoteTitle) {
        val selfKey = NoteLinks.normalize(currentNoteTitle)
        if (selfKey.isEmpty()) linkedTitles else linkedTitles + selfKey
    }
    val matches = remember(query, notes, excluded) {
        NoteLinks.suggestions(query, notes, excludeNoteId = currentNoteId, excludeTitles = excluded)
    }
    MyKeepModalDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link to a note") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("rich_note_link_dialog"),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search notes…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (matches.isEmpty()) {
                    Text("No unlinked notes match.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    matches.take(8).forEach { n ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(n.note.title) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(n.note.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
