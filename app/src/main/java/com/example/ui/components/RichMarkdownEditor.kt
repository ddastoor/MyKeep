package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.NoteWithDetails
import com.example.domain.CaptureTools
import com.example.domain.EditingTools
import com.example.domain.KnowledgeTools
import com.example.domain.NoteLinks
import com.example.domain.RichMarkdown
import com.example.ui.theme.EditorialMonoFont
import com.example.ui.theme.EditorialSerifFont
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.LocalNoteTypography
import com.example.ui.theme.NoteTypographyPrefs
import com.example.ui.theme.withNoteTypography
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlin.math.roundToInt

/** Contiguous non-table blocks share ONE unified [BasicTextField] so native multi-line select, Select All, and Delete work seamlessly. */
internal sealed interface RichEditorSegment {
    val key: String

    data class TextSegment(
        override val key: String,
        val startIndex: Int,
        val blocks: List<RichMarkdown.RichBlock>,
    ) : RichEditorSegment

    data class TableSegment(
        override val key: String,
        val blockIndex: Int,
        val block: RichMarkdown.RichBlock,
    ) : RichEditorSegment
}

internal fun partitionRichSegments(blocks: List<RichMarkdown.RichBlock>): List<RichEditorSegment> {
    if (blocks.isEmpty()) {
        val empty = RichMarkdown.RichBlock()
        return listOf(RichEditorSegment.TextSegment(empty.id, 0, listOf(empty)))
    }
    val out = mutableListOf<RichEditorSegment>()
    var i = 0
    while (i < blocks.size) {
        if (blocks[i].type == RichMarkdown.BlockType.TABLE) {
            out += RichEditorSegment.TableSegment(blocks[i].id, i, blocks[i])
            i++
        } else {
            val start = i
            val buf = mutableListOf<RichMarkdown.RichBlock>()
            while (i < blocks.size && blocks[i].type != RichMarkdown.BlockType.TABLE) {
                buf += blocks[i]
                i++
            }
            out += RichEditorSegment.TextSegment(buf.first().id, start, buf)
        }
    }
    return out
}

/**
 * Shared state controller between [RichMarkdownEditor] and [RichFormattingBar], synced
 * bidirectionally with canonical Markdown in NoteDetailScreen's `bodyDraft`.
 */
class RichEditorState(initialMarkdown: String) {
    var blocks by mutableStateOf(RichMarkdown.fromMarkdown(initialMarkdown))
        private set

    /** Key of the active [RichEditorSegment.TextSegment] (equals its first block's ID). */
    var activeSegmentKey by mutableStateOf("")
        internal set

    /** Per-segment selection inside each [RichEditorSegment.TextSegment]'s unified plain text. */
    internal val segmentSelections = mutableStateMapOf<String, TextRange>()

    /** Pending inline marks toggled while cursor is collapsed (applies to next typed characters). */
    var pendingMarks by mutableStateOf<Set<RichMarkdown.InlineMark>?>(null)
        internal set

    /** Pending focus target `(segmentKey, unifiedOffset)` after programmatic edits/inserts. */
    internal var focusRequest by mutableStateOf<Pair<String, Int>?>(null)

    internal var lastEmittedMarkdown: String = initialMarkdown
    private var emitCallback: ((String) -> Unit)? = null

    init {
        activeSegmentKey = segments.filterIsInstance<RichEditorSegment.TextSegment>().firstOrNull()?.key ?: ""
    }

    internal val segments: List<RichEditorSegment>
        get() = partitionRichSegments(blocks)

    internal val activeTextSegment: RichEditorSegment.TextSegment?
        get() {
            val textSegs = segments.filterIsInstance<RichEditorSegment.TextSegment>()
            return textSegs.firstOrNull { it.key == activeSegmentKey } ?: textSegs.firstOrNull()
        }

    fun attachEmitter(onMarkdownChange: (String) -> Unit) {
        emitCallback = onMarkdownChange
    }

    /** Re-syncs from external Markdown changes (undo/redo, AI, Quick Math, Focus log, etc.). */
    fun syncFromExternal(markdown: String) {
        if (markdown == lastEmittedMarkdown) return
        lastEmittedMarkdown = markdown
        val parsed = RichMarkdown.fromMarkdown(markdown)
        blocks = parsed
        val textSegs = partitionRichSegments(parsed).filterIsInstance<RichEditorSegment.TextSegment>()
        if (textSegs.none { it.key == activeSegmentKey }) {
            activeSegmentKey = textSegs.firstOrNull()?.key ?: ""
        }
        pendingMarks = null
    }

