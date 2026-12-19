package com.example.domain

import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails

/**
 * Reminders with a "when done" action. A note is done when the reminder's Done action is tapped,
 * when the last checklist item is ticked, or when its expiry date passes. Then it is kept,
 * archived, or (self-destruct) moved to Trash 24 hours later unless the user taps Keep.
 *
 * Self-destruct never deletes anything for good: the note goes to Trash, where it can be restored.
 * Pinned, locked and sensitive notes are never trashed on their own: the user is asked first.
 */
object WhenDone {
    const val ARCHIVE = "ARCHIVE"
    const val SELF_DESTRUCT = "SELF_DESTRUCT"

    /** Time between "done" and the move to Trash, during which Keep cancels it. */
    const val GRACE_MILLIS = 24 * 60 * 60 * 1000L

    enum class Choice(val storedValue: String?, val label: String) {
        KEEP(null, "Keep"),
        ARCHIVE(WhenDone.ARCHIVE, "Archive"),
        SELF_DESTRUCT(WhenDone.SELF_DESTRUCT, "Self-destruct");

        companion object {
            fun of(stored: String?): Choice = entries.firstOrNull { it.storedValue == stored } ?: KEEP
        }
    }

    sealed interface Decision {
        data object Nothing : Decision
        data object Archive : Decision
        /** Start the countdown: the note moves to Trash at [destructAt]. */
        data class StartCountdown(val destructAt: Long) : Decision
        /** A pinned, locked or sensitive note: ask before it goes to Trash. */
        data object AskFirst : Decision
    }

    /** Pinned, locked and sensitive notes need a yes from the user before they go to Trash. */
    fun needsAsking(note: NoteEntity): Boolean = note.isPinned || note.isPrivate

    fun isChecklistComplete(details: NoteWithDetails): Boolean {
        val items = details.checklistItems
        return details.note.noteType == NoteType.CHECKLIST && items.isNotEmpty() && items.all { it.isChecked }
    }

    /** True when the note just became done by itself: every item ticked, or its expiry date passed. */
    fun isDue(details: NoteWithDetails, nowMillis: Long): Boolean {
        val n = details.note
        if (n.whenDone == null || n.doneAt != null || n.isTrashed || n.isArchived) return false
        val expired = n.expiresAt != null && n.expiresAt <= nowMillis
        return expired || isChecklistComplete(details)
    }

    fun decide(note: NoteEntity, nowMillis: Long): Decision = when (note.whenDone) {
        ARCHIVE -> Decision.Archive
        SELF_DESTRUCT -> if (needsAsking(note)) Decision.AskFirst else Decision.StartCountdown(nowMillis + GRACE_MILLIS)
        else -> Decision.Nothing
    }

    /** "Self-destructs in 23 h", "in 40 min", or "soon" once the time has passed. */
    fun countdownLabel(destructAt: Long, nowMillis: Long): String {
        val left = destructAt - nowMillis
        val minutes = (left + 59_999) / 60_000
        return when {
            left <= 0 -> "Self-destructs soon"
            minutes < 60 -> "Self-destructs in $minutes min"
            else -> "Self-destructs in ${(minutes + 59) / 60} h"
        }
    }

    /** Short badge for note cards, e.g. "23 h" or "40 min". */
    fun countdownBadge(destructAt: Long, nowMillis: Long): String =
        countdownLabel(destructAt, nowMillis).removePrefix("Self-destructs in ").replace("Self-destructs soon", "soon")

    /** One line under the reminder, e.g. "Archives when done" or "Self-destructs when done". */
    fun summary(note: NoteEntity): String? = when (note.whenDone) {
        ARCHIVE -> "Archives when done"
        SELF_DESTRUCT -> "Self-destructs when done"
        else -> null
    }
}
