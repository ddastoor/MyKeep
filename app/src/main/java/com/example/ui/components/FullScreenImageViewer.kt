package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import java.io.File

/** One image shown by [FullScreenImageViewer]. */
data class ViewerImage(
    val file: File,
    val mimeType: String = "",
    val label: String = "",
)

/**
 * Full-screen, black-backdrop image viewer.
 *
 * - Pinch to zoom, drag to pan, double-tap to toggle zoom.
 * - Swipe left/right between images when not zoomed in.
 * - Long-press (or the top bar buttons) to save the image to the device gallery,
 *   copy it to the clipboard, or share it.
 */
@Composable
fun FullScreenImageViewer(
    images: List<ViewerImage>,
    initialIndex: Int,
    onDismiss: () -> Unit,
) {
    if (images.isEmpty()) return
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val pagerState = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, images.lastIndex),
        pageCount = { images.size },
    )
    var showActions by remember { mutableStateOf(false) }
    var zoomedIn by remember { mutableStateOf(false) }
    val current = images[pagerState.currentPage.coerceIn(0, images.lastIndex)]

    Dialog(
        onDismissRequest = {
            if (showActions) showActions = false else onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("fullscreen_image_viewer"),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !zoomedIn,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                ZoomableImage(
                    image = images[page],
                    onZoomChanged = { if (page == pagerState.currentPage) zoomedIn = it },
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        showActions = true
                    },
                    onTap = { if (showActions) showActions = false },
                )
            }

            // Top bar: close, counter, and quick actions.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("fullscreen_image_close")) {
                    Icon(Icons.Default.Close, contentDescription = "Close image", tint = Color.White)
                }
                Text(
                    text = if (images.size > 1) "${pagerState.currentPage + 1} / ${images.size}" else "",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { ImageActions.saveToGallery(context, current) },
                    modifier = Modifier.testTag("fullscreen_image_save"),
                ) {
                    Icon(Icons.Default.Download, contentDescription = "Save image to device", tint = Color.White)
                }
                IconButton(onClick = { ImageActions.share(context, current) }) {
                    Icon(Icons.Default.Share, contentDescription = "Share image", tint = Color.White)
                }
            }

            // Long-press action sheet.
            AnimatedVisibility(
                visible = showActions,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fullscreen_image_actions"),
                ) {
                    Column(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .padding(vertical = 8.dp),
                    ) {
                        ImageActionRow(Icons.Default.Download, "Save to device", "image_action_save") {
                            showActions = false
                            ImageActions.saveToGallery(context, current)
                        }
                        ImageActionRow(Icons.Default.ContentCopy, "Copy image", "image_action_copy") {
                            showActions = false
                            ImageActions.copyToClipboard(context, current)
                        }
                        ImageActionRow(Icons.Default.Share, "Share", "image_action_share") {
                            showActions = false
                            ImageActions.share(context, current)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageActionRow(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
        Spacer(modifier = Modifier.width(18.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ZoomableImage(
    image: ViewerImage,
    onZoomChanged: (Boolean) -> Unit,
    onLongPress: () -> Unit,
    onTap: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    fun applyScale(newScale: Float) {
        scale = newScale.coerceIn(1f, 5f)
        if (scale == 1f) offset = Offset.Zero
        onZoomChanged(scale > 1f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(image.file) {
                detectTapGestures(
                    onTap = { onTap() },
                    onLongPress = { onLongPress() },
                    onDoubleTap = { applyScale(if (scale > 1f) 1f else 2.5f) },
                )
            }
            // Pinch zoom and (when zoomed) pan. Single-finger drags at 1x are left
            // unconsumed so the pager can swipe between images.
            .pointerInput(image.file) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val multiTouch = event.changes.count { it.pressed } > 1
                        if (multiTouch || scale > 1f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            applyScale(scale * zoom)
                            if (scale > 1f) {
                                val maxX = (size.width * (scale - 1f)) / 2f
                                val maxY = (size.height * (scale - 1f)) / 2f
                                offset = Offset(
                                    (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = image.file,
            contentDescription = image.label.ifBlank { "Image" },
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}

/** Save / copy / share helpers for note image attachments. */
object ImageActions {

    fun mimeTypeOf(image: ViewerImage): String {
        if (image.mimeType.startsWith("image/")) return image.mimeType
        val ext = image.file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "image/jpeg"
    }

    private fun contentUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /** Copies the image to the system clipboard as a content URI other apps can paste. */
    fun copyToClipboard(context: Context, image: ViewerImage) {
        runCatching {
            val uri = contentUri(context, image.file)
            val clip = ClipData(
                image.label.ifBlank { "MyKeep image" },
                arrayOf(mimeTypeOf(image)),
                ClipData.Item(uri),
            )
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(clip)
        }.onSuccess {
            toast(context, "Image copied to clipboard")
        }.onFailure {
            toast(context, "Couldn't copy image")
        }
    }

    /** Opens the system share sheet for the image (also a way to save it on older Android). */
    fun share(context: Context, image: ViewerImage) {
        runCatching {
            val uri = contentUri(context, image.file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeTypeOf(image)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(send, "Share image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { toast(context, "Couldn't share image") }
    }

    /**
     * Saves a copy of the image to Pictures/MyKeep so it shows up in the gallery.
     * Android 10+ uses MediaStore (no permission needed). Older versions fall back to sharing.
     */
    fun saveToGallery(context: Context, image: ViewerImage) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toast(context, "Choose an app to save the image")
            share(context, image)
            return
        }
        val result = runCatching {
            val mime = mimeTypeOf(image)
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: image.file.extension.ifBlank { "jpg" }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "MyKeep_${System.currentTimeMillis()}.$ext")
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MyKeep")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(target)?.use { out ->
                    image.file.inputStream().use { it.copyTo(out) }
                } ?: error("Couldn't open output stream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(target, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(target, null, null)
                throw t
            }
        }
        toast(context, if (result.isSuccess) "Saved to Pictures/MyKeep" else "Couldn't save image")
    }

    private fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}
