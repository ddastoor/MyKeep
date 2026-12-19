package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation
import java.util.UUID

object NoteType {
    const val TEXT = "TEXT"
    const val CHECKLIST = "CHECKLIST"
}

object AttachmentType {
    const val IMAGE = "IMAGE"
    const val DRAWING = "DRAWING"
    const val VOICE = "VOICE"
    const val LINK_PREVIEW = "LINK_PREVIEW"
    /** A PDF or other document; its extracted text is kept in [AttachmentEntity.transcript] for search. */
    const val DOCUMENT = "DOCUMENT"
    /** A short video from the camera (mp4 from the phone, mp4 or webm from the web), played inline. */
    const val VIDEO = "VIDEO"
}

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val body: String = "",
    val noteType: String = NoteType.TEXT,
    val colorKey: String = "DEFAULT",
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isTrashed: Boolean = false,
    val isLocked: Boolean = false,
    val reminderTimeMillis: Long? = null,
    val locationName: String? = null,
    val locationAddress: String? = null,
    val locationLat: Double? = null,
    val locationLng: Double? = null,
    val locationRadiusMeters: Float = 150f,
    val isGeofenceActive: Boolean = false,
    val calendarEventId: Long? = null,
    val autoSyncCalendar: Boolean = false,
    val sourceFingerprint: String? = null,
    /** Recurrence rule for notes that reset on a schedule, see [com.example.domain.Recurrence]. Null = not recurring. */
    val recurrenceRule: String? = null,
    /** When the recurring note should next be reset (epoch millis). */
    val nextResetAt: Long? = null,
    /** When the recurring note was last reset (epoch millis). */
    val lastResetAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isDirty: Boolean = true,
    /** When the note was last opened. Used by auto-archive; added in database version 2. */
    @ColumnInfo(defaultValue = "0") val lastOpenedAt: Long = 0L,
    /** Shown as a persistent notification that is readable on the lock screen. */
    @ColumnInfo(defaultValue = "0") val pinnedToLockScreen: Boolean = false,
    /**
     * Set for a sensitive note, which has its own password: `<salt>|<wrapped note key>`, see
     * [com.example.data.vault.SensitiveNotes]. Null for every other note. Added in database version 5.
     */
    val sensitiveKey: String? = null,
    /** Calendar event (CalendarContract event id) this note is attached to; added in database version 6. */
    val attachedEventId: Long? = null,
    /** Title of the attached event, kept so the note can show it without calendar access. */
    val attachedEventTitle: String? = null,
    /** Start of the attached event (epoch millis); the reminder fires 5 minutes before it. */
    val attachedEventStart: Long? = null,
    /** Google Docs file this note was last sent to, see [com.example.google.GoogleDocsExport]. */
    val googleDocId: String? = null,
    /** Where the note was captured from, e.g. a link to the Gmail thread it was shared from. */
    val sourceUrl: String? = null,
    /** Short label for [sourceUrl], e.g. "Gmail: Flight confirmation". */
    val sourceLabel: String? = null,
    /**
     * What happens when the note is done, see [com.example.domain.WhenDone]: null keeps it,
     * "ARCHIVE" archives it, "SELF_DESTRUCT" moves it to Trash 24 hours later. Added in version 7.
     */
    val whenDone: String? = null,
    /** Optional date (epoch millis) after which the note counts as done even if nothing was ticked. */
    val expiresAt: Long? = null,
    /** When the note was marked done; set once, so the when-done action runs only once. */
    val doneAt: Long? = null,
    /** When a self-destructing note moves to Trash, unless the user taps Keep before then. */
    val destructAt: Long? = null,
    /** Tags this note is pinned in (comma-separated tag ids): it sits at the top of those tag views. Added in version 8. */
    @ColumnInfo(defaultValue = "") val pinnedInTags: String = "",
    /** Which device last changed the note, e.g. "Pixel 8" or "Web (Chrome on Windows)". Added in version 8. */
    val lastEditedBy: String? = null,
    /**
     * The other side of a sync conflict, when this device and another both edited the note offline:
     * a JSON snapshot (see [com.example.domain.SyncConflict]). Null when there is no conflict. Added in version 8.
     */
    val conflictJson: String? = null,
    /** Card cover: `img:<attachment id>` or `grad:<name>`, see [com.example.domain.Insights]. Added in version 9. */
    val coverKey: String? = null,
    /** Position in the custom order (Sort: Custom); smaller comes first. Added in version 9. */
    @ColumnInfo(defaultValue = "0") val manualOrder: Double = 0.0,
) {
    /** Tag ids this note is pinned in. */
    val pinnedTagIds: Set<String> get() = pinnedInTags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** True when the note has its own password. */
    val isSensitive: Boolean get() = sensitiveKey != null

    /** Locked in the vault or protected by its own password: keep it out of anything shown or sent elsewhere. */
    val isPrivate: Boolean get() = isLocked || sensitiveKey != null
}


