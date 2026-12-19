package com.example.capture

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/** Pulls text out of an image. Implementations must never throw. */
interface ImageTextRecognizer {
    /** The text found in [file], or null when there is none or recognition failed. */
    suspend fun recognize(file: File): String?
}

/**
 * On-device OCR with ML Kit's Latin text model. Recognition runs on the phone and images never
 * leave it; Google Play services supplies the model (see the manifest's mlkit DEPENDENCIES entry).
 */
class MlKitImageTextRecognizer(private val context: Context) : ImageTextRecognizer {
    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun recognize(file: File): String? {
        if (!file.exists()) return null
        val image = runCatching { InputImage.fromFilePath(context, Uri.fromFile(file)) }.getOrNull() ?: return null
        val raw = runCatching {
            suspendCancellableCoroutine<String?> { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { result -> if (cont.isActive) cont.resume(result.text) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
        }.getOrNull()
        return ImageTextFormatter.clean(raw)
    }
}

object ImageTextFormatter {
    const val HEADING = "Text from image:"

    /** Trims each line, drops empty runs, and returns null when nothing is left. */
    fun clean(raw: String?): String? {
        val lines = raw.orEmpty().lines().map { it.trim() }
        val collapsed = buildList<String> {
            lines.forEach { line ->
                if (line.isEmpty() && (isEmpty() || last().isEmpty())) return@forEach
                add(line)
            }
        }.dropLastWhile { it.isEmpty() }
        return collapsed.joinToString("\n").takeIf { it.isNotBlank() }
    }

    /** Appends recognized [text] to [body] under a heading, unless the body already has it. */
    fun appendTo(body: String, text: String): String {
        if (body.contains(text)) return body
        val block = "$HEADING\n$text"
        return if (body.isBlank()) block else body.trimEnd() + "\n\n" + block
    }
}
