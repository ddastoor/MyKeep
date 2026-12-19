package com.example

import com.example.domain.AgendaNote
import com.example.domain.BackupSchedule
import com.example.domain.EditingTools
import com.example.domain.EditingTools.FindOptions
import com.example.domain.MorningBriefing
import com.example.domain.NoteSyncState
import com.example.domain.SheetExport
import com.example.domain.SyncConflict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** Same cases as web/src/domain/editingReliability.test.ts, so both apps behave alike. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EditingPrivacyReliabilityTest {

    @Test
    fun `find counts case-insensitively and by whole word, and replaces literally`() {
        assertEquals(3, EditingTools.findMatches("Cat cat concat", "cat").size)
        assertEquals(2, EditingTools.findMatches("Cat cat concat", "cat", FindOptions(wholeWord = true)).size)
        assertEquals(1, EditingTools.findMatches("Cat cat concat", "cat", FindOptions(true, true)).size)
        assertEquals("\$1 \$1" to 2, EditingTools.replaceAll("a.b a.b", "a.b", "\$1"))
        assertEquals(3, EditingTools.countIn(listOf("Milk run", "buy milk", "Milk 2l"), "milk"))
    }

    @Test
    fun `tables are found, edited and inserted as Markdown`() {
        val body = "Intro\n\n| Item | Cost |\n| --- | --- |\n| Rent | 900 |\n| Food | 300 |\n\nAfter"
        val t = EditingTools.findTables(body).single()
        assertEquals(listOf(listOf("Item", "Cost"), listOf("Rent", "900"), listOf("Food", "300")), t.rows)
        assertEquals(2, t.startLine)
        assertEquals(5, t.endLine)
        val next = EditingTools.replaceTable(body, t, listOf(listOf("Item", "Cost"), listOf("Rent | flat", "950")))
        assertEquals(listOf("Rent | flat", "950"), EditingTools.findTables(next).single().rows[1])
        assertTrue(next.endsWith("\n\nAfter"))
        assertEquals("| a   |\n| --- |", EditingTools.tableToMarkdown(listOf(listOf("a"))))
        val appended = EditingTools.appendBlock("Hello", EditingTools.tableToMarkdown(EditingTools.blankTable(2, 3)))
        assertTrue(appended.startsWith("Hello\n\n| Column 1"))
        assertEquals(3, EditingTools.findTables(appended).single().rows.size)
    }

    @Test
    fun `outline lists headings outside code blocks`() {
        val o = EditingTools.outline("# Trip\ntext\n```\n# not a heading\n```\n## Day 1 ##\n### **Hotel**")
        assertEquals(listOf(Triple(1, "Trip", 0), Triple(2, "Day 1", 5), Triple(3, "Hotel", 6)), o.map { Triple(it.level, it.text, it.line) })
    }

    @Test
    fun `pins inside a tag toggle per tag`() {
        assertEquals("x,y", EditingTools.togglePinInTag("x", "y"))
        assertEquals("", EditingTools.togglePinInTag("x", "x"))
        assertEquals(setOf("a", "b"), EditingTools.pinnedTagIds(" a, b ,"))
    }

    @Test
    fun `conflicts need edits on both sides since the last sync`() {
        assertTrue(SyncConflict.isConflict(localDirty = true, isPrivate = false, remoteUpdatedAt = 300, lastSyncedAt = 100, differs = true))
        assertFalse(SyncConflict.isConflict(localDirty = false, isPrivate = false, remoteUpdatedAt = 300, lastSyncedAt = 100, differs = true))
        assertFalse(SyncConflict.isConflict(localDirty = true, isPrivate = true, remoteUpdatedAt = 300, lastSyncedAt = 100, differs = true))
        assertFalse(SyncConflict.isConflict(localDirty = true, isPrivate = false, remoteUpdatedAt = 300, lastSyncedAt = 350, differs = true))
    }

    @Test
    fun `the conflict snapshot round-trips and matches the web format`() {
        val s = SyncConflict.Snapshot("T", "a\n\nb", "CHECKLIST", listOf(SyncConflict.Item("x", true, 1)), 5, "Pixel 8")
        assertEquals(s, SyncConflict.parse(SyncConflict.toJson(s)))
        val fromWeb = SyncConflict.parse("""{"title":"List","body":"eggs","noteType":"TEXT","checklist":[],"updatedAt":200,"device":"Web (Chrome on Windows)"}""")
        assertNotNull(fromWeb)
        assertEquals("Web (Chrome on Windows)", fromWeb!!.device)
        assertEquals(null, SyncConflict.parse("not json"))
    }

    @Test
    fun `merge keeps both texts and every list item once`() {
        assertEquals("a\n\nshared\n\nb", SyncConflict.mergeText("a\n\nshared", "shared\n\nb"))
        assertEquals("abc", SyncConflict.mergeText("abc", "abc"))
        val merged = SyncConflict.mergeItems(listOf(SyncConflict.Item("x", false, 0)), listOf(SyncConflict.Item("X", false, 0), SyncConflict.Item("y", true, 0)))
        assertEquals(listOf("x", "y"), merged.map { it.text })
    }

    @Test
    fun `side by side lines up two versions`() {
        val rows = SyncConflict.sideBySide("a\nb\nc", "a\nc\nd")
        assertEquals(
            listOf(SyncConflict.DiffRow("a", "a", true), SyncConflict.DiffRow("b", null, false), SyncConflict.DiffRow("c", "c", true), SyncConflict.DiffRow(null, "d", false)),
            rows,
        )
    }

    @Test
    fun `sync state per note and backup rotation`() {
        assertEquals(NoteSyncState.OFF, NoteSyncState.of(isDirty = true, connected = false, lastSyncFailed = false))
        assertEquals(NoteSyncState.PENDING, NoteSyncState.of(true, true, false))
        assertEquals(NoteSyncState.FAILED, NoteSyncState.of(true, true, true))
        assertEquals(NoteSyncState.SYNCED, NoteSyncState.of(false, true, true))
        val names = (1..10).map { "MyKeep backup 2026-01-%02d 0900.json".format(it) }
        assertEquals(listOf(names[1], names[0]), BackupSchedule.toPrune(names + "other.json"))
        assertTrue(BackupSchedule.isDue(0))
        assertFalse(BackupSchedule.isDue(1_000, now = 2_000))
    }

    @Test
    fun `sheet rows read quantity, unit and price`() {
        assertEquals(SheetExport.Row("rice", 2.0, "kg", 120.0, false), SheetExport.parseItem("2 kg rice ₹120"))
        assertEquals(SheetExport.Row("Milk", 3.0, "", 4.5, false), SheetExport.parseItem("Milk x3 - \$4.50"))
        assertEquals(SheetExport.Row("Bread", null, "", null, false), SheetExport.parseItem("Bread"))
        assertEquals(12.0, SheetExport.parseItem("Eggs 12").quantity)
        val t = SheetExport.table(SheetExport.rows(true, "", listOf("2 kg rice ₹120" to false, "Soap, large" to true)))
        assertEquals(listOf("Item", "Quantity", "Unit", "Price", "Line total", "Done"), t[0])
        assertEquals("=SUM(E2:E3)", t.last()[4])
        assertTrue(SheetExport.toCsv(t).contains("\"Soap, large\""))
        assertTrue(SheetExport.toCsv(t).contains("rice,2,kg,120"))
    }

    @Test
    fun `agenda lists all-day events first and refresh adds only new ones`() {
        val d = Calendar.getInstance().apply { set(2026, 11, 19, 9, 0) }.timeInMillis
        val body = AgendaNote.body(listOf(AgendaNote.Event("1", "Standup", d, d + 900_000, false), AgendaNote.Event("2", "Holiday", d, d, true)))
        assertTrue(body.indexOf("Holiday") < body.indexOf("Standup"))
        val (next, added) = AgendaNote.refresh(body, listOf(AgendaNote.Event("3", "Lunch", d, d, false), AgendaNote.Event("1", "Standup", d, d, false)))
        assertEquals(1, added)
        assertTrue(next.contains("Lunch"))
    }

    @Test
    fun `morning briefing reads today's reminders and open checklist items`() {
        val now = Calendar.getInstance().apply { set(2026, 11, 19, 7, 0) }.timeInMillis
        val text = MorningBriefing.text(listOf(MorningBriefing.Reminder("Call mum", now + 3_600_000), MorningBriefing.Reminder("Tomorrow", now + 2 * 86_400_000)), listOf("Gym"), now)
        assertTrue(text, text.contains("1 reminder today"))
        assertTrue(text.contains("Call mum"))
        assertTrue(text.contains("today's checklist: Gym."))
    }
}
