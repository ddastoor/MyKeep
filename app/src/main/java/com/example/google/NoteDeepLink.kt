package com.example.google

import android.net.Uri

/**
 * Links that reopen a note in MyKeep: `mykeep://note/<id>`. Used as the link back from Google
 * Docs, and handled by MainActivity.
 */
object NoteDeepLink {
    const val SCHEME = "mykeep"
    const val HOST = "note"

    fun uriFor(noteId: String): String = "$SCHEME://$HOST/${Uri.encode(noteId)}"

    /** The note id in [uri], or null if it isn't a MyKeep note link. */
    fun noteIdFrom(uri: Uri?): String? {
        if (uri == null || uri.scheme != SCHEME || uri.host != HOST) return null
        return uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() }
    }
}