    internal fun updateBlocks(
        next: List<RichMarkdown.RichBlock>,
        focusBlockIndex: Int? = null,
        focusLocalOffset: Int? = null,
    ) {
        val safe = if (next.isEmpty()) listOf(RichMarkdown.RichBlock()) else next
        blocks = safe
        val segs = partitionRichSegments(safe).filterIsInstance<RichEditorSegment.TextSegment>()
        if (focusBlockIndex != null) {
            val clampedIdx = focusBlockIndex.coerceIn(0, safe.lastIndex)
            val seg = segs.firstOrNull { clampedIdx in it.startIndex until (it.startIndex + it.blocks.size) }
                ?: segs.firstOrNull()
            if (seg != null) {
                val localIdx = (clampedIdx - seg.startIndex).coerceIn(0, seg.blocks.lastIndex)
                val ranges = RichMarkdown.unifiedBlockRanges(seg.blocks)
                val blockRange = ranges[localIdx]
                val off = (blockRange.start + (focusLocalOffset ?: 0)).coerceIn(blockRange.start, blockRange.end)
                activeSegmentKey = seg.key
                segmentSelections[seg.key] = TextRange(off)
                focusRequest = seg.key to off
            }
        } else if (segs.none { it.key == activeSegmentKey }) {
            activeSegmentKey = segs.firstOrNull()?.key ?: ""
        }
        val md = RichMarkdown.toMarkdown(safe)
        lastEmittedMarkdown = md
        emitCallback?.invoke(md)
    }

    internal fun updateSegmentBlocks(
        seg: RichEditorSegment.TextSegment,
        updatedSegBlocks: List<RichMarkdown.RichBlock>,
        nextSelection: TextRange,
    ) {
        val safeSeg = if (updatedSegBlocks.isEmpty()) listOf(RichMarkdown.RichBlock()) else updatedSegBlocks
        val next = blocks.toMutableList()
        val endExclusive = (seg.startIndex + seg.blocks.size).coerceAtMost(next.size)
        for (i in endExclusive - 1 downTo seg.startIndex) next.removeAt(i)
        next.addAll(seg.startIndex, safeSeg)
        blocks = next
        val newKey = safeSeg.first().id
        val maxLen = RichMarkdown.unifiedPlainText(safeSeg).length
        val boundedSel = TextRange(nextSelection.start.coerceIn(0, maxLen), nextSelection.end.coerceIn(0, maxLen))
        activeSegmentKey = newKey
        segmentSelections[newKey] = boundedSel
        val md = RichMarkdown.toMarkdown(next)
        lastEmittedMarkdown = md
        emitCallback?.invoke(md)
    }

    internal fun selectionFor(seg: RichEditorSegment.TextSegment): TextRange {
        val maxLen = RichMarkdown.unifiedPlainText(seg.blocks).length
        val sel = segmentSelections[seg.key] ?: TextRange(maxLen)
        return TextRange(sel.start.coerceIn(0, maxLen), sel.end.coerceIn(0, maxLen))
    }

    /** Full selection inside the active text segment (supports cross-block multi-line selections). */
    val activeSegmentSelection: TextRange
        get() = activeTextSegment?.let { selectionFor(it) } ?: TextRange.Zero

    val activeBlockIndex: Int
        get() {
            val seg = activeTextSegment ?: return 0
            val sel = selectionFor(seg)
            val ranges = RichMarkdown.unifiedBlockRanges(seg.blocks)
            val (localIdx, _) = RichMarkdown.resolveUnifiedOffset(ranges, sel.end)
            return (seg.startIndex + localIdx).coerceIn(0, blocks.lastIndex.coerceAtLeast(0))
        }

    val activeBlock: RichMarkdown.RichBlock
        get() = blocks.getOrElse(activeBlockIndex) { RichMarkdown.RichBlock() }

    /** Local selection inside [activeBlock] (clamped to that block when selection spans one block). */
    val activeSelection: TextRange
        get() {
            val seg = activeTextSegment ?: return TextRange.Zero
            val sel = selectionFor(seg)
            val ranges = RichMarkdown.unifiedBlockRanges(seg.blocks)
            val (localIdx, _) = RichMarkdown.resolveUnifiedOffset(ranges, sel.end)
            val r = ranges[localIdx]
            val len = r.end - r.start
            return TextRange((sel.start - r.start).coerceIn(0, len), (sel.end - r.start).coerceIn(0, len))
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
            val seg = activeTextSegment ?: return ""
            val sel = selectionFor(seg)
            if (sel.collapsed) return ""
            return RichMarkdown.unifiedPlainText(seg.blocks).substring(sel.min, sel.max)
        }

    fun selectAllInActiveSegment() {
        val seg = activeTextSegment ?: return
        val len = RichMarkdown.unifiedPlainText(seg.blocks).length
        activeSegmentKey = seg.key
        segmentSelections[seg.key] = TextRange(0, len)
    }

    fun toggleTaskAt(blockIndex: Int) {
        val b = blocks.getOrNull(blockIndex) ?: return
        if (!b.type.isTask) return
        val nextType = if (b.type == RichMarkdown.BlockType.TASK_DONE) {
            RichMarkdown.BlockType.TASK_OPEN
        } else {
            RichMarkdown.BlockType.TASK_DONE
        }
        val next = blocks.toMutableList().also { it[blockIndex] = b.copy(type = nextType) }
        updateBlocks(next)
    }

