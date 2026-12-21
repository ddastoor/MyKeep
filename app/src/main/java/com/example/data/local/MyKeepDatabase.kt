package com.example.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import android.content.Context
import kotlinx.coroutines.flow.Flow

@Dao
interface MyKeepDao {
    @Transaction
    @Query("SELECT * FROM notes ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAllNotesWithDetails(): Flow<List<NoteWithDetails>>

    @Transaction
    @Query("SELECT * FROM notes ORDER BY isPinned DESC, updatedAt DESC")
    suspend fun getAllNotesWithDetailsOnce(): List<NoteWithDetails>

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :noteId")
    fun observeNoteById(noteId: String): Flow<NoteWithDetails?>

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :noteId")
    suspend fun getNoteByIdOnce(noteId: String): NoteWithDetails?

    @Query("SELECT * FROM notes WHERE sourceFingerprint = :fingerprint LIMIT 1")
    suspend fun findNoteByFingerprint(fingerprint: String): NoteEntity?

    @Transaction
    @Query("SELECT * FROM notes WHERE recurrenceRule IS NOT NULL AND nextResetAt IS NOT NULL AND nextResetAt <= :now AND isTrashed = 0")
    suspend fun getNotesDueForReset(now: Long): List<NoteWithDetails>

    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Update
    suspend fun updateNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :noteId")
    suspend fun deleteNotePermanently(noteId: String)

    @Query("DELETE FROM notes WHERE isTrashed = 1")
    suspend fun emptyTrash()

    /**
     * Replaces a sensitive note's wrapped key (same key, newer KDF) without touching updatedAt or
     * isDirty, so it never wins a sync conflict over a real edit. Only if it is still [expected].
     */
    @Query("UPDATE notes SET sensitiveKey = :sensitiveKey WHERE id = :noteId AND sensitiveKey = :expected")
    suspend fun replaceSensitiveKeyKeepingEditDate(noteId: String, expected: String, sensitiveKey: String)

    @Query("UPDATE notes SET lastOpenedAt = :openedAt WHERE id = :noteId")
    suspend fun markNoteOpened(noteId: String, openedAt: Long)

    /** Archives or unarchives without touching updatedAt, so notes keep their real edit date. */
    @Query("UPDATE notes SET isArchived = :archived, isDirty = 1 WHERE id IN (:noteIds)")
    suspend fun setArchivedKeepingEditDate(noteIds: List<String>, archived: Boolean)

    // When done: keep, archive or self-destruct (see com.example.domain.WhenDone)
    @Transaction
    @Query(
        "SELECT * FROM notes WHERE isTrashed = 0 AND (" +
            "(whenDone IS NOT NULL AND doneAt IS NULL AND isArchived = 0) OR destructAt IS NOT NULL)"
    )
    suspend fun getWhenDoneCandidates(): List<NoteWithDetails>

    // The when-done updates move updatedAt forward so the change reaches other devices in Drive sync.
    @Query("UPDATE notes SET whenDone = :whenDone, expiresAt = :expiresAt, doneAt = NULL, destructAt = NULL, updatedAt = MAX(updatedAt + 1, CAST(strftime('%s','now') AS INTEGER) * 1000), isDirty = 1 WHERE id = :noteId")
    suspend fun setWhenDone(noteId: String, whenDone: String?, expiresAt: Long?)

    @Query("UPDATE notes SET doneAt = :doneAt, destructAt = :destructAt, updatedAt = MAX(updatedAt + 1, CAST(strftime('%s','now') AS INTEGER) * 1000), isDirty = 1 WHERE id = :noteId")
    suspend fun setDone(noteId: String, doneAt: Long, destructAt: Long?)

    @Query("UPDATE notes SET doneAt = :doneAt, isArchived = 1, updatedAt = MAX(updatedAt + 1, CAST(strftime('%s','now') AS INTEGER) * 1000), isDirty = 1 WHERE id = :noteId")
    suspend fun archiveAsDone(noteId: String, doneAt: Long)

    /** Cancels a self-destruct countdown and turns the when-done action off, so it doesn't start again. */
    @Query("UPDATE notes SET whenDone = NULL, destructAt = NULL, updatedAt = MAX(updatedAt + 1, CAST(strftime('%s','now') AS INTEGER) * 1000), isDirty = 1 WHERE id = :noteId")
    suspend fun keepNote(noteId: String)

    /** Moves a note to Trash (restorable) without rewriting its content, so locked notes stay sealed. */
    @Query("UPDATE notes SET isTrashed = 1, destructAt = NULL, updatedAt = :now, isDirty = 1 WHERE id = :noteId")
    suspend fun trashAsDone(noteId: String, now: Long)

    @Query("SELECT * FROM notes WHERE isTrashed = 0 AND title != ''")
    suspend fun getTitledNotesOnce(): List<NoteEntity>

    @Query("UPDATE notes SET isDirty = 0 WHERE id IN (:noteIds)")
    suspend fun markNotesClean(noteIds: List<String>)

    /** Notes changed here are stamped with this device's name when they are uploaded. */
    @Query("UPDATE notes SET lastEditedBy = :device WHERE isDirty = 1")
    suspend fun stampEditedBy(device: String)

    @Query("UPDATE notes SET pinnedInTags = :pinnedInTags, updatedAt = MAX(updatedAt + 1, :now), isDirty = 1 WHERE id = :noteId")
    suspend fun setPinnedInTags(noteId: String, pinnedInTags: String, now: Long)

    @Query("UPDATE notes SET conflictJson = :json, updatedAt = :updatedAt, isDirty = 1 WHERE id = :noteId")
    suspend fun setSyncConflict(noteId: String, json: String?, updatedAt: Long)

    // Checklist items
    @Upsert
    suspend fun upsertChecklistItems(items: List<ChecklistItemEntity>)

    @Query("DELETE FROM checklist_items WHERE noteId = :noteId")
    suspend fun deleteChecklistItemsForNote(noteId: String)

    @Transaction
    suspend fun replaceChecklistItems(noteId: String, items: List<ChecklistItemEntity>) {
        deleteChecklistItemsForNote(noteId)
        if (items.isNotEmpty()) {
            upsertChecklistItems(items)
        }
    }

    // Hierarchical tags
    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    fun observeAllTags(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    suspend fun getAllTagsOnce(): List<TagEntity>

    @Upsert
    suspend fun upsertTag(tag: TagEntity)

    @Query("UPDATE tags SET parentId = :newParentId WHERE parentId = :oldParentId")
    suspend fun reparentChildTags(oldParentId: String, newParentId: String?)

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteTag(tagId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun attachTagToNote(crossRef: NoteTagCrossRef)

    @Query("DELETE FROM note_tag_cross_ref WHERE noteId = :noteId AND tagId = :tagId")
    suspend fun detachTagFromNote(noteId: String, tagId: String)

    @Query("DELETE FROM note_tag_cross_ref WHERE noteId = :noteId")
    suspend fun clearTagsForNote(noteId: String)

    // Attachments
    @Upsert
    suspend fun upsertAttachment(attachment: AttachmentEntity)

    @Query("SELECT noteId FROM attachments WHERE id = :attachmentId LIMIT 1")
    suspend fun getAttachmentNoteId(attachmentId: String): String?

    @Query("DELETE FROM attachments WHERE id = :attachmentId")
    suspend fun deleteAttachment(attachmentId: String)

    @Query("UPDATE attachments SET transcript = :transcript WHERE id = :attachmentId")
    suspend fun setAttachmentTranscript(attachmentId: String, transcript: String)

    // Version history
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVersion(version: NoteVersionEntity)

    @Query("SELECT * FROM note_versions WHERE noteId = :noteId ORDER BY savedAt DESC")
    fun observeVersionsForNote(noteId: String): Flow<List<NoteVersionEntity>>

    /** Keeps the newest [keep] versions of a note and deletes the rest. */
    @Query(
        "DELETE FROM note_versions WHERE noteId = :noteId AND id NOT IN " +
            "(SELECT id FROM note_versions WHERE noteId = :noteId ORDER BY savedAt DESC LIMIT :keep)"
    )
    suspend fun pruneVersions(noteId: String, keep: Int)

    // Templates
    @Query("SELECT * FROM note_templates ORDER BY isBuiltIn DESC, name ASC")
    fun observeTemplates(): Flow<List<NoteTemplateEntity>>

    @Query("SELECT COUNT(*) FROM note_templates")
    suspend fun countTemplates(): Int

    @Upsert
    suspend fun upsertTemplates(templates: List<NoteTemplateEntity>)

    @Upsert
    suspend fun upsertTemplate(template: NoteTemplateEntity)

    @Query("DELETE FROM note_templates WHERE id = :templateId")
    suspend fun deleteTemplate(templateId: String)

    // Cross-app sync logs
    @Query("SELECT * FROM cross_app_sync_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeSyncLogs(): Flow<List<CrossAppSyncLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSyncLog(log: CrossAppSyncLogEntity)

    @Query("DELETE FROM cross_app_sync_logs")
    suspend fun clearSyncLogs()

    // Lock screen notes
    @Transaction
    @Query("SELECT * FROM notes WHERE pinnedToLockScreen = 1 AND isTrashed = 0")
    suspend fun getLockScreenNotes(): List<NoteWithDetails>

    @Query("UPDATE notes SET pinnedToLockScreen = :pinned WHERE id = :noteId")
    suspend fun setPinnedToLockScreen(noteId: String, pinned: Boolean)

    // Live shared checklists
    @Query("SELECT * FROM shared_checklists")
    fun observeSharedChecklists(): Flow<List<SharedChecklistEntity>>

    @Query("SELECT * FROM shared_checklists")
    suspend fun getSharedChecklists(): List<SharedChecklistEntity>

    @Query("SELECT * FROM shared_checklists WHERE noteId = :noteId")
    suspend fun getSharedChecklist(noteId: String): SharedChecklistEntity?

    @Query("SELECT * FROM shared_checklists WHERE driveFileId = :fileId LIMIT 1")
    suspend fun findSharedChecklistByFileId(fileId: String): SharedChecklistEntity?

    @Upsert
    suspend fun upsertSharedChecklist(entity: SharedChecklistEntity)

    @Query("DELETE FROM shared_checklists WHERE noteId = :noteId")
    suspend fun deleteSharedChecklist(noteId: String)

    // --- Google Tasks links (v5) ---
    @Query("SELECT * FROM google_task_links")
    suspend fun getGoogleTaskLinks(): List<GoogleTaskLinkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoogleTaskLinks(links: List<GoogleTaskLinkEntity>)

    @Query("DELETE FROM google_task_links WHERE itemId IN (:itemIds)")
    suspend fun deleteGoogleTaskLinks(itemIds: List<String>)

    @Query("DELETE FROM google_task_links")
    suspend fun clearGoogleTaskLinks()

    @Query("SELECT COUNT(*) FROM google_task_links")
    fun observeGoogleTaskLinkCount(): Flow<Int>

    @Query("SELECT * FROM checklist_items WHERE id IN (:itemIds)")
    suspend fun getChecklistItemsByIds(itemIds: List<String>): List<ChecklistItemEntity>

    @Upsert
    suspend fun upsertChecklistItem(item: ChecklistItemEntity)

    @Query("UPDATE notes SET updatedAt = MAX(updatedAt + 1, :now), isDirty = 1 WHERE id = :noteId")
    suspend fun touchNote(noteId: String, now: Long = System.currentTimeMillis())

    // --- Calendar-attached notes (v5) ---
    @Query("SELECT * FROM notes WHERE attachedEventId IS NOT NULL AND isTrashed = 0")
    suspend fun getNotesAttachedToEvents(): List<NoteEntity>

    @Query(
        "UPDATE notes SET attachedEventId = :eventId, attachedEventTitle = :title, attachedEventStart = :start, " +
            "isDirty = 1 WHERE id = :noteId"
    )
    suspend fun setAttachedEvent(noteId: String, eventId: Long?, title: String?, start: Long?)

    // --- Google Docs and capture source (v5) ---
    @Query("UPDATE notes SET googleDocId = :docId WHERE id = :noteId")
    suspend fun setGoogleDocId(noteId: String, docId: String?)

    @Query("UPDATE notes SET sourceUrl = :url, sourceLabel = :label WHERE id = :noteId")
    suspend fun setNoteSource(noteId: String, url: String?, label: String?)

    // --- Contact mentions (v5) ---
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNoteContact(contact: NoteContactEntity)

    @Query("DELETE FROM note_contacts WHERE noteId = :noteId AND contactKey = :contactKey")
    suspend fun deleteNoteContact(noteId: String, contactKey: String)

    @Query("SELECT * FROM note_contacts WHERE noteId = :noteId ORDER BY displayName COLLATE NOCASE")
    fun observeContactsForNote(noteId: String): Flow<List<NoteContactEntity>>

    @Query("SELECT * FROM note_contacts ORDER BY displayName COLLATE NOCASE")
    fun observeAllNoteContacts(): Flow<List<NoteContactEntity>>

    @Query("SELECT * FROM note_contacts")
    suspend fun getAllNoteContactsOnce(): List<NoteContactEntity>
}

/** v1 -> v2: lock screen pins, voice transcripts and live shared checklists. Keeps all notes. */

@Database(
    entities = [
        NoteEntity::class,
        ChecklistItemEntity::class,
        TagEntity::class,
        NoteTagCrossRef::class,
        AttachmentEntity::class,
        NoteVersionEntity::class,
        NoteTemplateEntity::class,
        CrossAppSyncLogEntity::class,
        SharedChecklistEntity::class,
        GoogleTaskLinkEntity::class,
        NoteContactEntity::class,
    ],
    version = 9,
    exportSchema = true
)
abstract class MyKeepDatabase : RoomDatabase() {
    abstract fun dao(): MyKeepDao

    companion object {
        @Volatile
        private var INSTANCE: MyKeepDatabase? = null

        const val DATABASE_NAME = "mykeep_editorial.db"

        fun getInstance(context: Context): MyKeepDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: build(context).also { INSTANCE = it }
            }
        }

        /** Builds the on-disk database with every migration; also used by the migration tests. */
        fun build(context: Context, name: String = DATABASE_NAME): MyKeepDatabase =
            Room.databaseBuilder(context.applicationContext, MyKeepDatabase::class.java, name)
                .addMigrations(*ALL_MIGRATIONS)
                // Only a downgrade (installing an older APK over a newer one) may wipe data.
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
    }
}

/** v1 → v2: recurring notes (schedule, next and last reset time on each note). */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN recurrenceRule TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN nextResetAt INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN lastResetAt INTEGER")
    }
}

