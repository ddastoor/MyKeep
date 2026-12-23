package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.ui.theme.NoteTypographyPrefs
import com.example.ui.theme.withNoteTypography
import kotlin.math.roundToInt

/**
 * Reusable Note typography controls (text size 80%–160% and boldness Normal–Bold + live preview),
 * saved locally on this device and applied to open notes and Home card previews.
 */
@Composable
fun NoteTypographySettingsSection(
    fontScale: Float,
    fontWeight: Int,
    onScaleChange: (Float) -> Unit,
    onWeightChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = NoteTypographyPrefs(fontScale, fontWeight)
    val clampedScale = prefs.clampedScale
    val clampedWeight = prefs.clampedWeight

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Note text",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
                onClick = {
                    onScaleChange(NoteTypographyPrefs.DEFAULT_FONT_SCALE)
                    onWeightChange(NoteTypographyPrefs.DEFAULT_FONT_WEIGHT)
                },
                enabled = !prefs.isDefault,
                modifier = Modifier.testTag("setting_typography_reset"),
            ) {
                Text("Reset")
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Text size", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = NoteTypographyPrefs.scalePercentLabel(clampedScale),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("setting_font_scale_value"),
                )
            }
            Slider(
                value = clampedScale,
                onValueChange = { onScaleChange(NoteTypographyPrefs.clampFontScale(it)) },
                valueRange = NoteTypographyPrefs.MIN_FONT_SCALE..NoteTypographyPrefs.MAX_FONT_SCALE,
                steps = 15,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("setting_font_scale_slider"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Boldness", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = NoteTypographyPrefs.weightLabel(clampedWeight),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("setting_font_weight_value"),
                )
            }
            Slider(
                value = clampedWeight.toFloat(),
                onValueChange = { onWeightChange(NoteTypographyPrefs.clampFontWeight(it.roundToInt())) },
                valueRange = NoteTypographyPrefs.MIN_FONT_WEIGHT.toFloat()..NoteTypographyPrefs.MAX_FONT_WEIGHT.toFloat(),
                steps = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("setting_font_weight_slider"),
            )
        }

        // Live preview showing title, body with explicit bold emphasis, and checklist row.
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("setting_typography_preview"),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Sample note preview",
                    style = MaterialTheme.typography.titleMedium.withNoteTypography(prefs),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = buildAnnotatedString {
                        append("Adjusts note body, checklists, and Home card previews while ")
                        withStyle(SpanStyle(fontWeight = prefs.strongFontWeight)) {
                            append("bold words")
                        }
                        append(" stay clear.")
                    },
                    style = MaterialTheme.typography.bodyMedium.withNoteTypography(prefs),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.CheckBoxOutlineBlank,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Checklist item preview",
                        style = MaterialTheme.typography.bodyMedium.withNoteTypography(prefs),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