    fun toggleInlineMark(mark: RichMarkdown.InlineMark) {
        val seg = activeTextSegment ?: return
        val sel = selectionFor(seg)
        if (sel.collapsed) {
            val current = activeMarks
            pendingMarks = if (mark in current) current - mark else current + mark
            return
        }
        pendingMarks = null
        val updated = RichMarkdown.toggleMarkAcrossSelection(seg.blocks, sel.min, sel.max, mark)
        updateSegmentBlocks(seg, updated, sel)
    }

    fun toggleBlockType(target: RichMarkdown.BlockType) {
        if (target == RichMarkdown.BlockType.DIVIDER) {
            insertDivider()
            return
        }
        if (target == RichMarkdown.BlockType.CODE) {
            insertCodeBlock()
            return
        }
        val seg = activeTextSegment
        if (seg == null) {
            val created = RichMarkdown.RichBlock(type = target)
            updateBlocks(blocks + created, focusBlockIndex = blocks.size, focusLocalOffset = 0)
            return
        }
        val sel = selectionFor(seg)
        val updated = RichMarkdown.toggleBlockTypeAcrossSelection(seg.blocks, sel.min, sel.max, target)
        updateSegmentBlocks(seg, updated, sel)
    }

    fun indentActive(delta: Int) {
        val seg = activeTextSegment ?: return
        val sel = selectionFor(seg)
        val updated = RichMarkdown.indentAcrossSelection(seg.blocks, sel.min, sel.max, delta)
        updateSegmentBlocks(seg, updated, sel)
    }

    fun insertCodeBlock(language: String = "") {
        val idx = activeBlockIndex
        val cur = blocks.getOrNull(idx)
        val next = blocks.toMutableList()
        if (cur != null && cur.type == RichMarkdown.BlockType.CODE) {
            val para = cur.copy(type = RichMarkdown.BlockType.PARAGRAPH, language = "")
            next[idx] = para
            updateBlocks(next, focusBlockIndex = idx, focusLocalOffset = para.plainText.length)
        } else if (cur != null && cur.type == RichMarkdown.BlockType.PARAGRAPH) {
            val plain = cur.plainText
            val codeBlock = cur.copy(
                type = RichMarkdown.BlockType.CODE,
                language = language,
                spans = if (plain.isEmpty()) emptyList() else listOf(RichMarkdown.RichSpan(plain)),
            )
            next[idx] = codeBlock
            updateBlocks(next, focusBlockIndex = idx, focusLocalOffset = plain.length)
        } else {
            val codeBlock = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.CODE, language = language)
            val insertAt = (idx + 1).coerceAtMost(next.size)
            next.add(insertAt, codeBlock)
            updateBlocks(next, focusBlockIndex = insertAt, focusLocalOffset = 0)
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
        updateBlocks(next, focusBlockIndex = insertAt + 1, focusLocalOffset = 0)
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
        updateBlocks(next, focusBlockIndex = insertAt + 1, focusLocalOffset = 0)
    }

    fun applyLink(url: String?, label: String?) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        if (!b.type.isEditableText || b.type == RichMarkdown.BlockType.CODE) return
        val sel = activeSelection
        val (newSpans, caret) = RichMarkdown.applyLink(b.spans, sel.min, sel.max, url, label)
        val next = blocks.toMutableList().also { it[idx] = b.copy(spans = newSpans) }
        updateBlocks(next, focusBlockIndex = idx, focusLocalOffset = caret)
    }

    fun insertNoteLink(title: String) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        if (!b.type.isEditableText || b.type == RichMarkdown.BlockType.CODE) return
        val sel = activeSelection
        val (newSpans, caret) = RichMarkdown.insertNoteLink(b.spans, sel.min, sel.max, title)
        val next = blocks.toMutableList().also { it[idx] = b.copy(spans = newSpans) }
        updateBlocks(next, focusBlockIndex = idx, focusLocalOffset = caret)
    }

    fun clearFormatting() {
        val seg = activeTextSegment ?: return
        pendingMarks = null
        val sel = selectionFor(seg)
        val updated = RichMarkdown.clearFormattingAcrossSelection(seg.blocks, sel.min, sel.max)
        updateSegmentBlocks(seg, updated, sel)
    }

    fun removeBlock(blockId: String) {
        val idx = blocks.indexOfFirst { it.id == blockId }
        if (idx < 0) return
        val next = blocks.toMutableList().also { it.removeAt(idx) }
        if (next.isEmpty()) {
            updateBlocks(listOf(RichMarkdown.RichBlock()), focusBlockIndex = 0, focusLocalOffset = 0)
        } else {
            val targetIdx = (idx - 1).coerceAtLeast(0)
            updateBlocks(next, focusBlockIndex = targetIdx, focusLocalOffset = next[targetIdx].plainText.length)
        }
    }

    /** Inserts raw Markdown snippet/template at the active cursor cleanly as rich blocks. */
    fun insertMarkdownAtCursor(markdownBlock: String) {
        val idx = activeBlockIndex
        val b = blocks.getOrNull(idx) ?: return
        val parsed = RichMarkdown.fromMarkdown(markdownBlock)
        val next = blocks.toMutableList()
        if (b.type == RichMarkdown.BlockType.PARAGRAPH && b.plainText.isEmpty()) {
            next.removeAt(idx)
            next.addAll(idx, parsed)
            val lastIdx = idx + parsed.lastIndex
            updateBlocks(next, focusBlockIndex = lastIdx, focusLocalOffset = parsed.last().plainText.length)
        } else if (parsed.size == 1 && parsed[0].type == RichMarkdown.BlockType.PARAGRAPH && b.type.isEditableText) {
            val sel = activeSelection
            val before = RichMarkdown.sliceSpans(b.spans, 0, sel.min)
            val after = RichMarkdown.sliceSpans(b.spans, sel.max, b.plainText.length)
            val merged = RichMarkdown.normalizeSpans(before + parsed[0].spans + after)
            next[idx] = b.copy(spans = merged)
            updateBlocks(next, focusBlockIndex = idx, focusLocalOffset = sel.min + parsed[0].plainText.length)
        } else {
            val insertAt = (idx + 1).coerceAtMost(next.size)
            next.addAll(insertAt, parsed)
            val lastIdx = insertAt + parsed.lastIndex
            updateBlocks(next, focusBlockIndex = lastIdx, focusLocalOffset = parsed.last().plainText.length)
        }
    }
}

