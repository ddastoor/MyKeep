package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.capture.WebImageLoader
import com.example.capture.WebImageResult
import com.example.domain.CaptureAppend

/**
 * Resilient remote web image preview used across Deeper Insights and Search Web Images:
 * - Sends MyKeep's compliant User-Agent (fixing Wikimedia HTTP 403 -> 200).
 * - Automatically falls back between `thumbnailUrl` and `imageUrl` when the primary URL fails.
 * - Shows a subtle loading indicator and a clear "Preview unavailable" state instead of blank boxes.
 */
@Composable
fun RemoteWebImage(
    item: WebImageResult,
    modifier: Modifier = Modifier,
    preferFullRes: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
    darkSurface: Boolean = false,
) {
    val context = LocalContext.current
    val candidates = remember(item.thumbnailUrl, item.imageUrl, preferFullRes) {
        WebImageLoader.candidateUrls(item, preferFullRes)
    }
    var attemptIdx by remember(candidates) { mutableIntStateOf(0) }
    var isLoading by remember(candidates) { mutableStateOf(candidates.isNotEmpty()) }
    var allFailed by remember(candidates) { mutableStateOf(candidates.isEmpty()) }

    val activeUrl = candidates.getOrNull(attemptIdx)
    val bgColor = if (darkSurface) Color(0xFF1A1917) else MaterialTheme.colorScheme.surfaceVariant
    val mutedColor = if (darkSurface) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.background(bgColor),
    ) {
        if (activeUrl != null && !allFailed) {
            val request = remember(activeUrl) { WebImageLoader.imageRequest(context, activeUrl) }
            AsyncImage(
                model = request,
                contentDescription = item.title.ifBlank { "Suggested web image" },
                contentScale = contentScale,
                onLoading = { isLoading = true },
                onSuccess = { isLoading = false },
                onError = {
                    if (attemptIdx + 1 < candidates.size) {
                        attemptIdx += 1
                    } else {
                        isLoading = false
                        allFailed = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isLoading && !allFailed) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = if (darkSurface) Color.White.copy(alpha = 0.8f) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        if (allFailed) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(8.dp).testTag("web_image_unavailable"),
            ) {
                Icon(
                    Icons.Default.BrokenImage,
                    contentDescription = null,
                    tint = mutedColor,
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    "Preview unavailable",
                    style = MaterialTheme.typography.labelSmall,
                    color = mutedColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Full-screen lightbox for inspecting remote web image suggestions (Deeper Insights or Search Web Images)
 * before deciding whether to add/select them. Supports Prev/Next browsing, tap-to-zoom, Open source,
 * and in-place Add/Selected status updates so the user can keep browsing or tap Close.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebImagePreviewDialog(
    images: List<WebImageResult>,
    initialIndex: Int,
    isCompleted: (WebImageResult) -> Boolean,
    isBusy: Boolean = false,
    actionLabel: (WebImageResult, Boolean) -> String = { _, done -> if (done) "Added" else "Add to note" },
    allowActionWhenCompleted: Boolean = false,
    onPrimaryAction: ((WebImageResult) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    if (images.isEmpty()) return
    val context = LocalContext.current
    var index by remember(images, initialIndex) { mutableIntStateOf(initialIndex.coerceIn(0, images.lastIndex)) }
    LaunchedEffect(images.size) {
        if (index > images.lastIndex) index = images.lastIndex
    }
    val current = images[index]
    var zoomed by remember(index) { mutableStateOf(false) }
    val done = isCompleted(current)
    val canOpenSource = CaptureAppend.isAllowedImageUrl(current.pageUrl)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            color = Color.Black.copy(alpha = 0.94f),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxSize()
                .testTag("web_image_preview_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Top bar: Close, title + source + counter, Open source
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("web_image_preview_close"),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close preview", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = current.title.ifBlank { current.source.ifBlank { "Web image" } },
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("web_image_preview_title"),
                        )
                        val meta = buildList {
                            if (current.source.isNotBlank()) add(current.source)
                            if (images.size > 1) add("${index + 1} / ${images.size}")
                        }.joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("web_image_preview_counter"),
                            )
                        }
                    }
                    if (canOpenSource) {
                        IconButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(current.pageUrl))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                            modifier = Modifier.testTag("web_image_preview_source"),
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = "Open image source", tint = Color.White)
                        }
                    }
                }

                // Center stage: crisp full-res image (tap to toggle 2x zoom)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clickable(onClickLabel = if (zoomed) "Zoom out" else "Zoom in") { zoomed = !zoomed }
                        .testTag("web_image_preview_stage"),
                ) {
                    RemoteWebImage(
                        item = current,
                        preferFullRes = true,
                        contentScale = ContentScale.Fit,
                        darkSurface = true,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = if (zoomed) 1.85f else 1f,
                                scaleY = if (zoomed) 1.85f else 1f,
                            ),
                    )
                }

                // Bottom bar: Prev/Next arrows + Close + primary Add/Select button
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (images.size > 1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { if (index > 0) index -= 1 },
                                    enabled = index > 0,
                                    modifier = Modifier.testTag("web_image_preview_prev"),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Previous image",
                                        tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.35f),
                                    )
                                }
                                IconButton(
                                    onClick = { if (index < images.lastIndex) index += 1 },
                                    enabled = index < images.lastIndex,
                                    modifier = Modifier.testTag("web_image_preview_next"),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = "Next image",
                                        tint = if (index < images.lastIndex) Color.White else Color.White.copy(alpha = 0.35f),
                                    )
                                }
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = onDismiss,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                modifier = Modifier.testTag("web_image_preview_done"),
                            ) {
                                Text("Close")
                            }
                            if (onPrimaryAction != null) {
                                val label = if (isBusy) "Adding…" else actionLabel(current, done)
                                val enabled = !isBusy && (!done || allowActionWhenCompleted)
                                Button(
                                    onClick = { onPrimaryAction(current) },
                                    enabled = enabled,
                                    colors = if (done) {
                                        ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = MaterialTheme.colorScheme.onSecondary,
                                            disabledContainerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.85f),
                                            disabledContentColor = MaterialTheme.colorScheme.onSecondary,
                                        )
                                    } else {
                                        ButtonDefaults.buttonColors()
                                    },
                                    modifier = Modifier.testTag("web_image_preview_add"),
                                ) {
                                    Icon(
                                        imageVector = if (done) Icons.Default.Check else Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