/**
 * Links a checklist item to the Google Task it is synced with (see
 * [com.example.google.tasks.GoogleTasksSync]). The synced* fields are the values both sides had
 * after the last sync, so a later sync can tell which side changed. No foreign key: when the item
 * is deleted the link must survive long enough to delete the task too.
 */
@Entity(tableName = "google_task_links", indices = [Index("noteId"), Index("taskId")])
data class GoogleTaskLinkEntity(
    @PrimaryKey val itemId: String,
    val noteId: String,
    val taskListId: String,
    val taskId: String,
    val syncedTitle: String,
    val syncedChecked: Boolean,
    /** Due date as yyyy-MM-dd, or null. Google Tasks keeps only the date of a due time. */
    val syncedDue: String? = null,
    val syncedAt: Long = System.currentTimeMillis(),
)

/** A contact @mentioned in a note. [contactKey] is the ContactsContract lookup key. */
@Entity(
    tableName = "note_contacts",
    primaryKeys = ["noteId", "contactKey"],
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("contactKey")]
)
data class NoteContactEntity(
    val noteId: String,
    val contactKey: String,
    val displayName: String,
    val phone: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "checklist_items",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("noteId")]
)
data class ChecklistItemEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val noteId: String,
    val text: String,
    val isChecked: Boolean = false,
    val sortOrder: Int = 0,
    val indentLevel: Int = 0,
)

@Entity(
    tableName = "tags",
    indices = [Index("parentId")]
)
data class TagEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val parentId: String? = null,
    val colorHex: Long = 0xFF3E6B5C,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "note_tag_cross_ref",
    primaryKeys = ["noteId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("tagId"), Index("noteId")]
)
data class NoteTagCrossRef(
    val noteId: String,
    val tagId: String,
)

@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("noteId")]
)
data class AttachmentEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val noteId: String,
    val type: String,
    val localPath: String,
    val caption: String = "",
    val mimeType: String = "",
    val durationMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    /** Full speech-to-text transcript of a voice recording, used by search. */
    @ColumnInfo(defaultValue = "") val transcript: String = "",
)

/**
 * A checklist note that is shared live through a JSON file in Google Drive.
 * [baseSnapshotJson] is the list as it was at the last successful sync; it is the common
 * ancestor used for the three-way merge of local and remote edits.
 */
@Entity(
    tableName = "shared_checklists",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
)
data class SharedChecklistEntity(
    @PrimaryKey val noteId: String,
    val driveFileId: String,
    val isOwner: Boolean,
    val baseSnapshotJson: String = "[]",
    val baseTitle: String = "",
    val lastSyncedAt: Long = 0L,
    val sharedWith: String = "",
)

@Entity(
    tableName = "note_versions",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("noteId")]
)
data class NoteVersionEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val noteId: String,
    val titleSnapshot: String,
    val bodySnapshot: String,
    val checklistJsonSnapshot: String = "[]",
    val changeLabel: String = "Saved edit",
    val savedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "note_templates")
data class NoteTemplateEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val category: String,
    val defaultTitle: String,
    val defaultBody: String,
    val defaultNoteType: String = NoteType.TEXT,
    val defaultChecklistJson: String = "[]",
    val defaultColorKey: String = "DEFAULT",
    val isBuiltIn: Boolean = false,
)

@Entity(tableName = "cross_app_sync_logs")
data class CrossAppSyncLogEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val noteId: String,
    val noteTitle: String,
    val targetApp: String,
    val status: String,
    val details: String,
    val timestamp: Long = System.currentTimeMillis(),
)

data class NoteWithDetails(
    @Embedded val note: NoteEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "noteId"
    )
    val checklistItems: List<ChecklistItemEntity> = emptyList(),
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = NoteTagCrossRef::class,
            parentColumn = "noteId",
            entityColumn = "tagId"
        )
    )
    val tags: List<TagEntity> = emptyList(),
    @Relation(
        parentColumn = "id",
        entityColumn = "noteId"
    )
    val attachments: List<AttachmentEntity> = emptyList(),
    @Relation(
        parentColumn = "id",
        entityColumn = "noteId"
    )
    val versions: List<NoteVersionEntity> = emptyList(),
) {
    val sortedChecklist: List<ChecklistItemEntity>
        get() = checklistItems.sortedBy { it.sortOrder }

    val sortedVersions: List<NoteVersionEntity>
        get() = versions.sortedByDescending { it.savedAt }

    val hasLocation: Boolean
        get() = !note.locationName.isNullOrBlank() ||
            !note.locationAddress.isNullOrBlank() ||
            (note.locationLat != null && note.locationLng != null)

    val checklistProgress: Pair<Int, Int>
        get() = checklistItems.count { it.isChecked } to checklistItems.size
}
