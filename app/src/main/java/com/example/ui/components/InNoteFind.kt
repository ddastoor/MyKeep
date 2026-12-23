package com.example.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.example.domain.EditingTools

/**
 * Active in-note find query shared across READ mode (Title, MarkdownReader, Checklists) and
 * EDIT mode (Title, RichMarkdownEditor, Raw Markdown, Checklists).
 */
data class NoteFindState(
    val query: String = "",
    val options: EditingTools.FindOptions = EditingTools.FindOptions(),
    val activeIndex: Int = 0,
) {
    val active: Boolean get() = query.isNotEmpty()
}

val LocalNoteFind = compositionLocalOf { NoteFindState() }

internal fun findMatchBgColor(isDark: Boolean): Color =
    if (isDark) Color(0x88FBBF24) else Color(0x88F59E0B)

internal fun findActiveBgColor(isDark: Boolean): Color =
    if (isDark) Color(0xFFE07A5F) else Color(0xFFB85D3B)

internal fun findActiveFgColor(isDark: Boolean): Color =
    if (isDark) Color(0xFF1A1512) else Color.White

/**
 * Overlays amber (all matches) and terracotta (active match) highlights onto [base] without altering
 * its text length or existing spans. Returns the highlighted string and the number of matches applied.
 */
internal fun applyFindHighlights(
    base: AnnotatedString,
    find: NoteFindState,
    startGlobalIndex: Int,
    isDark: Boolean,
): Pair<AnnotatedString, Int> {
    if (!find.active || base.text.isEmpty()) return base to 0
    val matches = EditingTools.findMatches(base.text, find.query, find.options)
    if (matches.isEmpty()) return base to 0
    val matchBg = findMatchBgColor(isDark)
    val activeBg = findActiveBgColor(isDark)
    val activeFg = findActiveFgColor(isDark)
    val highlighted = buildAnnotatedString {
        append(base)
        matches.forEachIndexed { localIdx, range ->
            val globalIdx = startGlobalIndex + localIdx
            val isCurrent = globalIdx == find.activeIndex
            val style = if (isCurrent) {
                SpanStyle(background = activeBg, color = activeFg, fontWeight = FontWeight.SemiBold)
            } else {
                SpanStyle(background = matchBg)
            }
            addStyle(style, range.first, (range.last + 1).coerceAtMost(base.length))
        }
    }
    return highlighted to matches.size
}

/**
 * [VisualTransformation] that highlights find matches inside editable [OutlinedTextField] and
 * [BasicTextField] inputs (Title, Raw Markdown, Checklist items) without modifying text or cursor offsets.
 */
internal class FindHighlightVisualTransformation(
    private val find: NoteFindState,
    private val startGlobalIndex: Int,
    private val isDark: Boolean,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (!find.active || text.text.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val (highlighted, _) = applyFindHighlights(text, find, startGlobalIndex, isDark)
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}
