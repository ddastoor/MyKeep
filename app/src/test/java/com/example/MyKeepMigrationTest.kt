package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ALL_MIGRATIONS
import com.example.data.local.MyKeepDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Checks that app updates keep users' notes. Each test builds a database exactly as an older app
 * version created it, from the schema Room exported for that version (app/schemas), then opens
 * it with the current app database and its migrations. Room validates every table against the
 * current entities on open, so a missing or wrong migration fails here instead of wiping data.
 */
@RunWith(RobolectricTestRunner::class)
class MyKeepMigrationTest {

    private val dbName = "migration-test.db"
    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
    }

    @After
    fun teardown() {
        context.deleteDatabase(dbName)
    }

    private fun schemaFile(version: Int): File {
        val relative = "schemas/${MyKeepDatabase::class.java.name}/$version.json"
        // Unit tests run from the module directory; fall back to the project root.
        return listOf(File(relative), File("app/$relative")).first { it.exists() }
    }

    /** Creates [dbName] the way the app at [version] created it, then runs [seed] on it. */
    private fun createDatabaseAtVersion(version: Int, seed: SQLiteDatabase.() -> Unit) {
        val schema = JSONObject(schemaFile(version).readText()).getJSONObject("database")
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(dbName).apply { parentFile?.mkdirs() }, null)
        db.use {
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                it.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                if (indices != null) {
                    for (j in 0 until indices.length()) {
                        it.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                    }
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) it.execSQL(setup.getString(i))
            it.version = version
            it.seed()
        }
    }

    private fun openCurrent(): MyKeepDatabase = Room.databaseBuilder(context, MyKeepDatabase::class.java, dbName)
        .addMigrations(*ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `every past schema version is exported`() {
        val db = openCurrent()
        val current = try { db.openHelper.readableDatabase.version } finally { db.close() }
        // Each version after the first also needs a migration from the one before it.
        assertEquals(current - 1, ALL_MIGRATIONS.size)
        (1..current).forEach { assertTrue("missing schema $it", schemaFile(it).exists()) }
    }

    @Test
    fun `a version 1 database is migrated with its notes, checklist and tags intact`() {
        createDatabaseAtVersion(1) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   locationRadiusMeters, isGeofenceActive, autoSyncCalendar, createdAt, updatedAt, isDirty)
                   VALUES ('n1', 'Packing', 'Kept across the update', 'CHECKLIST', 'GREEN', 1, 0, 0, 0, 150.0, 0, 0, 100, 200, 0)"""
            )
            execSQL("INSERT INTO checklist_items (id, noteId, text, isChecked, sortOrder, indentLevel) VALUES ('i1', 'n1', 'Passport', 1, 0, 0)")
            execSQL("INSERT INTO tags (id, name, parentId, colorHex, createdAt) VALUES ('t1', 'Travel', NULL, 0, 1)")
            execSQL("INSERT INTO note_tag_cross_ref (noteId, tagId) VALUES ('n1', 't1')")
        }

        val db = openCurrent()
        try {
            val details = runBlocking { db.dao().getNoteByIdOnce("n1") }!!
            assertEquals("Packing", details.note.title)
            assertEquals("Kept across the update", details.note.body)
            assertTrue(details.note.isPinned)
            assertEquals(listOf("Passport" to true), details.sortedChecklist.map { it.text to it.isChecked })
            assertEquals(listOf("Travel"), details.tags.map { it.name })
            assertNull(details.note.recurrenceRule)
            assertNull(details.note.nextResetAt)
            assertNull(details.note.lastResetAt)
            assertEquals(200L, details.note.lastOpenedAt)
        } finally {
            db.close()
        }
    }

    @Test
    fun `a version 2 database gains lastOpenedAt from each note's edit date`() {
        createDatabaseAtVersion(2) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   locationRadiusMeters, isGeofenceActive, autoSyncCalendar, createdAt, updatedAt, isDirty, recurrenceRule)
                   VALUES ('n2', 'Weekly shop', 'Milk', 'TEXT', 'DEFAULT', 0, 0, 0, 0, 150.0, 0, 0, 100, 5000, 0, 'WEEKLY')"""
            )
        }

        val db = openCurrent()
        try {
            val note = runBlocking { db.dao().getNoteByIdOnce("n2") }!!.note
            assertEquals("Weekly shop", note.title)
            assertEquals("WEEKLY", note.recurrenceRule)
            assertEquals(5000L, note.lastOpenedAt)
        } finally {
            db.close()
        }
    }

    @Test
    fun `a populated version 1 database upgrades to the latest version with notes, voice transcripts and tags intact`() {
        createDatabaseAtVersion(1) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   locationRadiusMeters, isGeofenceActive, autoSyncCalendar, createdAt, updatedAt, isDirty)
                   VALUES ('n1', 'Car memo', 'Errands', 'TEXT', 'DEFAULT', 0, 0, 0, 0, 150.0, 0, 0, 100, 300, 0)"""
            )
            execSQL(
                """INSERT INTO attachments (id, noteId, type, localPath, caption, mimeType, durationMs, createdAt)
                   VALUES ('a1', 'n1', 'VOICE', '/x/memo.m4a', 'pick up the dry cleaning', 'audio/mp4', 4000, 1)"""
            )
            execSQL(
                """INSERT INTO attachments (id, noteId, type, localPath, caption, mimeType, durationMs, createdAt)
                   VALUES ('a2', 'n1', 'IMAGE', '/x/photo.jpg', 'receipt', 'image/jpeg', 0, 2)"""
            )
            execSQL("INSERT INTO tags (id, name, parentId, colorHex, createdAt) VALUES ('t1', 'Errands', NULL, 0, 1)")
            execSQL("INSERT INTO note_tag_cross_ref (noteId, tagId) VALUES ('n1', 't1')")
        }

        val db = openCurrent()
        try {
            assertEquals(ALL_MIGRATIONS.size + 1, db.openHelper.readableDatabase.version)
            assertEquals(null, runBlocking { db.dao().getNoteByIdOnce("n1") }!!.note.sensitiveKey)
            val details = runBlocking { db.dao().getNoteByIdOnce("n1") }!!
            assertEquals("Car memo", details.note.title)
            assertEquals("Errands", details.note.body)
            assertEquals(300L, details.note.lastOpenedAt)
            assertEquals(false, details.note.pinnedToLockScreen)
            assertEquals(listOf("Errands"), details.tags.map { it.name })
            val byId = details.attachments.associateBy { it.id }
            assertEquals("pick up the dry cleaning", byId.getValue("a1").transcript)
            assertEquals("", byId.getValue("a2").transcript)
            assertEquals("receipt", byId.getValue("a2").caption)
            // The new shared_checklists table exists and is usable.
            assertTrue(runBlocking { db.dao().getSharedChecklists() }.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `a version 3 database gains lock-screen pins and voice transcripts`() {
        createDatabaseAtVersion(3) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   locationRadiusMeters, isGeofenceActive, autoSyncCalendar, createdAt, updatedAt, isDirty, lastOpenedAt)
                   VALUES ('n3', 'Shopping', '', 'CHECKLIST', 'DEFAULT', 0, 0, 0, 0, 150.0, 0, 0, 100, 200, 0, 777)"""
            )
            execSQL("INSERT INTO checklist_items (id, noteId, text, isChecked, sortOrder, indentLevel) VALUES ('i3', 'n3', 'Bread', 0, 0, 0)")
        }

        val db = openCurrent()
        try {
            val details = runBlocking { db.dao().getNoteByIdOnce("n3") }!!
            assertEquals(777L, details.note.lastOpenedAt)
            assertEquals(false, details.note.pinnedToLockScreen)
            assertEquals(listOf("Bread"), details.sortedChecklist.map { it.text })
        } finally {
            db.close()
        }
    }

    @Test
    fun `a version 5 database gains calendar, Google Docs, source, Tasks and contact fields`() {
        createDatabaseAtVersion(5) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   reminderTimeMillis, locationRadiusMeters, isGeofenceActive, calendarEventId, autoSyncCalendar,
                   createdAt, updatedAt, isDirty, lastOpenedAt, pinnedToLockScreen)
                   VALUES ('n4', 'Groceries', '', 'CHECKLIST', 'DEFAULT', 0, 0, 0, 0, 5000, 150.0, 0, 42, 0, 100, 200, 0, 300, 1)"""
            )
            execSQL("INSERT INTO checklist_items (id, noteId, text, isChecked, sortOrder, indentLevel) VALUES ('i4', 'n4', 'Milk friday', 0, 0, 0)")
        }

        val db = openCurrent()
        try {
            val details = runBlocking { db.dao().getNoteByIdOnce("n4") }!!
            assertEquals("Groceries", details.note.title)
            assertEquals(5000L, details.note.reminderTimeMillis)
            assertEquals(42L, details.note.calendarEventId)
            assertEquals(true, details.note.pinnedToLockScreen)
            assertNull(details.note.attachedEventId)
            assertNull(details.note.googleDocId)
            assertNull(details.note.sourceUrl)
            assertEquals(listOf("Milk friday"), details.sortedChecklist.map { it.text })
            // The new tables exist and work.
            runBlocking {
                db.dao().upsertGoogleTaskLinks(
                    listOf(com.example.data.local.GoogleTaskLinkEntity("i4", "n4", "L", "T", "Milk friday", false, "2026-12-25"))
                )
                assertEquals("T", db.dao().getGoogleTaskLinks().single().taskId)
                db.dao().upsertNoteContact(com.example.data.local.NoteContactEntity("n4", "lookup-1", "Sam", "+15550100"))
                db.dao().setAttachedEvent("n4", 7L, "Standup", 10_000L)
                assertEquals(7L, db.dao().getNoteByIdOnce("n4")!!.note.attachedEventId)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `a version 6 database gains when-done fields, all empty`() {
        createDatabaseAtVersion(6) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   reminderTimeMillis, locationRadiusMeters, isGeofenceActive, autoSyncCalendar,
                   createdAt, updatedAt, isDirty, lastOpenedAt, pinnedToLockScreen, sourceLabel)
                   VALUES ('n6', 'Trip', 'Pack', 'TEXT', 'DEFAULT', 0, 0, 0, 0, 7000, 150.0, 0, 0, 100, 200, 0, 300, 0, 'Gmail: Trip')"""
            )
        }

        val db = openCurrent()
        try {
            val note = runBlocking { db.dao().getNoteByIdOnce("n6") }!!.note
            assertEquals("Trip", note.title)
            assertEquals(7000L, note.reminderTimeMillis)
            assertEquals("Gmail: Trip", note.sourceLabel)
            assertNull(note.whenDone)
            assertNull(note.expiresAt)
            assertNull(note.doneAt)
            assertNull(note.destructAt)
            runBlocking {
                db.dao().setWhenDone("n6", "SELF_DESTRUCT", 9000L)
                assertEquals("SELF_DESTRUCT", db.dao().getNoteByIdOnce("n6")!!.note.whenDone)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `a version 7 database gains tag pins, last-edited device and conflict fields, all empty`() {
        createDatabaseAtVersion(7) {
            execSQL(
                """INSERT INTO notes (id, title, body, noteType, colorKey, isPinned, isArchived, isTrashed, isLocked,
                   reminderTimeMillis, locationRadiusMeters, isGeofenceActive, autoSyncCalendar,
                   createdAt, updatedAt, isDirty, lastOpenedAt, pinnedToLockScreen, whenDone)
                   VALUES ('n7', 'Plan', 'Steps', 'TEXT', 'DEFAULT', 1, 0, 0, 0, 7000, 150.0, 0, 0, 100, 200, 0, 300, 0, 'ARCHIVE')"""
            )
        }

        val db = openCurrent()
        try {
            val note = runBlocking { db.dao().getNoteByIdOnce("n7") }!!.note
            assertEquals("Plan", note.title)
            assertEquals("ARCHIVE", note.whenDone)
            assertEquals(true, note.isPinned)
            assertEquals("", note.pinnedInTags)
            assertNull(note.lastEditedBy)
            assertNull(note.conflictJson)
        } finally {
            db.close()
        }
    }

    /**
     * The broadest guard: fills *every column of every table* that existed in v1 (the schema of the
     * first public release, 1.0.0) with distinct values, upgrades through the production database
     * builder, and checks that each value is still there. A migration that recreates a table and
     * forgets a column, truncates text or drops a table fails this.
     */
    @Test
    fun `every v1 table and column survives the upgrade to the latest version unchanged`() {
        val v1 = JSONObject(schemaFile(1).readText()).getJSONObject("database").getJSONArray("entities")
        val expected = linkedMapOf<String, Map<String, Any?>>()

        fun valueFor(table: String, column: String, affinity: String, notNull: Boolean, n: Int): Any? = when {
            table == "notes" && column == "id" -> "n1"
            table == "tags" && column == "id" -> "t1"
            column == "noteId" -> "n1"
            column == "tagId" -> "t1"
            column == "parentId" -> null
            affinity == "TEXT" && column == "id" -> "$table-1"
            affinity == "TEXT" -> "$table.$column · ünïcödé ✓ 日本語"
            affinity == "REAL" -> 10.5 + n
            affinity == "INTEGER" -> if (column.startsWith("is") || column.startsWith("auto")) 1L else 1_000L + n
            !notNull -> null
            else -> "x"
        }

        createDatabaseAtVersion(1) {
            for (i in 0 until v1.length()) {
                val entity = v1.getJSONObject(i)
                val table = entity.getString("tableName")
                val fields = entity.getJSONArray("fields")
                val row = linkedMapOf<String, Any?>()
                for (j in 0 until fields.length()) {
                    val f = fields.getJSONObject(j)
                    val column = f.getString("columnName")
                    row[column] = valueFor(table, column, f.getString("affinity"), f.optBoolean("notNull"), j)
                }
                val cv = android.content.ContentValues()
                row.forEach { (k, v) ->
                    when (v) {
                        null -> cv.putNull(k)
                        is String -> cv.put(k, v)
                        is Long -> cv.put(k, v)
                        is Double -> cv.put(k, v)
                    }
                }
                insertOrThrow(table, null, cv)
                expected[table] = row
            }
        }

        val db = MyKeepDatabase.build(context, dbName)
        try {
            val sql = db.openHelper.readableDatabase
            assertEquals(ALL_MIGRATIONS.size + 1, sql.version)
            expected.forEach { (table, row) ->
                sql.query("SELECT ${row.keys.joinToString { "`$it`" }} FROM `$table`").use { c ->
                    assertEquals("row count in $table", 1, c.count)
                    c.moveToFirst()
                    row.keys.forEachIndexed { idx, column ->
                        val actual: Any? = when (c.getType(idx)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> null
                            android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(idx)
                            android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(idx)
                            else -> c.getString(idx)
                        }
                        assertEquals("$table.$column", row[column], actual)
                    }
                }
            }
        } finally {
            db.close()
        }
    }
}
