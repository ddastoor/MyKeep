package com.example.ui.theme

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The app's switch: Material 3's, with an "off" state that reads as off rather than disabled.
 * Stock M3 draws the off thumb and border in `outline`, which in the paper palette is a pale hairline,
 * so an off switch looked greyed out. Same signature as material3.Switch, so screens import this one.
 */
@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SwitchColors = myKeepSwitchColors(),
    interactionSource: MutableInteractionSource? = null,
) = androidx.compose.material3.Switch(checked, onCheckedChange, modifier, thumbContent, enabled, colors, interactionSource)

@Composable
fun myKeepSwitchColors(): SwitchColors {
    val c = MaterialTheme.colorScheme
    return SwitchDefaults.colors(
        uncheckedThumbColor = c.onSurfaceVariant,
        uncheckedBorderColor = c.onSurfaceVariant,
        uncheckedTrackColor = c.surfaceContainerHighest,
    )
}
