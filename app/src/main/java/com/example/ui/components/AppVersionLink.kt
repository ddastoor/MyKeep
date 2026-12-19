package com.example.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig

/**
 * Small "v1.2.3" chip shown next to the app name. Tapping it opens this exact version's APK on
 * GitHub Releases. The version text and URL both come from BuildConfig, which Gradle derives
 * from `mykeep.versionName` in gradle.properties, so the chip always matches the installed build.
 */
@Composable
fun AppVersionLink(
    modifier: Modifier = Modifier,
    versionName: String = BuildConfig.VERSION_NAME,
    apkUrl: String = BuildConfig.RELEASE_APK_URL,
) {
    val uriHandler = LocalUriHandler.current
    Surface(
        onClick = { runCatching { uriHandler.openUri(apkUrl) } },
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .testTag("app_version_link")
            .semantics {
                contentDescription = "Version $versionName. Opens the APK download for this version on GitHub."
            },
    ) {
        Text(
            text = "v$versionName",
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
