package com.example.domain

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sync conflicts, per-note sync state and scheduled backups, shared with the web app
 * (web/src/domain/reliability.ts). The conflict snapshot is JSON both apps read and write.
 */
object SyncConflict {
    data class Item(val text: String, val isChecked: Boolean, val indentLevel: Int)

    data class Snapshot(
        val title: String,
        val body: String,
        val noteType: String,
        val checklist: List<Item>,
        val updatedAt: Long,
        val device: String,
    )

    fun toJson(s: Snapshot): String = JSONObject().apply {
        put("title", s.title)
        put("body", s.body)
        put("noteType", s.noteType)
        put("checklist", JSONArray().apply {
            s.checklist.forEach { put(JSONObject().put("text", it.text).put("isChecked", it.isChecked).put("indentLevel", it.indentLevel)) }
        })
        put("updatedAt", s.updatedAt)
        put("device", s.device)
    }.toString()

    fun parse(raw: String?): Snapshot? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("checklist") ?: JSONArray()
            Snapshot(
                title = o.optString("title"),
                body = o.optString("body"),
                noteType = if (o.optString("noteType") == "CHECKLIST") "CHECKLIST" else "TEXT",
                checklist = (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    Item(c.optString("text"), c.optBoolean("isChecked"), c.optInt("indentLevel"))
                },
                updatedAt = o.optLong("updatedAt"),
                device = o.optString("device").ifBlank { "another device" },
            )
        }.getOrNull()
    }

    /** True when two copies differ in what the user wrote (title, text, list items and ticks). */
    fun contentDiffers(
        aTitle: String, aBody: String, aItems: List<Pair<String, Boolean>>,
        bTitle: String, bBody: String, bItems: List<Pair<String, Boolean>>,
    ): Boolean = aTitle.trim() != bTitle.trim() || aBody.trim() != bBody.trim() ||
        aItems.map { it.first.trim() to it.second } != bItems.map { it.first.trim() to it.second }

    /**
     * A conflict: the local copy changed since the last sync ([localDirty]), the remote one is newer
     * than that sync, and their text differs. Private notes are left to last-write-wins.
     */
    fun isConflict(localDirty: Boolean, isPrivate: Boolean, remoteUpdatedAt: Long, lastSyncedAt: Long, differs: Boolean): Boolean =
        lastSyncedAt > 0 && localDirty && !isPrivate && remoteUpdatedAt > lastSyncedAt && differs

    /** Both texts without repeating the paragraphs they share. */
    fun mergeText(a: String, b: String): String {
        if (a.isBlank()) return b
        if (b.isBlank() || a.contains(b.trim())) return a
        if (b.contains(a.trim())) return b
        val have = a.split(Regex("""\n\s*\n""")).map { it.trim() }.toSet()
        val add = b.split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotEmpty() && it !in have }
        return if (add.isEmpty()) a else a.trimEnd() + "\n\n" + add.joinToString("\n\n")
    }

    /** Merged list items: these first, then the other side's that aren't here yet. */
    fun mergeItems(mine: List<Item>, other: List<Item>): List<Item> {
        val seen = mine.map { it.text.trim().lowercase() }.toSet()
        return mine + other.filter { it.text.isNotBlank() && it.text.trim().lowercase() !in seen }
    }

    data class DiffRow(val left: String?, val right: String?, val same: Boolean)

    /** Line-by-line alignment of two versions for the side-by-side view (longest common subsequence). */
    fun sideBySide(left: String, right: String): List<DiffRow> {
        val a = left.split('\n')
        val b = right.split('\n')
        val n = a.size
        val m = b.size
        if (n.toLong() * m > 250_000) {
            return List(maxOf(n, m)) { i -> DiffRow(a.getOrNull(i), b.getOrNull(i), a.getOrNull(i) == b.getOrNull(i)) }
        }
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val rows = mutableListOf<DiffRow>()
        var i = 0
        var j = 0
        while (i < n || j < m) {
            when {
                i < n && j < m && a[i] == b[j] -> { rows += DiffRow(a[i], b[j], true); i++; j++ }
                j < m && (i >= n || dp[i][j + 1] >= dp[i + 1][j]) -> rows += DiffRow(null, b[j++], false)
                else -> rows += DiffRow(a[i++], null, false)
            }
        }
        return rows
    }

    fun comparableText(title: String, body: String, items: List<Item>): String =
        (listOfNotNull(title.takeIf { it.isNotBlank() }?.let { "# $it" }, body.takeIf { it.isNotEmpty() }) +
            items.map { "  ".repeat(it.indentLevel) + (if (it.isChecked) "[x] " else "[ ] ") + it.text }).joinToString("\n")
}

/** Whether a note has reached Google Drive. */
enum class NoteSyncState(val label: String) {
    OFF("Not synced (sync is off)"),
    SYNCED("Synced with Google Drive"),
    PENDING("Waiting to sync"),
    FAILED("Sync failed; will retry");

