package com.example.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.example.domain.VideoLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Records a video with the phone's camera app into the given Uri, asking it to stop after a
 * minute and keep the file small. Camera apps may ignore these hints, so [compressVideo] still
 * shrinks and trims what comes back.
 */
class CaptureShortVideo : ActivityResultContracts.CaptureVideo() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input)
            .putExtra(MediaStore.EXTRA_DURATION_LIMIT, (VideoLimits.MAX_DURATION_MS / 1000).toInt())
            .putExtra(MediaStore.EXTRA_SIZE_LIMIT, VideoLimits.CAMERA_SIZE_LIMIT_BYTES)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

/** What a video file holds, read on the device. */
data class VideoInfo(val width: Int, val height: Int, val bitrate: Int, val durationMs: Long)

fun readVideoInfo(file: File): VideoInfo? = runCatching {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(file.absolutePath)
        fun int(key: Int) = r.extractMetadata(key)?.toIntOrNull() ?: 0
        val width = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        // Not a video this device can read: leave it as it is.
        if (width <= 0 || height <= 0) return@runCatching null
        VideoInfo(
            width = width,
            height = height,
            bitrate = int(MediaMetadataRetriever.METADATA_KEY_BITRATE),
            durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
        )
    } finally {
        runCatching { r.release() }
    }
}.getOrNull()

/**
 * Re-encodes [input] to 720p H.264 at about 2.5 Mbit/s, cut to a minute, when it is bigger than
 * that. Returns the file to keep: a new, smaller file (and [input] is deleted), or [input] itself
 * when it is already small or compressing failed.
 */
suspend fun compressVideo(context: Context, input: File): File {
    val info = readVideoInfo(input) ?: return input
    if (!VideoLimits.needsCompression(info.width, info.height, info.bitrate, info.durationMs)) return input
    val output = File(input.parentFile, input.nameWithoutExtension + "_720p.mp4")
    val ok = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val transformer = Transformer.Builder(context.applicationContext)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context.applicationContext)
                        .setRequestedVideoEncoderSettings(
                            VideoEncoderSettings.Builder().setBitrate(VideoLimits.TARGET_VIDEO_BITRATE).build()
                        )
                        .build()
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resume(false)
                    }
                })
                .build()
            val item = MediaItem.Builder()
                .setUri(Uri.fromFile(input))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setEndPositionMs(VideoLimits.MAX_DURATION_MS).build()
                )
                .build()
            val shortSide = minOf(info.width, info.height)
            val effects = if (shortSide > VideoLimits.MAX_SHORT_SIDE) {
                Effects(emptyList(), listOf(Presentation.createForShortSide(VideoLimits.MAX_SHORT_SIDE)))
            } else {
                Effects.EMPTY
            }
            val edited = EditedMediaItem.Builder(item).setEffects(effects).build()
            runCatching { transformer.start(edited, output.absolutePath) }.onFailure { if (cont.isActive) cont.resume(false) }
            cont.invokeOnCancellation { runCatching { transformer.cancel() } }
        }
    }
    return if (ok && output.isFile && output.length() > 0 && output.length() < input.length()) {
        input.delete()
        output
    } else {
        output.delete()
        input
    }
}

private val thumbnailCache = LruCache<String, Bitmap>(24)

/** A frame from early in the video, for the play card; null when it can't be read. */
fun videoThumbnail(path: String): Bitmap? {
    thumbnailCache.get(path)?.let { return it }
    val bitmap = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(path)
            r.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?.let { full ->
                    val scale = 480f / maxOf(full.width, full.height).coerceAtLeast(1)
                    if (scale < 1f) Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true) else full
                }
        } finally {
            runCatching { r.release() }
        }
    }.getOrNull()
    if (bitmap != null) thumbnailCache.put(path, bitmap)
    return bitmap
}
