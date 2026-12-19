package com.example.capture

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import java.security.MessageDigest

/** Text found on the clipboard that MyKeep may offer to save. */
data class ClipCandidate(
    val text: String,
    val fingerprint: String,
    val timestamp: Long,
)

/**
 * Decides whether a copied text is worth offering as a note. Kept free of Android types so the
 * rules can be unit tested.
 */
object ClipboardOfferPolicy {
    const val MAX_LENGTH = 20_000

    fun fingerprint(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * @param lastOfferedFingerprint the clip MyKeep last offered (or saved), so each copy is offered once.
     * @param alreadySaved true when a note already holds exactly this text.
     */
    fun shouldOffer(
        text: String?,
        isSensitive: Boolean,
        lastOfferedFingerprint: String?,
        alreadySaved: Boolean,
    ): Boolean {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty() || isSensitive || alreadySaved) return false
        if (trimmed.length > MAX_LENGTH) return false
        // A single short token (a code, a number, one word) is rarely worth a note.
        if (trimmed.length < 4 && !LinkPreviewParser.isBareUrl(trimmed)) return false
        if (looksLikeOneTimeCode(trimmed)) return false
        return fingerprint(trimmed) != lastOfferedFingerprint
    }

    private fun looksLikeOneTimeCode(text: String): Boolean =
        text.length in 4..8 && text.all { it.isDigit() }

    /** Short one-line preview for the snackbar. */
    fun preview(text: String, maxChars: Int = 40): String {
        val oneLine = text.trim().replace(Regex("\\s+"), " ")
        return if (oneLine.length <= maxChars) oneLine else oneLine.take(maxChars - 1).trimEnd() + "…"
    }
}

/**
 * Reads the clipboard when MyKeep comes to the foreground. Android only lets the app in focus read
 * the clipboard, so this is called from the activity's window focus callback.
 *
 * To avoid reading (and on Android 12+ triggering the "pasted from" notice) on every focus change,
 * the clip's description timestamp is compared first and the content is read only for a new clip.
 */
class ClipboardCatcher(context: Context) {
    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    fun readNewClip(lastSeenTimestamp: Long): ClipCandidate? {
        val cm = clipboard ?: return null
        if (!cm.hasPrimaryClip()) return null
        val description = cm.primaryClipDescription ?: return null
        if (!description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) &&
            !description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) &&
            !description.hasMimeType(ClipDescription.MIMETYPE_TEXT_URILIST)
        ) return null
        if (isSensitive(description)) return null
        val timestamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) description.timestamp else 0L
        if (timestamp != 0L && timestamp <= lastSeenTimestamp) return null
        val clip: ClipData = runCatching { cm.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return null
        return ClipCandidate(text = text, fingerprint = ClipboardOfferPolicy.fingerprint(text), timestamp = timestamp)
    }

    private fun isSensitive(description: ClipDescription): Boolean {
        val extras = description.extras ?: return false
        // ClipDescription.EXTRA_IS_SENSITIVE (API 33); password managers set it on older versions too.
        return extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
    }
}
