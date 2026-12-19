package com.example.domain

import com.example.data.local.NoteWithDetails

/**
 * Picks notes to archive because nobody has opened or edited them for a while.
 * Pinned, locked and trashed notes, and notes with an upcoming reminder or a location alert,
 * are never archived.
 */
object AutoArchive {
    const val DAY_MILLIS = 86_400_000L

    /** Choices offered in settings, in months; 0 means off. */
    val MONTH_OPTIONS = listOf(0, 3, 6, 12)

    fun staleNotes(
        notes: List<NoteWithDetails>,
        afterMonths: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<NoteWithDetails> {
        if (afterMonths <= 0) return emptyList()
        val cutoff = nowMillis - afterMonths * 30L * DAY_MILLIS
        return notes.filter { d ->
            val n = d.note
            val lastTouched = maxOf(n.lastOpenedAt, n.updatedAt, n.createdAt)
            !n.isArchived && !n.isTrashed && !n.isPinned && !n.isPrivate &&
                !n.isGeofenceActive &&
                (n.reminderTimeMillis == null || n.reminderTimeMillis < nowMillis) &&
                lastTouched < cutoff
        }
    }
}
