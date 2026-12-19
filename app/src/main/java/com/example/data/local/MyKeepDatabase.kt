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
import android.content.Context
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Update
    suspend fun updateNote(note: NoteEntity)

    @Query("DELETE FROM notes WHERE id = :noteId")
    suspend fun deleteNotePermanently(noteId: String)

    @Query("DELETE FROM notes WHERE isTrashed = 1")
    suspend fun emptyTrash()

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
val MIGRATION_1_2 = object : Migration(1, 2) {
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
        // Voice notes recorded before v2 kept a short transcript excerpt in the caption.
        db.execSQL("UPDATE attachments SET transcript = caption WHERE type = 'VOICE'")
    }
}

val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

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
    version = 2,
    exportSchema = false
)
abstract class MyKeepDatabase : RoomDatabase() {
    abstract fun dao(): MyKeepDao

    companion object {
        @Volatile
        private var INSTANCE: MyKeepDatabase? = null

        fun getInstance(context: Context): MyKeepDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MyKeepDatabase::class.java,
                    "mykeep_editorial.db"
                ).addMigrations(*ALL_MIGRATIONS)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
