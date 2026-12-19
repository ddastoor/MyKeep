package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/** Turns photos into small JPEGs for the AI, so receipts and handwriting stay readable but cheap to send. */
object AiImages {
    private const val MAX_SIDE = 2048

    fun fromBytes(bytes: ByteArray): AiImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height))
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return AiImage("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    fun fromUri(context: Context, uri: Uri): AiImage? =
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()?.let(::fromBytes)

    fun fromFile(path: String): AiImage? = runCatching { File(path).readBytes() }.getOrNull()?.let(::fromBytes)

    /** A file the camera can write a photo for the assistant into (shared through the file provider). */
    fun cameraFile(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }.let { File(it, "ai_photo_${System.currentTimeMillis()}.jpg") }
}
