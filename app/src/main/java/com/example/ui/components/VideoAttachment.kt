package com.example.ui.components

import android.graphics.Bitmap
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.capture.videoThumbnail
import com.example.data.local.AttachmentEntity
import com.example.domain.VideoLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A frame of the video with a play badge; a plain tile while the frame loads or if it can't. */
@Composable
fun VideoThumbnail(attachment: AttachmentEntity, height: Dp, modifier: Modifier = Modifier) {
    val frame by produceState<Bitmap?>(null, attachment.localPath) {
        value = withContext(Dispatchers.IO) { videoThumbnail(attachment.localPath) }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(Color(0xFF1F1B16)),
        contentAlignment = Alignment.Center,
    ) {
        frame?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height),
            )
        }
        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.55f)) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.padding(8.dp).size(28.dp))
        }
        if (attachment.durationMs > 0) {
            Text(
                VideoLimits.formatDuration(attachment.durationMs),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * A video in a note: its first frame with a play button, which plays the video right there with
 * the system's playback controls.
 */
@Composable
fun VideoAttachment(attachment: AttachmentEntity, canDelete: Boolean, onDelete: () -> Unit) {
    var playing by remember(attachment.id) { mutableStateOf(false) }
    val exists = remember(attachment.localPath) { File(attachment.localPath).isFile }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .testTag("attachment_video_${attachment.id}"),
    ) {
        when {
            !exists -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Videocam, contentDescription = null)
                Text(
                    "Video (downloads on the next sync)",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                )
            }
            playing -> AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val controls = MediaController(ctx)
                        controls.setAnchorView(this)
                        setMediaController(controls)
                        setVideoPath(attachment.localPath)
                        setOnPreparedListener { start(); controls.show(2500) }
                        setOnErrorListener { _, _, _ -> playing = false; true }
                    }
                },
                onRelease = { it.stopPlayback() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .background(Color.Black)
                    .testTag("video_player_${attachment.id}"),
            )
            else -> VideoThumbnail(
                attachment = attachment,
                height = 200.dp,
                modifier = Modifier.clickable(onClickLabel = "Play video") { playing = true },
            )
        }
        if (canDelete) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), CircleShape),
            ) {
                Icon(Icons.Default.Close, contentDescription = "Remove video")
            }
        }
    }
}
