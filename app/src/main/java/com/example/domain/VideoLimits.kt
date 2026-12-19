package com.example.domain

/**
 * Size and length caps for videos taken with the camera, shared by the phone and the web
 * (web/src/domain/video.ts holds the same numbers). Videos sync through Drive like photos, so
 * they are kept short and small: at most a minute, 720p, about 2.5 Mbit/s (roughly 20 MB a minute).
 */
object VideoLimits {
    /** Longest video a note keeps; the camera is asked to stop here and longer clips are cut. */
    const val MAX_DURATION_MS = 60_000L
    /** Videos are scaled down so their short side is at most this many pixels (720p). */
    const val MAX_SHORT_SIDE = 720
    /** Bit rate a compressed video is encoded at. */
    const val TARGET_VIDEO_BITRATE = 2_500_000
    /** Anything above this bit rate is compressed even when it is already 720p or smaller. */
    const val MAX_BITRATE = 4_000_000
    /** The camera app is asked to stop recording at this size. */
    const val CAMERA_SIZE_LIMIT_BYTES = 60L * 1024 * 1024
    /** A video still bigger than this after compressing isn't attached. */
    const val MAX_BYTES = 50L * 1024 * 1024

    /** True when a video should be re-encoded before it is kept: too big, too sharp or too long. */
    fun needsCompression(width: Int, height: Int, bitrate: Int, durationMs: Long): Boolean {
        val shortSide = minOf(width, height)
        return shortSide > MAX_SHORT_SIDE || bitrate > MAX_BITRATE || durationMs > MAX_DURATION_MS
    }

    /** "0:42" for a clip length. */
    fun formatDuration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }
}