@Composable
fun rememberRichEditorState(markdown: String): RichEditorState {
    val state = remember { RichEditorState(markdown) }
    state.syncFromExternal(markdown)
    return state
}

// ------------------------------------------------------------------ Unified Multi-Block VisualTransformation

private class UnifiedRichVisualTransformation(
    private val blocks: List<RichMarkdown.RichBlock>,
    private val visualMap: RichMarkdown.UnifiedVisualMap,
    private val primaryColor: Color,
    private val secondaryColor: Color,
    private val onSurface: Color,
    private val onSurfaceVariant: Color,
    private val outlineColor: Color,
    private val codeBg: Color,
    private val highlightBg: Color,
    private val noteTypo: NoteTypographyPrefs = NoteTypographyPrefs(),
    private val find: NoteFindState = NoteFindState(),
    private val findStartIndex: Int = 0,
    private val isDark: Boolean = false,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val scale = noteTypo.clampedScale
        val strongW = noteTypo.strongFontWeight
        val matchBg = findMatchBgColor(isDark)
        val activeBg = findActiveBgColor(isDark)
        val activeFg = findActiveFgColor(isDark)
        var globalMatchCursor = findStartIndex
        val built = buildAnnotatedString {
            blocks.forEachIndexed { idx, block ->
                val prefix = visualMap.prefixes.getOrElse(idx) { "" }
                val paraStyle = when (block.type) {
                    RichMarkdown.BlockType.H1 -> ParagraphStyle(lineHeight = (32f * scale).sp)
                    RichMarkdown.BlockType.H2 -> ParagraphStyle(lineHeight = (28f * scale).sp)
                    RichMarkdown.BlockType.H3 -> ParagraphStyle(lineHeight = (25f * scale).sp)
                    RichMarkdown.BlockType.H4,
                    RichMarkdown.BlockType.H5,
                    RichMarkdown.BlockType.H6 -> ParagraphStyle(lineHeight = (23f * scale).sp)
                    RichMarkdown.BlockType.BULLET,
                    RichMarkdown.BlockType.NUMBERED,
                    RichMarkdown.BlockType.TASK_OPEN,
                    RichMarkdown.BlockType.TASK_DONE -> ParagraphStyle(
                        lineHeight = (24f * scale).sp,
                        textIndent = TextIndent(restLine = (16 + block.indent * 12).sp),
                    )
                    RichMarkdown.BlockType.QUOTE -> ParagraphStyle(
                        lineHeight = (24f * scale).sp,
                        textIndent = TextIndent(restLine = 14.sp),
                    )
                    RichMarkdown.BlockType.CODE -> ParagraphStyle(lineHeight = (20f * scale).sp)
                    else -> ParagraphStyle(lineHeight = (24f * scale).sp)
                }

                val pStart = length
                // Prefix (bullet, number, checkbox glyph, quote bar, divider)
                if (prefix.isNotEmpty()) {
                    val prefixStyle = when (block.type) {
                        RichMarkdown.BlockType.BULLET -> SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)
                        RichMarkdown.BlockType.NUMBERED -> SpanStyle(color = primaryColor, fontWeight = FontWeight.SemiBold)
                        RichMarkdown.BlockType.TASK_OPEN -> SpanStyle(color = primaryColor, fontWeight = FontWeight.Medium)
                        RichMarkdown.BlockType.TASK_DONE -> SpanStyle(color = secondaryColor, fontWeight = FontWeight.Medium)
                        RichMarkdown.BlockType.QUOTE -> SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)
                        RichMarkdown.BlockType.DIVIDER -> SpanStyle(color = outlineColor)
                        else -> SpanStyle()
                    }
                    pushStyle(prefixStyle)
                    append(prefix)
                    pop()
                }

                val contentStart = length
                if (block.type != RichMarkdown.BlockType.DIVIDER) {
                    val headingWeight = FontWeight((noteTypo.clampedWeight + 200).coerceIn(600, 800))
                    val blockBaseStyle = when (block.type) {
                        RichMarkdown.BlockType.H1 -> SpanStyle(
                            fontSize = (26f * scale).sp,
                            fontWeight = headingWeight,
                            fontFamily = EditorialSerifFont,
                            color = onSurface,
                        )
                        RichMarkdown.BlockType.H2 -> SpanStyle(
                            fontSize = (22f * scale).sp,
                            fontWeight = headingWeight,
                            fontFamily = EditorialSerifFont,
                            color = onSurface,
                        )
                        RichMarkdown.BlockType.H3 -> SpanStyle(
                            fontSize = (19f * scale).sp,
                            fontWeight = headingWeight,
                            fontFamily = EditorialSerifFont,
                            color = onSurface,
                        )
                        RichMarkdown.BlockType.H4,
                        RichMarkdown.BlockType.H5,
                        RichMarkdown.BlockType.H6 -> SpanStyle(
                            fontSize = (17f * scale).sp,
                            fontWeight = headingWeight,
                            fontFamily = EditorialSerifFont,
                            color = onSurface,
                        )
                        RichMarkdown.BlockType.QUOTE -> SpanStyle(
                            fontStyle = FontStyle.Italic,
                            color = onSurfaceVariant,
                        )
                        RichMarkdown.BlockType.CODE -> SpanStyle(
                            fontFamily = EditorialMonoFont,
                            fontSize = (13.5f * scale).sp,
                            background = codeBg,
                            color = onSurface,
                        )
                        RichMarkdown.BlockType.TASK_DONE -> SpanStyle(
                            color = onSurfaceVariant,
                            textDecoration = TextDecoration.LineThrough,
                        )
                        else -> SpanStyle(color = onSurface)
                    }

                    pushStyle(blockBaseStyle)
                    if (block.type == RichMarkdown.BlockType.CODE) {
                        append(block.plainText)
                    } else {
                        for (span in block.spans) {
                            val decos = mutableListOf<TextDecoration>()
                            if (RichMarkdown.InlineMark.UNDERLINE in span.marks || span.linkUrl != null) {
                                decos += TextDecoration.Underline
                            }
                            if (RichMarkdown.InlineMark.STRIKE in span.marks || block.type == RichMarkdown.BlockType.TASK_DONE) {
                                decos += TextDecoration.LineThrough
                            }
                            val inlineStyle = SpanStyle(
                                fontWeight = when {
                                    RichMarkdown.InlineMark.BOLD in span.marks -> strongW
                                    span.noteLink != null -> strongW
                                    else -> null
                                },
                                fontStyle = if (RichMarkdown.InlineMark.ITALIC in span.marks) FontStyle.Italic else null,
                                fontFamily = if (RichMarkdown.InlineMark.CODE in span.marks) EditorialMonoFont else null,
                                background = when {
                                    RichMarkdown.InlineMark.HIGHLIGHT in span.marks -> highlightBg
                                    RichMarkdown.InlineMark.CODE in span.marks -> codeBg
                                    span.noteLink != null -> primaryColor.copy(alpha = 0.13f)
                                    else -> Color.Unspecified
                                },
                                color = when {
                                    span.linkUrl != null || span.noteLink != null -> primaryColor
                                    RichMarkdown.InlineMark.CODE in span.marks -> primaryColor
                                    else -> Color.Unspecified
                                },
                                textDecoration = if (decos.isEmpty()) null else TextDecoration.combine(decos),
                            )
                            pushStyle(inlineStyle)
                            append(span.text)
                            pop()
                        }
                    }
                    pop()
                    // Overlay in-note find highlights on this block's rendered text without changing offsets.
                    if (find.active && block.plainText.isNotEmpty()) {
                        val hits = EditingTools.findMatches(block.plainText, find.query, find.options)
                        hits.forEach { range ->
                            val isCurrent = globalMatchCursor == find.activeIndex
                            val hStyle = if (isCurrent) {
                                SpanStyle(background = activeBg, color = activeFg, fontWeight = FontWeight.SemiBold)
                            } else {
                                SpanStyle(background = matchBg)
                            }
                            val hs = (contentStart + range.first).coerceIn(0, length)
                            val he = (contentStart + range.last + 1).coerceIn(hs, length)
                            if (he > hs) addStyle(hStyle, hs, he)
                            globalMatchCursor++
                        }
                    }
                }

                val pEnd = length
                if (pEnd > pStart) {
                    addStyle(paraStyle, pStart, pEnd)
                }
                if (idx < blocks.lastIndex) {
                    append("\n")
                }
            }
        }

        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val idx = offset.coerceIn(0, visualMap.origToTrans.lastIndex)
                return visualMap.origToTrans[idx].coerceIn(0, built.length)
            }

            override fun transformedToOriginal(offset: Int): Int {
                val idx = offset.coerceIn(0, visualMap.transToOrig.lastIndex)
                return visualMap.transToOrig[idx].coerceIn(0, text.length)
            }
        }
        return TransformedText(built, mapping)
    }
}

