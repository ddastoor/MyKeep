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

    @Query("UPDATE notes SET lastOpenedAt = :openedAt WHERE id = :noteId")
    suspend fun markNoteOpened(noteId: String, openedAt: Long)

    /** Archives or unarchives without touching updatedAt, so notes keep their real edit date. */
    @Query("UPDATE notes SET isArchived = :archived, isDirty = 1 WHERE id IN (:noteIds)")
    suspend fun setArchivedKeepingEditDate(noteIds: List<String>, archived: Boolean)

    @Query("SELECT * FROM notes WHERE isTrashed = 0 AND title != ''")
    suspend fun getTitledNotesOnce(): List<NoteEntity>

    @Query("UPDATE notes SET isDirty = 0 WHERE id IN (:noteIds)")
    suspend fun markNotesClean(noteIds: List<String>)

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
    ],
    version = 5,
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

val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
