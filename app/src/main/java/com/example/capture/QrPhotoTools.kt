package com.example.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import com.example.data.local.AttachmentEntity
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import kotlin.coroutines.resume

/**
 * On-device QR code detection from note photos and crisp square PNG reconstruction.
 * Mirrors `web/src/domain/qrPhoto.ts` 1:1.
 */
object QrPhotoTools {
    const val CLEAN_QR_CAPTION_PREFIX = "Clean QR"

    enum class PayloadKind { UPI, URL, WIFI, CONTACT, PHONE, EMAIL, TEXT }

    data class QrSummary(
        val kind: PayloadKind,
        val title: String,
        val subtitle: String,
        val caption: String,
    )

    fun isCleanQrCaption(caption: String): Boolean =
        caption.trim().startsWith(CLEAN_QR_CAPTION_PREFIX, ignoreCase = true)

    fun hasMatchingCleanQr(attachments: List<AttachmentEntity>, payload: String): Boolean {
        val needle = payload.trim()
        if (needle.isEmpty()) return false
        return attachments.any { isCleanQrCaption(it.caption) && it.transcript.trim() == needle }
    }

    /** Produces a plain-language label and attachment caption for any decoded QR payload. */
    fun describePayload(raw: String): QrSummary {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        if (lower.startsWith("upi://")) {
            val params = parseQueryParams(trimmed.substringAfter('?', ""))
            val payee = params["pn"]?.trim().orEmpty()
            val vpa = params["pa"]?.trim().orEmpty()
            val amount = params["am"]?.trim().orEmpty()
            val label = payee.ifEmpty { vpa.ifEmpty { "UPI Payment" } }
            val sub = buildString {
                if (vpa.isNotEmpty()) append(vpa)
                if (amount.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append("₹$amount")
                }
            }.ifEmpty { trimmed.take(80) }
            return QrSummary(
                kind = PayloadKind.UPI,
                title = "UPI · $label",
                subtitle = sub,
                caption = "$CLEAN_QR_CAPTION_PREFIX · $label".take(80),
            )
        }
        if (lower.startsWith("wifi:")) {
            val ssid = Regex("(?:^|;)S:([^;]+)").find(trimmed.substring(5))?.groupValues?.get(1).orEmpty().trim()
            val label = ssid.ifEmpty { "Wi-Fi network" }
            return QrSummary(
                kind = PayloadKind.WIFI,
                title = "Wi-Fi · $label",
                subtitle = "Scan to join $label",
                caption = "$CLEAN_QR_CAPTION_PREFIX · Wi-Fi $label".take(80),
            )
        }
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            val host = runCatching { java.net.URI(trimmed).host.orEmpty().removePrefix("www.") }.getOrDefault("")
            val label = host.ifEmpty { "Link" }
            return QrSummary(
                kind = PayloadKind.URL,
                title = "Link · $label",
                subtitle = trimmed.take(100),
                caption = "$CLEAN_QR_CAPTION_PREFIX · $label".take(80),
            )
        }
        if (lower.startsWith("begin:vcard")) {
            val fn = Regex("(?im)^FN(?:;[^:]*)?:(.+)$").find(trimmed)?.groupValues?.get(1)?.trim().orEmpty()
            val label = fn.ifEmpty { "Contact" }
            return QrSummary(
                kind = PayloadKind.CONTACT,
                title = "Contact · $label",
                subtitle = "vCard contact",
                caption = "$CLEAN_QR_CAPTION_PREFIX · $label".take(80),
            )
        }
        if (lower.startsWith("tel:")) {
            val phone = trimmed.substring(4).trim()
            return QrSummary(
                kind = PayloadKind.PHONE,
                title = "Phone · $phone",
                subtitle = phone,
                caption = "$CLEAN_QR_CAPTION_PREFIX · $phone".take(80),
            )
        }
        if (lower.startsWith("mailto:")) {
            val email = trimmed.substring(7).substringBefore('?').trim()
            return QrSummary(
                kind = PayloadKind.EMAIL,
                title = "Email · $email",
                subtitle = email,
                caption = "$CLEAN_QR_CAPTION_PREFIX · $email".take(80),
            )
        }
        val short = trimmed.lineSequence().firstOrNull()?.trim().orEmpty().take(48)
        return QrSummary(
            kind = PayloadKind.TEXT,
            title = if (short.isNotEmpty()) "QR · $short" else "QR code",
            subtitle = trimmed.take(100),
            caption = if (short.isNotEmpty()) "$CLEAN_QR_CAPTION_PREFIX · $short".take(80) else CLEAN_QR_CAPTION_PREFIX,
        )
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = pair.substring(0, idx).lowercase()
            val rawV = pair.substring(idx + 1)
            val v = runCatching { URLDecoder.decode(rawV, "UTF-8") }.getOrDefault(rawV)
            out[k] = v
        }
        return out
    }

    /**
     * Decodes a QR code from an image file on disk.
     * Uses Google Play Services ML Kit Barcode Scanning first (best accuracy on angled/scuffed
     * real-world stickers), falling back seamlessly to multi-pass pure-Java ZXing.
     */
    suspend fun decodeQrFromFile(context: Context, file: File): String? = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) return@withContext null

        // 1. ML Kit Barcode Scanning (real Android devices with Google Play Services).
        val mlKitHit = runCatching { decodeWithMlKit(context, file) }.getOrNull()
        if (!mlKitHit.isNullOrBlank()) return@withContext mlKitHit.trim()

        // 2. Multi-pass ZXing fallback (offline devices without GMS and headless Robolectric tests).
        runCatching {
            val bitmap = decodeSampledBitmap(file, maxDim = 1400) ?: return@runCatching null
            try {
                decodeQrFromBitmap(bitmap)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }.getOrNull()
    }

    private suspend fun decodeWithMlKit(context: Context, file: File): String? {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        val scanner = BarcodeScanning.getClient(options)
        return try {
            val image = InputImage.fromFilePath(context, Uri.fromFile(file))
            suspendCancellableCoroutine { cont ->
                scanner.process(image)
                    .addOnSuccessListener { barcodes ->
                        val value = barcodes.firstNotNullOfOrNull { it.rawValue?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        if (cont.isActive) cont.resume(value)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        } finally {
            runCatching { scanner.close() }
        }
    }

    /** Multi-pass ZXing QR decoder (full, contrast-stretched, center/quadrant crops, rotations). */
    fun decodeQrFromBitmap(bitmap: Bitmap): String? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 16 || h < 16) return null

        // Pass 1: full image
        decodeZxingSingle(bitmap)?.let { return it }

        // Pass 2: contrast-normalized full image (helps faded/scuffed/shadowed stickers)
        val stretched = contrastStretch(bitmap)
        if (stretched != null) {
            try {
                decodeZxingSingle(stretched)?.let { return it }
            } finally {
                stretched.recycle()
            }
        }

        // Pass 3: center crop + 4 overlapping quadrant crops (handles photos with noisy surroundings or two QR stickers)
        val crops = listOf(
            CropRect(0.15f, 0.15f, 0.70f, 0.70f),
            CropRect(0.0f, 0.0f, 0.62f, 0.62f),
            CropRect(0.38f, 0.0f, 0.62f, 0.62f),
            CropRect(0.0f, 0.38f, 0.62f, 0.62f),
            CropRect(0.38f, 0.38f, 0.62f, 0.62f),
        )
        for (c in crops) {
            val cx = (w * c.x).toInt().coerceIn(0, w - 1)
            val cy = (h * c.y).toInt().coerceIn(0, h - 1)
            val cw = (w * c.w).toInt().coerceAtMost(w - cx)
            val ch = (h * c.h).toInt().coerceAtMost(h - cy)
            if (cw < 24 || ch < 24) continue
            val sub = Bitmap.createBitmap(bitmap, cx, cy, cw, ch)
            try {
                decodeZxingSingle(sub)?.let { return it }
            } finally {
                sub.recycle()
            }
        }

        // Pass 4: 90° rotation fallback for sideways stickers
        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, w, h, matrix, true)
        try {
            decodeZxingSingle(rotated)?.let { return it }
        } finally {
            rotated.recycle()
        }

        return null
    }

    private data class CropRect(val x: Float, val y: Float, val w: Float, val h: Float)

    private fun decodeZxingSingle(bitmap: Bitmap): String? = runCatching {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 16 || h < 16) return@runCatching null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.CHARACTER_SET to "UTF-8",
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        )
        val reader = QRCodeReader()
        runCatching {
            val res = reader.decode(BinaryBitmap(HybridBinarizer(source)), hints)
            res.text?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()?.let { return@runCatching it }
        reader.reset()
        runCatching {
            val res = reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints)
            res.text?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }.getOrNull()

    private fun contrastStretch(src: Bitmap): Bitmap? = runCatching {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        var minL = 255
        var maxL = 0
        for (p in pixels) {
            val l = (Color.red(p) * 30 + Color.green(p) * 59 + Color.blue(p) * 11) / 100
            if (l < minL) minL = l
            if (l > maxL) maxL = l
        }
        val span = (maxL - minL).coerceAtLeast(1)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val l = (Color.red(p) * 30 + Color.green(p) * 59 + Color.blue(p) * 11) / 100
            val v = (((l - minL) * 255) / span).coerceIn(0, 255)
            out[i] = Color.rgb(v, v, v)
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }.getOrNull()

    private fun decodeSampledBitmap(file: File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    /**
     * Re-encodes [payload] into a razor-sharp, perfectly square pure-white QR code [Bitmap]
     * with integer-scaled black modules and a generous 4-module quiet zone so any payment/scanner
     * app reads it reliably.
     */
    fun renderCleanSquareQrBitmap(payload: String, sizePx: Int = 1024): Bitmap {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 4,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 0, 0, hints)
        val mw = matrix.width
        val mh = matrix.height
        val modules = maxOf(mw, mh)
        val cell = (sizePx / modules).coerceAtLeast(1)
        val qrW = mw * cell
        val qrH = mh * cell
        val offsetX = (sizePx - qrW) / 2
        val offsetY = (sizePx - qrH) / 2

        val pixels = IntArray(sizePx * sizePx) { Color.WHITE }
        for (my in 0 until mh) {
            val pyStart = offsetY + my * cell
            for (mx in 0 until mw) {
                if (!matrix[mx, my]) continue
                val pxStart = offsetX + mx * cell
                for (dy in 0 until cell) {
                    val row = (pyStart + dy) * sizePx + pxStart
                    for (dx in 0 until cell) {
                        pixels[row + dx] = Color.BLACK
                    }
                }
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }

    /** Renders [payload] into a lossless square PNG file at [outFile]. */
    fun writeCleanSquareQrPng(payload: String, outFile: File, sizePx: Int = 1024): Boolean {
        outFile.parentFile?.mkdirs()
        val bmp = renderCleanSquareQrBitmap(payload, sizePx)
        return try {
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        } finally {
            bmp.recycle()
        }
    }
}
