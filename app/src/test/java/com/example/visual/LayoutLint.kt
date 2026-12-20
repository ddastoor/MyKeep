package com.example.visual

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult

/**
 * Semantic layout checks that catch the breakages a screenshot reviewer would flag, without
 * needing pixel baselines (so parallel UI work doesn't churn them):
 *
 *  - STACKED_TEXT: a text squeezed so narrow it renders roughly one letter per line.
 *  - CLIPPED_TEXT: text that overflows its box without an ellipsis (cut off mid-glyph).
 *  - OFFSCREEN_ACTION: a clickable pushed outside the window, where no scroll container can reach it.
 *  - SQUEEZED_ACTION: a clickable crushed to a sliver (or zero width) by its siblings.
 *  - UNLABELLED_ACTION: a clickable with no text or content description in it, so a screen reader
 *    can only announce "button" (switches and checkboxes are left to the row they sit in).
 */
object LayoutLint {

    data class Violation(val rule: String, val detail: String) {
        override fun toString() = "$rule: $detail"
    }

    fun check(root: SemanticsNode): List<Violation> {
        val window = root.boundsInRoot
        val out = mutableListOf<Violation>()
        fun visit(node: SemanticsNode, scrollX: Boolean, scrollY: Boolean) {
            val cfg = node.config
            val hScroll = scrollX || cfg.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
            val vScroll = scrollY || cfg.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null ||
                cfg.getOrNull(SemanticsProperties.CollectionInfo) != null
            val b = node.boundsInRoot
            val text = cfg.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

            if (text.isNotBlank() && b.width > 0f && b.height > 0f) {
                val layout = textLayout(node)
                if (layout != null) {
                    val longestWord = text.split(Regex("\\s+")).maxOf { it.length }
                    val avgCharsPerLine = text.length.toFloat() / layout.lineCount
                    if (layout.lineCount >= 3 && longestWord >= 4 && avgCharsPerLine < 5f) {
                        out += Violation("STACKED_TEXT", "\"${text.take(40)}\" wraps to ${layout.lineCount} lines in ${b.width.toInt()}px")
                    }
                    val ellipsized = (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
                    // Ignore sub-pixel/line-height rounding; flag real cut-offs only (width, or more than
                    // a third of a line of height).
                    val lineH = layout.multiParagraph.height / layout.lineCount
                    val heightOverflow = layout.multiParagraph.height - layout.size.height > lineH / 3f
                    val widthOverflow = (0 until layout.lineCount).any {
                        layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 2f
                    }
                    if ((heightOverflow || widthOverflow) && !ellipsized && !hScroll && !vScroll) {
                        out += Violation("CLIPPED_TEXT", "\"${text.take(40)}\" overflows its ${b.width.toInt()}x${b.height.toInt()}px box")
                    }
                }
            }

            if (cfg.getOrNull(SemanticsActions.OnClick) != null && b.width > 0f && !hScroll && !vScroll) {
                val outside = b.left >= window.right - 1f || b.right <= window.left + 1f ||
                    b.right > window.right + 2f || b.left < window.left - 2f
                if (outside && !isHidden(b, window)) {
                    val label = describe(node)
                    out += Violation("OFFSCREEN_ACTION", "$label at x=${b.left.toInt()}..${b.right.toInt()} (window ${window.right.toInt()}px)")
                }
            }
            // Items cut by the window edge (e.g. a chip peeking out of a scrolling row) are fine.
            val touchesEdge = b.right >= window.right - 1f || b.left <= window.left + 1f
            if (cfg.getOrNull(SemanticsActions.OnClick) != null && b.height > 0f && !isHidden(b, window) &&
                !touchesEdge && b.width < b.height * 0.4f
            ) {
                out += Violation("SQUEEZED_ACTION", "${describe(node)} is ${b.width.toInt()}x${b.height.toInt()}px")
            }
            if (cfg.getOrNull(SemanticsActions.OnClick) != null && b.width > 0f && b.height > 0f && !isHidden(b, window) &&
                cfg.getOrNull(SemanticsProperties.ToggleableState) == null && cfg.getOrNull(SemanticsProperties.Selected) == null &&
                !hasLabel(node)
            ) {
                out += Violation("UNLABELLED_ACTION", "${describe(node)} at ${b.left.toInt()},${b.top.toInt()} (${b.width.toInt()}x${b.height.toInt()}px) has no text or content description")
            }
            node.children.forEach { visit(it, hScroll, vScroll) }
        }
        visit(root, scrollX = false, scrollY = false)
        return out.distinctBy { it.toString() }
    }

    /** Nodes entirely left of the window belong to a closed modal drawer; ignore them. */
    private fun isHidden(b: Rect, window: Rect) = b.right <= window.left + 1f

    private fun textLayout(node: SemanticsNode): TextLayoutResult? {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult) ?: return null
        action.action?.invoke(results)
        return results.firstOrNull()
    }

    /** True when [node] or anything inside it gives a screen reader something to say. */
    private fun hasLabel(node: SemanticsNode): Boolean {
        val c = node.config
        if (!c.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty()) return true
        if (c.getOrNull(SemanticsProperties.Text)?.any { it.text.isNotBlank() } == true) return true
        if (c.getOrNull(SemanticsProperties.EditableText) != null) return true
        if (c.getOrNull(SemanticsProperties.StateDescription)?.isNotBlank() == true) return true
        return node.children.any { hasLabel(it) }
    }

    private fun describe(node: SemanticsNode): String {
        val cfg = node.config
        val tag = cfg.getOrNull(SemanticsProperties.TestTag)
        val desc = cfg.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        val text = cfg.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        return tag ?: desc ?: text ?: "node#${node.id}"
    }
}
