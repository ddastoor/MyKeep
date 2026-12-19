package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * True when the window is too narrow, at the user's current font scale, to lay out content that
 * needs [comfortableWidthDp] at 100% text size. Screens use it to fold secondary actions into
 * menus instead of squeezing text into one-letter-wide columns.
 */
@Composable
fun isTextCramped(comfortableWidthDp: Int): Boolean {
    val widthDp = LocalConfiguration.current.screenWidthDp
    val fontScale = LocalDensity.current.fontScale
    return widthDp < comfortableWidthDp * fontScale
}

/** Max width for reading/editing columns on wide screens: roughly 70 characters of body text. */
val ReadingMaxWidth = 720.dp

/** Max width for settings-style screens made of stacked cards. */
val FormMaxWidth = 760.dp