/** v2 → v3: notes.lastOpenedAt for auto-archive. Existing notes count as opened when last edited. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN lastOpenedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE notes SET lastOpenedAt = updatedAt")
    }
}

/**
 * v3 → v4: lock-screen notes, voice transcripts and live shared checklists.
 * Voice notes recorded before v4 kept a short transcript excerpt in the caption.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN pinnedToLockScreen INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE attachments ADD COLUMN transcript TEXT NOT NULL DEFAULT ''")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `shared_checklists` (" +
                "`noteId` TEXT NOT NULL, `driveFileId` TEXT NOT NULL, `isOwner` INTEGER NOT NULL, " +
                "`baseSnapshotJson` TEXT NOT NULL, `baseTitle` TEXT NOT NULL, `lastSyncedAt` INTEGER NOT NULL, " +
                "`sharedWith` TEXT NOT NULL, PRIMARY KEY(`noteId`), " +
                "FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("UPDATE attachments SET transcript = caption WHERE type = 'VOICE'")
    }
}

/**
 * v5 → v6: Google apps. Notes can be attached to a calendar event, remember the Google Doc they
 * were sent to and where they were captured from (e.g. a Gmail thread); checklist items can be
 * linked to Google Tasks; notes can @mention contacts. Only adds columns and tables.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN attachedEventId INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN attachedEventTitle TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN attachedEventStart INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN googleDocId TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN sourceUrl TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN sourceLabel TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `google_task_links` (`itemId` TEXT NOT NULL, `noteId` TEXT NOT NULL, " +
                "`taskListId` TEXT NOT NULL, `taskId` TEXT NOT NULL, `syncedTitle` TEXT NOT NULL, " +
                "`syncedChecked` INTEGER NOT NULL, `syncedDue` TEXT, `syncedAt` INTEGER NOT NULL, PRIMARY KEY(`itemId`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_google_task_links_noteId` ON `google_task_links` (`noteId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_google_task_links_taskId` ON `google_task_links` (`taskId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `note_contacts` (`noteId` TEXT NOT NULL, `contactKey` TEXT NOT NULL, " +
                "`displayName` TEXT NOT NULL, `phone` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`noteId`, `contactKey`), FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_contacts_contactKey` ON `note_contacts` (`contactKey`)")
    }
}

/**
 * Every schema migration, in order. Room keeps user data across app updates only if each version
 * step has a migration here: bump the @Database version, add a Migration and list it, and add a
 * test in MyKeepMigrationTest against the exported schema in app/schemas.
 */
/** v4 → v5: sensitive notes, each with its own password (notes.sensitiveKey). */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN sensitiveKey TEXT")
    }
}

/** v6 → v7: reminders with a "when done" action (keep, archive or self-destruct). */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN whenDone TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN expiresAt INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN doneAt INTEGER")
        db.execSQL("ALTER TABLE notes ADD COLUMN destructAt INTEGER")
    }
}

/** v7 → v8: pin within a tag, which device last changed a note, and sync conflicts. Only adds columns. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN pinnedInTags TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE notes ADD COLUMN lastEditedBy TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN conflictJson TEXT")
    }
}

/** v8 → v9: custom note covers and custom (drag) order. Only adds columns. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN coverKey TEXT")
        db.execSQL("ALTER TABLE notes ADD COLUMN manualOrder REAL NOT NULL DEFAULT 0")
    }
}

val ALL_MIGRATIONS: Array<Migration> = arrayOf(
    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
)