// ------------------------------------------------------------------ RichMarkdownEditor Composable

/**
 * Unified WYSIWYG Rich-Text Markdown editor.
 * Renders all contiguous headings, paragraphs, bullets, numbered lists, task checkboxes, quotes,
 * code, and dividers inside a SINGLE [BasicTextField] so Android's native multi-line selection
 * handles, Select All, Cut/Copy/Paste, and Delete work seamlessly across the entire note.
 */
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
    slashTemplates: List<Pair<String, String>> = emptyList(),
    slashSnippets: List<KnowledgeTools.TextSnippet> = emptyList(),
    onSaveSnippet: ((KnowledgeTools.TextSnippet) -> Unit)? = null,
    onSelectionChange: ((TextRange) -> Unit)? = null,
    findStartIndex: Int = 0,
    onActiveFindY: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    state.attachEmitter(onValueChange)
    state.syncFromExternal(value)

    val isDark = LocalIsDarkTheme.current
    val noteTypo = LocalNoteTypography.current
    val find = LocalNoteFind.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineColor = MaterialTheme.colorScheme.outline
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val highlightBg = if (isDark) Color(0x55F5C542) else Color(0x66F5C542)

    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var showTemplateDialog by remember { mutableStateOf(false) }
    var showSnippetDialog by remember { mutableStateOf(false) }
    var slashTriggerNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.focusRequest) {
        val req = state.focusRequest ?: return@LaunchedEffect
        focusRequesters[req.first]?.let { runCatching { it.requestFocus() } }
        state.focusRequest = null
    }

    val activeIdx = state.activeBlockIndex
    val activeBlock = state.blocks.getOrNull(activeIdx)
    val activePlain = activeBlock?.plainText.orEmpty()
    val activeSel = state.activeSelection
    val activeSegSel = state.activeSegmentSelection

    // Report selection range back to NoteDetailScreen (for AI actions on selected text)
    LaunchedEffect(activeSegSel, value) {
        if (onSelectionChange != null) {
            val selectedText = state.selectedPlainText
            if (selectedText.isEmpty()) {
                onSelectionChange(TextRange.Zero)
            } else {
                val pos = value.indexOf(selectedText)
                onSelectionChange(if (pos >= 0) TextRange(pos, pos + selectedText.length) else TextRange.Zero)
            }
        }
    }

    val linkQuery = remember(activeBlock?.id, activePlain, activeSel, activeSegSel) {
        if (activeBlock != null && activeBlock.type != RichMarkdown.BlockType.CODE && activeSegSel.collapsed) {
            NoteLinks.activeLinkQuery(activePlain, activeSel.end)
        } else {
            null
        }
    }
    val slashQuery = remember(activeBlock?.id, activePlain, activeSel, activeSegSel, slashTriggerNonce) {
        if (activeBlock != null && activeBlock.type != RichMarkdown.BlockType.CODE && activeSegSel.collapsed) {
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
        state.updateBlocks(next, focusBlockIndex = activeIdx, focusLocalOffset = q.start + title.trim().length)
    }

    fun runSlashCommand(cmd: CaptureTools.SlashCommand) {
        val b = activeBlock ?: return
        val q = slashQuery ?: return
        val before = RichMarkdown.sliceSpans(b.spans, 0, q.start)
        val after = RichMarkdown.sliceSpans(b.spans, activeSel.end, activePlain.length)
        val strippedSpans = RichMarkdown.normalizeSpans(before + after)
        val beforePlain = before.joinToString("") { it.text }
        val next = state.blocks.toMutableList()
        next[activeIdx] = b.copy(spans = strippedSpans)

        when (cmd.id) {
            "heading", "checklist", "quote" -> {
                val targetType = when (cmd.id) {
                    "heading" -> RichMarkdown.BlockType.H2
                    "checklist" -> RichMarkdown.BlockType.TASK_OPEN
                    else -> RichMarkdown.BlockType.QUOTE
                }
                if (beforePlain.isNotBlank()) {
                    next[activeIdx] = b.copy(spans = RichMarkdown.normalizeSpans(before))
                    next.add(activeIdx + 1, RichMarkdown.RichBlock(type = targetType, spans = RichMarkdown.normalizeSpans(after)))
                    state.updateBlocks(next, focusBlockIndex = activeIdx + 1, focusLocalOffset = 0)
                } else {
                    next[activeIdx] = next[activeIdx].copy(type = targetType, indent = 0)
                    state.updateBlocks(next, focusBlockIndex = activeIdx, focusLocalOffset = q.start)
                }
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
                state.updateBlocks(next, focusBlockIndex = activeIdx, focusLocalOffset = q.start)
                showTemplateDialog = true
            }
            "snippet" -> {
                state.updateBlocks(next, focusBlockIndex = activeIdx, focusLocalOffset = q.start)
                showSnippetDialog = true
            }
            else -> {
                val res = CaptureTools.applySlash(cmd.id, activePlain, q.start, activeSel.end)
                val inserted = res.text.substring(q.start, res.cursor)
                val merged = RichMarkdown.normalizeSpans(before + RichMarkdown.RichSpan(inserted) + after)
                next[activeIdx] = b.copy(spans = merged)
                state.updateBlocks(next, focusBlockIndex = activeIdx, focusLocalOffset = q.start + inserted.length)
            }
        }
        slashTriggerNonce++
    }

    val segments = state.segments
    val primaryTextSegKey = state.activeTextSegment?.key
    val segmentFindBounds = remember(segments, find.query, find.options, findStartIndex) {
        var cursor = findStartIndex
        segments.map { seg ->
            val start = cursor
            if (find.active) {
                cursor += when (seg) {
                    is RichEditorSegment.TableSegment -> seg.block.rows.sumOf { row ->
                        row.sumOf { cell ->
                            EditingTools.findMatches(
                                RichMarkdown.parseInlineSpans(cell).joinToString("") { it.text },
                                find.query,
                                find.options,
                            ).size
                        }
                    }
                    is RichEditorSegment.TextSegment -> seg.blocks.sumOf { b ->
                        if (b.type == RichMarkdown.BlockType.DIVIDER) 0
                        else EditingTools.findMatches(b.plainText, find.query, find.options).size
                    }
                }
            }
            start to cursor
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("rich_markdown_editor"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        segments.forEachIndexed { segIdx, seg ->
            val (segFindStart, segFindEnd) = segmentFindBounds.getOrElse(segIdx) { findStartIndex to findStartIndex }
            when (seg) {
                is RichEditorSegment.TableSegment -> {
                    val block = seg.block
                    val tableHasActive = find.active && find.activeIndex in segFindStart until segFindEnd
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, outlineColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { m ->
                                if (tableHasActive && onActiveFindY != null) {
                                    m.onGloballyPositioned { onActiveFindY(it.positionInParent().y.roundToInt()) }
                                } else m
                            }
                            .testTag("rich_table_${seg.blockIndex}"),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Table",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = onSurfaceVariant,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        onClick = { onEditTable(block.id, block.rows) },
                                        modifier = Modifier.testTag("rich_edit_table_${seg.blockIndex}"),
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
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
                            MarkdownTable(rows = block.rows, find = find, findStartIndex = segFindStart)
                        }
                    }
                }

                is RichEditorSegment.TextSegment -> {
                    val segPlain = remember(seg.blocks) { RichMarkdown.unifiedPlainText(seg.blocks) }
                    val visualMap = remember(seg.blocks) { RichMarkdown.buildUnifiedVisualMap(seg.blocks) }
                    val visual = remember(seg.blocks, visualMap, primaryColor, secondaryColor, onSurface, onSurfaceVariant, outlineColor, codeBg, highlightBg, noteTypo, find, segFindStart, isDark) {
                        UnifiedRichVisualTransformation(
                            blocks = seg.blocks,
                            visualMap = visualMap,
                            primaryColor = primaryColor,
                            secondaryColor = secondaryColor,
                            onSurface = onSurface,
                            onSurfaceVariant = onSurfaceVariant,
                            outlineColor = outlineColor,
                            codeBg = codeBg,
                            highlightBg = highlightBg,
                            noteTypo = noteTypo,
                            find = find,
                            findStartIndex = segFindStart,
                            isDark = isDark,
                        )
                    }
                    val sel = state.selectionFor(seg)
                    val requester = focusRequesters.getOrPut(seg.key) { FocusRequester() }
                    var textLayout by remember(seg.key) { mutableStateOf<TextLayoutResult?>(null) }
                    var segTopY by remember(seg.key) { mutableIntStateOf(0) }
                    val isPrimary = seg.key == primaryTextSegKey || (primaryTextSegKey == null && segIdx == 0)

                    LaunchedEffect(find, segFindStart, segFindEnd, textLayout, segTopY) {
                        if (onActiveFindY != null && find.active && find.activeIndex in segFindStart until segFindEnd) {
                            val layout = textLayout ?: return@LaunchedEffect
                            var cursor = segFindStart
                            val blockRanges = RichMarkdown.unifiedBlockRanges(seg.blocks)
                            seg.blocks.forEachIndexed { bIdx, b ->
                                if (b.type != RichMarkdown.BlockType.DIVIDER && b.plainText.isNotEmpty()) {
                                    val hits = EditingTools.findMatches(b.plainText, find.query, find.options)
                                    hits.forEach { range ->
                                        if (cursor == find.activeIndex) {
                                            val origOff = (blockRanges.getOrNull(bIdx)?.start ?: 0) + range.first
                                            val transOff = visualMap.origToTrans.getOrNull(origOff.coerceIn(0, visualMap.origToTrans.lastIndex)) ?: 0
                                            val box = runCatching { layout.getBoundingBox(transOff.coerceIn(0, (layout.layoutInput.text.length - 1).coerceAtLeast(0))) }.getOrNull()
                                            onActiveFindY(segTopY + (box?.top?.roundToInt() ?: 0))
                                        }
                                        cursor++
                                    }
                                }
                            }
                        }
                    }

                    fun handleBackspaceAtLineStart(): Boolean {
                        if (!sel.collapsed) return false
                        val ranges = RichMarkdown.unifiedBlockRanges(seg.blocks)
                        val (localIdx, localOff) = RichMarkdown.resolveUnifiedOffset(ranges, sel.start)
                        if (localOff != 0) return false
                        val b = seg.blocks[localIdx]
                        if (b.indent > 0) {
                            val updated = seg.blocks.toMutableList().also { it[localIdx] = b.copy(indent = b.indent - 1) }
                            state.updateSegmentBlocks(seg, updated, sel)
                            return true
                        }
                        if (b.type != RichMarkdown.BlockType.PARAGRAPH) {
                            val updated = seg.blocks.toMutableList().also { it[localIdx] = b.copy(type = RichMarkdown.BlockType.PARAGRAPH, indent = 0) }
                            state.updateSegmentBlocks(seg, updated, sel)
                            return true
                        }
                        return false
                    }

                    BasicTextField(
                        value = TextFieldValue(segPlain, sel),
                        onValueChange = { tfv ->
                            state.activeSegmentKey = seg.key
                            if (tfv.text == segPlain) {
                                state.segmentSelections[seg.key] = tfv.selection
                                return@BasicTextField
                            }
                            val res = RichMarkdown.applyUnifiedEdit(
                                blocks = seg.blocks,
                                newPlain = tfv.text,
                                newCursor = tfv.selection.end,
                                pendingMarks = state.pendingMarks,
                            )
                            if (res.consumedPendingMarks) state.pendingMarks = null
                            state.updateSegmentBlocks(seg, res.blocks, TextRange(res.cursorOffset))
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = onSurface).withNoteTypography(noteTypo),
                        cursorBrush = SolidColor(primaryColor),
                        visualTransformation = visual,
                        keyboardOptions = keyboardOptions,
                        onTextLayout = { textLayout = it },
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = if (segments.size == 1) 160.dp else 44.dp),
                            ) {
                                if (segPlain.isEmpty() && seg.blocks.size == 1 && seg.blocks[0].type == RichMarkdown.BlockType.PARAGRAPH && segIdx == 0) {
                                    Text(
                                        text = "Start writing…  ·  [[ to link a note, / for tools",
                                        style = MaterialTheme.typography.bodyLarge.withNoteTypography(noteTypo),
                                        color = onSurfaceVariant.copy(alpha = 0.65f),
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { segTopY = it.positionInParent().y.roundToInt() }
                            .focusRequester(requester)
                            .onFocusChanged {
                                if (it.isFocused) {
                                    state.activeSegmentKey = seg.key
                                    state.pendingMarks = null
                                }
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Backspace) {
                                    handleBackspaceAtLineStart()
                                } else {
                                    false
                                }
                            }
                            // Tap directly on a "☐ " or "☑ " prefix to toggle the task in place without disturbing drag selection.
                            .pointerInput(visualMap.taskPrefixHits, seg.startIndex) {
                                if (visualMap.taskPrefixHits.isEmpty()) return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                                    val up = waitForUpOrCancellation(pass = PointerEventPass.Final)
                                    if (up != null && (up.position - down.position).getDistance() < viewConfiguration.touchSlop) {
                                        val layout = textLayout ?: return@awaitEachGesture
                                        val offset = layout.getOffsetForPosition(up.position)
                                        val hit = visualMap.taskPrefixHits.firstOrNull { offset in it.transStart until it.transEnd }
                                        if (hit != null) {
                                            state.toggleTaskAt(seg.startIndex + hit.blockIndex)
                                        }
                                    }
                                }
                            }
                            .testTag(if (isPrimary) "note_body_input" else "rich_segment_$segIdx"),
                    )
                }
            }
        }

        // Tapping empty space below focuses the end of the last text segment (or adds a trailing paragraph after a table).
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .semantics { contentDescription = "Continue writing" }
                .clickable {
                    val last = state.blocks.lastOrNull()
                    if (last != null && last.type != RichMarkdown.BlockType.TABLE) {
                        state.updateBlocks(state.blocks, focusBlockIndex = state.blocks.lastIndex, focusLocalOffset = last.plainText.length)
                    } else {
                        val para = RichMarkdown.RichBlock(type = RichMarkdown.BlockType.PARAGRAPH)
                        state.updateBlocks(state.blocks + para, focusBlockIndex = state.blocks.size, focusLocalOffset = 0)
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
            t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true) || t.startsWith("mailto:", ignoreCase = true) -> t
            else -> "https://$t"
        }
    }
    val valid = normalizedUrl.isNotEmpty() && RichMarkdown.isSafeLinkUrl(normalizedUrl)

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
                    label = { Text("Display text (optional)") },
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
