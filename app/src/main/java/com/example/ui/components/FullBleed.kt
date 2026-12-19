package com.example.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp

/**
 * Lets a horizontally scrolling row bleed through its parent's [horizontal] padding to the screen
 * edges, so items scroll off the edge of the screen instead of being cut at an invisible margin.
 * Pair it with `padding(horizontal = …)` *inside* the scroll modifier to keep the first item aligned.
 */
fun Modifier.bleedHorizontally(horizontal: Dp): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val extra = horizontal.roundToPx() * 2
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}
