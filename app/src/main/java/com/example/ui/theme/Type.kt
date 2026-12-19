package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.example.R

/*
 * Real static cuts of each family (Latin + Latin Extended, OFL licensed, see assets/licenses).
 * The previous build shipped a single Regular file per family, so every "SemiBold" or "Bold"
 * heading was synthesised by smearing the Regular outlines.
 */

/** Newsreader (optical size 20) for titles: an editorial serif, like a printed notebook. */
val EditorialSerifFont = FontFamily(
    Font(R.font.newsreader_regular, FontWeight.Normal),
    Font(R.font.newsreader_italic, FontWeight.Normal, FontStyle.Italic),
    Font(R.font.newsreader_medium, FontWeight.Medium),
    Font(R.font.newsreader_semibold, FontWeight.SemiBold),
    Font(R.font.newsreader_semibold, FontWeight.Bold),
)

/** Plus Jakarta Sans for reading, controls and labels. */
val EditorialSansFont = FontFamily(
    Font(R.font.plus_jakarta_sans_regular, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_italic, FontWeight.Normal, FontStyle.Italic),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold),
)

/** JetBrains Mono, reserved for code, the READ/EDIT status strip and machine-ish metadata. */
val EditorialMonoFont = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_medium, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono_medium, FontWeight.Bold),
)

/** Even leading above and below each line, so text sits centred in chips and buttons. */
private val CenteredLineHeight = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

private fun serif(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = EditorialSerifFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
    lineHeightStyle = CenteredLineHeight,
    lineBreak = LineBreak.Heading,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

private fun sans(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0, paragraph: Boolean = false) = TextStyle(
    fontFamily = EditorialSansFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
    lineHeightStyle = CenteredLineHeight,
    lineBreak = if (paragraph) LineBreak.Paragraph else LineBreak.Simple,
    hyphens = Hyphens.None,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

/**
 * One modular scale (~1.2 ratio) across the app:
 * serif display/headline/titleLarge for note and screen titles, sans for everything you read or tap.
 */
val Typography = Typography(
    displayLarge = serif(48, 56, FontWeight.Normal, -0.8),
    displayMedium = serif(40, 48, FontWeight.Normal, -0.6),
    displaySmall = serif(32, 40, FontWeight.Medium, -0.4),
    headlineLarge = serif(30, 38, FontWeight.Medium, -0.3),
    headlineMedium = serif(26, 34, FontWeight.Medium, -0.2),
    headlineSmall = serif(22, 30, FontWeight.Medium, -0.1),
    titleLarge = serif(20, 26, FontWeight.Medium),
    titleMedium = sans(16, 22, FontWeight.SemiBold, 0.1),
    titleSmall = sans(14, 20, FontWeight.SemiBold, 0.1),
    bodyLarge = sans(16, 25, FontWeight.Normal, paragraph = true),
    bodyMedium = sans(14, 21, FontWeight.Normal, paragraph = true),
    bodySmall = sans(12, 17, FontWeight.Normal, 0.1, paragraph = true),
    labelLarge = sans(14, 20, FontWeight.SemiBold, 0.1),
    labelMedium = sans(12, 16, FontWeight.SemiBold, 0.3),
    labelSmall = sans(11, 16, FontWeight.Medium, 0.4),
)

/** Monospace styles for the few places that deliberately look "technical". */
object MonoText {
    val status = TextStyle(
        fontFamily = EditorialMonoFont,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    val code = TextStyle(
        fontFamily = EditorialMonoFont,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
}