    companion object {
        fun of(isDirty: Boolean, connected: Boolean, lastSyncFailed: Boolean): NoteSyncState = when {
            !connected -> OFF
            !isDirty -> SYNCED
            lastSyncFailed -> FAILED
            else -> PENDING
        }
    }
}

/**
 * When Drive sync runs on its own, and what the app says about it. Same timings and wording as the
 * web app (web/src/domain/reliability.ts, `AUTO_SYNC` and `syncOverview`).
 */
object AutoSync {
    /** Quiet time after the last edit before the change goes to Drive. */
    const val EDIT_DELAY_MS = 3_000L
    /** How often other devices' changes are pulled while the app is open. */
    const val FOREGROUND_PULL_MS = 120_000L
    /** Background sync on the phone (WorkManager's shortest period is 15 minutes). */
    const val BACKGROUND_PULL_MINUTES = 30L
    private const val FIRST_RETRY_MS = 5_000L
    private const val MAX_RETRY_MS = 5 * 60_000L

    /** Wait before retry number [failures] (1 = first retry): 5s, 10s, 20s… up to 5 minutes. */
    fun retryDelayMs(failures: Int): Long {
        if (failures <= 0) return 0L
        val shift = (failures - 1).coerceAtMost(16)
        return (FIRST_RETRY_MS shl shift).coerceAtMost(MAX_RETRY_MS)
    }

    enum class State { OFF, SYNCED, SYNCING, PENDING, OFFLINE, FAILED, SIGN_IN }

    data class Overview(val state: State, val label: String)

    /** One line for the sync button and the sync screen. */
    fun overview(
        connected: Boolean,
        syncing: Boolean,
        online: Boolean,
        pending: Int,
        failed: Boolean,
        needsSignIn: Boolean = false,
    ): Overview {
        val waiting = if (pending == 1) "1 change waiting" else "$pending changes waiting"
        return when {
            !connected -> Overview(State.OFF, "Sync is off")
            needsSignIn -> Overview(State.SIGN_IN, "Sign in again to sync" + if (pending > 0) " ($waiting)" else "")
            !online -> Overview(State.OFFLINE, if (pending > 0) "Offline: $waiting, syncs when you're back online" else "Offline")
            syncing -> Overview(State.SYNCING, "Syncing…")
            failed -> Overview(State.FAILED, "Sync failed, retrying" + if (pending > 0) " ($waiting)" else "")
            pending > 0 -> Overview(State.PENDING, "$waiting to sync")
            else -> Overview(State.SYNCED, "Synced")
        }
    }
}

/** Weekly JSON backups to a Drive folder, keeping the newest [KEEP]. */
object BackupSchedule {
    const val KEEP = 8
    const val WEEK_MS = 7L * 86_400_000L
    const val DEFAULT_FOLDER = "MyKeep Backups"

    fun isDue(lastBackupAt: Long, now: Long = System.currentTimeMillis(), everyMs: Long = WEEK_MS): Boolean =
        lastBackupAt <= 0 || now - lastBackupAt >= everyMs

    fun fileName(now: Long = System.currentTimeMillis()): String =
        "MyKeep backup " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(now)) + ".json"

    /** Names of backup files to delete so that only the newest [keep] stay (others in the folder are left alone). */
    fun toPrune(names: List<String>, keep: Int = KEEP): List<String> =
        names.filter { it.startsWith("MyKeep backup ") && it.endsWith(".json") }.sortedDescending().drop(keep)

    // ---------------- Backup health check (same as web/src/domain/reliability.ts) ----------------
    /** How often the newest backup is downloaded and test-restored. */
    const val VERIFY_EVERY_MS = 30L * 86_400_000L

    fun isVerifyDue(lastVerifiedAt: Long, lastBackupAt: Long, now: Long = System.currentTimeMillis()): Boolean =
        lastBackupAt > 0 && (lastVerifiedAt <= 0 || now - lastVerifiedAt >= VERIFY_EVERY_MS)

    /** What a test restore of a backup found. */
    data class Stats(val notes: Int, val tags: Int, val lockedNotes: Int, val hasVault: Boolean, val exportedAt: Long)

    data class Verdict(val ok: Boolean, val message: String)

    fun verdict(s: Stats, liveNotesNow: Int): Verdict {
        val notes = "${s.notes} note${if (s.notes == 1) "" else "s"}"
        return when {
            s.notes == 0 && liveNotesNow > 0 -> Verdict(false, "The newest backup has no notes in it. Back up now and check again.")
            s.lockedNotes > 0 && !s.hasVault -> Verdict(false, "The newest backup has ${s.lockedNotes} locked note${if (s.lockedNotes == 1) "" else "s"} but no vault key, so they couldn't be opened after a restore. Back up now and check again.")
            liveNotesNow >= 10 && s.notes < liveNotesNow / 2.0 -> Verdict(false, "The newest backup has only $notes, but you have $liveNotesNow now. Back up now and check again.")
            else -> Verdict(true, "Restore test passed: $notes and ${s.tags} tag${if (s.tags == 1) "" else "s"} can be brought back.")
        }
    }
}
