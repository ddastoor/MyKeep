package com.example.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import kotlin.math.roundToInt

/**
 * Device-local note typography settings shared between Settings sliders, NoteDetailScreen
 * (READ & EDIT), MarkdownReader, RichMarkdownEditor, and HomeScreen card previews.
 * App chrome (top bars, drawers, chips, dialogs) intentionally stays at default scale/weight.
 */
data class NoteTypographyPrefs(
    val fontScale: Float = DEFAULT_FONT_SCALE,
    val fontWeight: Int = DEFAULT_FONT_WEIGHT,
) {
    val clampedScale: Float get() = clampFontScale(fontScale)
    val clampedWeight: Int get() = clampFontWeight(fontWeight)
    val isDefault: Boolean get() = clampedScale == DEFAULT_FONT_SCALE && clampedWeight == DEFAULT_FONT_WEIGHT
    val baseFontWeight: FontWeight get() = FontWeight(clampedWeight)
    val strongFontWeight: FontWeight get() = FontWeight((clampedWeight + 200).coerceAtMost(800))

    companion object {
        const val MIN_FONT_SCALE = 0.80f
        const val MAX_FONT_SCALE = 1.60f
        const val FONT_SCALE_STEP = 0.05f
        const val DEFAULT_FONT_SCALE = 1.00f

        const val MIN_FONT_WEIGHT = 400
        const val MAX_FONT_WEIGHT = 700
        const val FONT_WEIGHT_STEP = 100
        const val DEFAULT_FONT_WEIGHT = 400

        /** Snaps [scale] to the nearest 5% step inside [0.80, 1.60]. */
        fun clampFontScale(scale: Float): Float {
            if (scale.isNaN() || scale.isInfinite()) return DEFAULT_FONT_SCALE
            val clamped = scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
            return ((clamped / FONT_SCALE_STEP).roundToInt() * FONT_SCALE_STEP)
                .coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        }

        /** Snaps [weight] to the nearest valid weight in {400, 500, 600, 700}. */
        fun clampFontWeight(weight: Int): Int {
            val clamped = weight.coerceIn(MIN_FONT_WEIGHT, MAX_FONT_WEIGHT)
            return (((clamped - MIN_FONT_WEIGHT) + FONT_WEIGHT_STEP / 2) / FONT_WEIGHT_STEP) * FONT_WEIGHT_STEP + MIN_FONT_WEIGHT
        }

        fun scalePercentLabel(scale: Float): String = "${(clampFontScale(scale) * 100f).roundToInt()}%"

        fun weightLabel(weight: Int): String = when (clampFontWeight(weight)) {
            400 -> "Normal"
            500 -> "Medium"
            600 -> "Semi-bold"
            700 -> "Bold"
            else -> "Normal"
        }
    }
}

val LocalNoteTypography = compositionLocalOf { NoteTypographyPrefs() }

/** Applies [prefs] scale and boldness to a note text style while preserving strong weight hierarchy. */
fun TextStyle.withNoteTypography(prefs: NoteTypographyPrefs, emphasizeBold: Boolean = false): TextStyle {
    if (prefs.isDefault && !emphasizeBold) return this
    val scale = prefs.clampedScale
    val baseW = prefs.clampedWeight
    val existingW = fontWeight?.weight ?: 400
    val targetWeight = when {
        emphasizeBold -> (baseW + 200).coerceAtMost(800)
        existingW >= 600 -> maxOf(existingW, (baseW + 100).coerceAtMost(800))
        existingW >= 500 -> maxOf(existingW, (baseW + 100).coerceAtMost(800))
        else -> baseW
    }
    return copy(
        fontSize = if (fontSize.isSpecified) fontSize * scale else TextUnit.Unspecified,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else TextUnit.Unspecified,
        fontWeight = FontWeight(targetWeight),
    )
}
