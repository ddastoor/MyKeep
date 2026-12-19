package com.example

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.domain.DailyNote
import com.example.domain.DateRange
import com.example.domain.PasteToChecklist
import com.example.domain.QuickSwitcher
import com.example.domain.ReadAloud
import com.example.domain.SavedSearch
import com.example.domain.Snooze
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** Same cases as web/src/domain/timeSavers.test.ts, so both apps behave alike. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimeSaversTest {

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min, 0) }.timeInMillis

    private fun note(
        title: String = "",
        body: String = "",
        updatedAt: Long = 0,
        isTrashed: Boolean = false,
        isLocked: Boolean = false,
        fingerprint: String? = null,
        items: List<Triple<String, Boolean, Int>> = emptyList(),
    ): NoteWithDetails {
        val n = NoteEntity(
            title = title, body = body, updatedAt = updatedAt, isTrashed = isTrashed, isLocked = isLocked,
            sourceFingerprint = fingerprint, noteType = if (items.isEmpty()) NoteType.TEXT else NoteType.CHECKLIST,
        )
        return NoteWithDetails(
            note = n,
            checklistItems = items.mapIndexed { i, (t, c, ind) -> ChecklistItemEntity(noteId = n.id, text = t, isChecked = c, sortOrder = i, indentLevel = ind) },
        )
    }

    @Test
    fun dateRangesStartAtLocalMidnight() {
        val now = at(2026, 12, 19, 15, 30)
        assertNull(DateRange.ANY.start(now))
        assertEquals(at(2026, 12, 19, 0), DateRange.TODAY.start(now))
        assertEquals(at(2026, 12, 13, 0), DateRange.WEEK.start(now))
        assertEquals(at(2026, 11, 20, 0), DateRange.DAYS30.start(now))
        assertEquals(at(2026, 12, 1, 0), DateRange.MONTH.start(now))
        assertEquals(at(2026, 1, 1, 0), DateRange.YEAR.start(now))
    }

    @Test
    fun savedSearchesRoundTrip() {
        val list = listOf(
            SavedSearch(name = "Receipts this month", query = "receipt", type = "IMAGES", date = DateRange.MONTH),
            SavedSearch(name = "Blue", color = "BLUE", tagId = "t1"),
        )
        assertEquals(list, SavedSearch.decodeAll(SavedSearch.encodeAll(list)))
        assertEquals(emptyList<SavedSearch>(), SavedSearch.decodeAll("not json"))
        assertEquals("“receipt” · Images · This month", SavedSearch.suggestName("receipt", "Images", null, null, DateRange.MONTH))
    }

    @Test
    fun quickSwitcherRanksTitlesFirstAndSkipsTrash() {
        val now = at(2026, 12, 19)
        val notes = listOf(
            note("Groceries", "milk eggs", updatedAt = 1),
            note("Grocery receipts", updatedAt = 2),
            note("Packing list", "passport and charger", updatedAt = 3),
            note("Old groceries", isTrashed = true, updatedAt = 9),
            note("Bank", "secret groceries", isLocked = true),
        )
        assertEquals(listOf("Grocery receipts", "Groceries"), QuickSwitcher.rank(notes, "groc", now).map { it.details.note.title })
        assertEquals(listOf("Packing list"), QuickSwitcher.rank(notes, "packing passport", now).map { it.details.note.title })
        assertTrue(QuickSwitcher.rank(notes, "packing milk", now).isEmpty())
        assertEquals(listOf("Packing list"), QuickSwitcher.rank(notes, "pkl", now).map { it.details.note.title })
        assertTrue(QuickSwitcher.rank(notes, "secret", now).isEmpty())
        assertEquals("Packing list", QuickSwitcher.rank(notes, "", now).first().details.note.title)
    }

    @Test
    fun pastedLinesBecomeItems() {
        assertNull(PasteToChecklist.parse("just milk"))
        val items = PasteToChecklist.parse("- milk\n* eggs\n\n1. bread\n2) jam\n• tea\n- [x] coffee\n- [ ] sugar\n☑ rice\n☐ dal")!!
        assertEquals(
            listOf("milk", "eggs", "bread", "jam", "tea", "coffee", "sugar", "rice", "dal"),
            items.map { it.text },
        )
        assertEquals(listOf(false, false, false, false, false, true, false, true, false), items.map { it.checked })
        val wa = PasteToChecklist.parse("[19/12/2026, 10:04] Shehnaz: onions\n  - red\n\t\t- small\r\n[19/12/26, 10:05 pm] Shehnaz: garlic")!!
        assertEquals(
            listOf(PasteToChecklist.Item("onions", false, 0), PasteToChecklist.Item("red", false, 1), PasteToChecklist.Item("small", false, 2), PasteToChecklist.Item("garlic", false, 0)),
            wa,
        )
    }

    @Test
    fun dailyNoteCarriesOverUntickedItems() {
        val now = at(2026, 12, 19, 8)
        assertEquals("daily:2026-12-19", DailyNote.key(now))
        assertEquals("Daily · Sat, 19 Dec 2026", DailyNote.title(now))
        val older = note(fingerprint = "daily:2026-12-10", items = listOf(Triple("ancient", false, 0)))
        val prev = note(fingerprint = "daily:2026-12-18", items = listOf(Triple("call bank", false, 0), Triple("done thing", true, 0), Triple("pay rent", false, 1)))
        val today = note(fingerprint = "daily:2026-12-19")
        val notes = listOf(older, prev, today)
        assertEquals(today.note.id, DailyNote.findToday(notes, now)?.note?.id)
        assertEquals(prev.note.id, DailyNote.previous(notes, now)?.note?.id)
        val carried = DailyNote.carryOver(prev, "new")
        assertEquals(listOf("call bank" to 0, "pay rent" to 1), carried.map { it.text to it.indentLevel })
        assertTrue(carried.all { it.noteId == "new" && !it.isChecked })
        assertNotEquals(prev.checklistItems.first().id, carried.first().id)
        assertNull(DailyNote.findToday(listOf(note(fingerprint = "daily:2026-12-19", isTrashed = true)), now))
    }

    @Test
    fun snoozeOffersThisEveningOnlyBefore5pm() {
        val morning = at(2026, 12, 19, 10)
        assertEquals(listOf(Snooze.Option.HOUR, Snooze.Option.EVENING, Snooze.Option.TOMORROW), Snooze.options(morning).map { it.first })
        assertEquals(listOf(Snooze.Option.HOUR, Snooze.Option.TOMORROW), Snooze.options(at(2026, 12, 19, 17, 30)).map { it.first })
        assertEquals(at(2026, 12, 19, 11), Snooze.time(Snooze.Option.HOUR, morning))
        assertEquals(at(2026, 12, 19, 18), Snooze.time(Snooze.Option.EVENING, morning))
        assertEquals(at(2026, 12, 20, 9), Snooze.time(Snooze.Option.TOMORROW, morning))
    }

    @Test
    fun readAloudSkipsMarkdownAndReadsTheList() {
        assertEquals(
            "Plan\nBold and Other note and site\none\nquote\nsee link",
            ReadAloud.speakable("## Plan\n**Bold** and [[Other note]] and [site](https://x.y)\n- one\n> quote\nsee https://a.b/c"),
        )
        val n = note("Trip", "Pack light.", items = listOf(Triple("passport", false, 0), Triple("tickets", true, 0)))
        assertEquals(listOf("Trip", "Pack light.", "1 item to do.", "passport", "1 item done.", "tickets"), ReadAloud.chunks(n))
        val body = (0 until 20).joinToString(" ") { "Sentence number $it is here." }
        val chunks = ReadAloud.chunks(note(body = body), 100)
        assertTrue(chunks.size > 5)
        assertTrue(chunks.all { it.length <= 100 })
        assertEquals(body, chunks.joinToString(" "))
    }
}
