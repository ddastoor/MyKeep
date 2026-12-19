package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.preferences.UserPreferences

/** Settings for sharing into MyKeep, the clipboard catcher and text from images. */
@Composable
fun QuickCaptureSettingsCard(
    preferences: UserPreferences,
    onSetClipboardCatcher: (Boolean) -> Unit,
    onSetLinkPreviews: (Boolean) -> Unit,
    onSetGrabImageText: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Quick capture", style = MaterialTheme.typography.titleMedium)
            SettingSwitchRow(
                title = "Offer to save copied text",
                subtitle = "When you open MyKeep after copying something, offer to save it as a note.",
                checked = preferences.clipboardCatcherEnabled,
                onCheckedChange = onSetClipboardCatcher,
                tag = "setting_clipboard_catcher",
            )
            SettingSwitchRow(
                title = "Fetch link titles and previews",
                subtitle = "Shared links get the page's title, summary and image, fetched from that page only.",
                checked = preferences.linkPreviewsEnabled,
                onCheckedChange = onSetLinkPreviews,
                tag = "setting_link_previews",
            )
            SettingSwitchRow(
                title = "Read text in shared images",
                subtitle = "Pull text out of shared photos and screenshots on your phone, so it shows up in search.",
                checked = preferences.grabImageTextOnShare,
                onCheckedChange = onSetGrabImageText,
                tag = "setting_grab_image_text",
            )
            Text(
                "Add the \"New note\" tile to Quick Settings, or the MyKeep widget to your home screen, for one-tap capture.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(tag))
    }
}
