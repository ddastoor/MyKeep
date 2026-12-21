package com.example

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.domain.AutoArchive
import com.example.domain.NoteLinks
import com.example.domain.SmartDateParser
import com.example.domain.TextStats
import com.example.domain.Timeline
import com.example.domain.VersionDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class NoteFeaturesLogicTest {

    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    /** Friday, 2026-12-18 10:00 UTC. */
    private val now: Long = Calendar.getInstance(utc).apply {
        clear()
        set(2026, Calendar.DECEMBER, 18, 10, 0, 0)
    }.timeInMillis

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance(utc).apply {
            clear()
            set(year, month, day, hour, minute, 0)
        }.timeInMillis

    private fun note(
        id: String,
        title: String,
        body: String = "",
        updatedAt: Long = now,
        items: List<String> = emptyList(),
        build: (NoteEntity) -> NoteEntity = { it },
    ) = NoteWithDetails(
        note = build(NoteEntity(id = id, title = title, body = body, createdAt = updatedAt, updatedAt = updatedAt)),
        checklistItems = items.mapIndexed { i, t -> ChecklistItemEntity(noteId = id, text = t, sortOrder = i) },
    )

    // ---- Note linking ----

    @Test
    fun `links are extracted, resolved case-insensitively and backlinks found`() {
        val groceries = note("g", "Grocery List")
        val plan = note("p", "Weekend plan", body = "Buy stuff from [[grocery list]] and see [[Missing Note]].")
        val other = note("o", "Recipes", items = listOf("Check [[Grocery  list]] first"))
        val all = listOf(groceries, plan, other)

        assertEquals(listOf("grocery list", "Missing Note"), NoteLinks.extractLinkTargets(plan.note.body))
        val outgoing = NoteLinks.outgoingLinks(plan, all)
        assertEquals("g", outgoing[0].note?.note?.id)
        assertNull(outgoing[1].note)

        val backlinks = NoteLinks.backlinks("g", "Grocery List", all).map { it.note.id }.toSet()
        assertEquals(setOf("p", "o"), backlinks)
    }

    @Test
    fun `typing double brackets produces a query and completion inserts the full link`() {
        val text = "See [[gro"
        val q = NoteLinks.activeLinkQuery(text, text.length)
        assertNotNull(q)
        assertEquals("gro", q!!.query)
        val done = NoteLinks.complete(text, text.length, q, "Grocery List")
        assertEquals("See [[Grocery List]]", done.text)
        assertEquals(done.text.length, done.cursor)

        // Closed links and other lines don't trigger suggestions.
        assertNull(NoteLinks.activeLinkQuery("See [[Grocery List]] ok", 23))
        assertNull(NoteLinks.activeLinkQuery("[[abc\nnext", 10))
    }

    @Test
    fun `suggestions rank prefix matches first and skip the current note`() {
        val all = listOf(
            note("1", "Weekly groceries"),
            note("2", "Groceries for party"),
            note("3", "Garden"),
        )
        val result = NoteLinks.suggestions("gro", all, excludeNoteId = "1").map { it.note.id }
        assertEquals(listOf("2"), result)
        assertEquals(listOf("2", "1"), NoteLinks.suggestions("gro", all, excludeNoteId = null).map { it.note.id })
    }

    @Test
    fun `renaming rewrites matching links only`() {
        val text = "[[Old name]] and [[old  NAME]] but not [[Other]]"
        assertEquals(
            "[[New name]] and [[New name]] but not [[Other]]",
            NoteLinks.renameLinks(text, "Old Name", "New name"),
        )
        val untouched = "nothing here"
        assertTrue(NoteLinks.renameLinks(untouched, "a", "b") === untouched)
    }

    @Test
    fun `prevents duplicate links across body, checklist, casing, whitespace and self-links`() {
        val body = "Check [[Grocery  List]] before driving."
        val items = listOf("Bring [[Packing List]]")

        assertTrue(NoteLinks.hasLink(body, "grocery list"))
        assertTrue(NoteLinks.hasLink(body, "  GROCERY   LIST  "))
        assertTrue(!NoteLinks.hasLink(body, "Hardware store"))
        assertTrue(!NoteLinks.hasLink(body, "   "))

        assertEquals(setOf("grocery list", "packing list"), NoteLinks.linkedTitleKeys(body, items))

        // Duplicate in body, duplicate in checklist, self-link, and blank target are all rejected.
        assertTrue(NoteLinks.alreadyLinked(body, items, "GROCERY LIST", currentTitle = "Weekend plan"))
        assertTrue(NoteLinks.alreadyLinked(body, items, "packing  list", currentTitle = "Weekend plan"))
        assertTrue(NoteLinks.alreadyLinked(body, items, "weekend   plan", currentTitle = "Weekend plan"))
        assertTrue(NoteLinks.alreadyLinked(body, items, "   ", currentTitle = "Weekend plan"))
        assertTrue(!NoteLinks.alreadyLinked(body, items, "Goa hotel", currentTitle = "Weekend plan"))

        // appendLinkIfMissing adds once and refuses duplicates / self-links / blanks.
        assertNull(NoteLinks.appendLinkIfMissing(body, items, "grocery list", "Weekend plan"))
        assertNull(NoteLinks.appendLinkIfMissing(body, items, "Packing List", "Weekend plan"))
        assertNull(NoteLinks.appendLinkIfMissing(body, items, "Weekend plan", "Weekend plan"))
        assertNull(NoteLinks.appendLinkIfMissing(body, items, "", "Weekend plan"))
        assertEquals(
            "Check [[Grocery  List]] before driving.\n[[Goa hotel]]",
            NoteLinks.appendLinkIfMissing(body, items, "  Goa hotel  ", "Weekend plan"),
        )
        assertEquals(
            "Related: [[Goa hotel]]",
            NoteLinks.appendLinkIfMissing("", emptyList(), "Goa hotel", "Weekend plan", prefix = "Related: "),
        )

        // Autocomplete suggestions omit already-linked notes.
        val all = listOf(
            note("1", "Weekend plan"),
            note("2", "Grocery List"),
            note("3", "Goa hotel"),
            note("4", "Garden notes"),
        )
        val excluded = NoteLinks.linkedTitleKeys(body, items) + NoteLinks.normalize("Weekend plan")
        assertEquals(
            listOf("3", "4"),
            NoteLinks.suggestions("g", all, excludeNoteId = "1", excludeTitles = excluded).map { it.note.id },
        )
        assertTrue(NoteLinks.suggestions("grocery", all, excludeNoteId = "1", excludeTitles = excluded).isEmpty())

        // Outgoing links deduplicate manually typed repeats and exclude self-links.
        val messy = note("1", "Weekend plan", body = "[[Goa hotel]] and [[goa  hotel]] and [[Weekend plan]]")
        val outgoing = NoteLinks.outgoingLinks(messy, all)
        assertEquals(listOf("Goa hotel"), outgoing.map { it.target })
    }

    // ---- Smart dates ----

    @Test
    fun `tomorrow 6pm becomes a reminder the next day at 18h`() {
        val m = SmartDateParser.parse("call mom tomorrow 6pm", now, utc)
        assertNotNull(m)
        assertEquals(at(2026, Calendar.DECEMBER, 19, 18), m!!.triggerAtMillis)
        assertEquals("tomorrow 6pm", m.phrase)
    }

    @Test
    fun `weekday, month-day, relative and bare times are understood`() {
        // Friday now; "on monday" is Dec 21.
        assertEquals(at(2026, Calendar.DECEMBER, 21, 15, 30), SmartDateParser.parse("dentist on monday at 3:30pm", now, utc)!!.triggerAtMillis)
        // "next friday" is the Friday of next week.
        assertEquals(at(2026, Calendar.DECEMBER, 25, 9), SmartDateParser.parse("review next friday", now, utc)!!.triggerAtMillis)
        // Month-day without a time defaults to 9 AM.
        assertEquals(at(2026, Calendar.DECEMBER, 24, 9), SmartDateParser.parse("renew passport dec 24", now, utc)!!.triggerAtMillis)
        // A date already past this year rolls to next year.
        assertEquals(at(2027, Calendar.MARCH, 3, 9), SmartDateParser.parse("taxes due 3rd of march", now, utc)!!.triggerAtMillis)
        assertEquals(now + 20 * 60_000L, SmartDateParser.parse("check oven in 20 minutes", now, utc)!!.triggerAtMillis)
        // A bare time that already passed today means tomorrow.
        assertEquals(at(2026, Calendar.DECEMBER, 19, 8), SmartDateParser.parse("standup 8am", now, utc)!!.triggerAtMillis)
        assertEquals(at(2026, Calendar.DECEMBER, 18, 20), SmartDateParser.parse("movie tonight", now, utc)!!.triggerAtMillis)
        assertEquals(at(2026, Calendar.DECEMBER, 18, 19), SmartDateParser.parse("dinner at 7", now, utc)!!.triggerAtMillis)
    }

    @Test
    fun `ordinary text does not produce a date`() {
        listOf(
            "Ratio 15g : 250g water",
            "I may want to sat down with it",
            "Version 2.3 notes",
            "Buy 6 eggs",
            "",
        ).forEach { assertNull(it, SmartDateParser.parse(it, now, utc)) }
        // "today" in the past (9 AM default when it's already 10 AM) is not offered.
        assertNull(SmartDateParser.parse("today I learned", now, utc))
    }

    // ---- Version diff, stats, timeline, auto-archive ----

    @Test
    fun `version diff counts added and removed lines`() {
        val lines = VersionDiff.diffLines("a\nb\nc", "a\nc\nd")
        assertEquals(
            listOf(VersionDiff.Kind.SAME, VersionDiff.Kind.REMOVED, VersionDiff.Kind.SAME, VersionDiff.Kind.ADDED),
            lines.map { it.kind },
        )
        assertEquals(VersionDiff.Summary(added = 1, removed = 1), VersionDiff.summarize(lines))
        assertTrue(VersionDiff.summarize(VersionDiff.diffLines("same", "same")).isUnchanged)
    }

    @Test
    fun `text stats count words and reading time`() {
        val stats = TextStats.of("Hello world, it's a nice-looking day.\n\n## Heading")
        assertEquals(7, stats.words)
        assertEquals(1, stats.readingMinutes)
        assertEquals(0, TextStats.of("   ").words)
    }

    @Test
    fun `timeline groups notes by day newest first`() {
        val notes = listOf(
            note("a", "A", updatedAt = at(2026, Calendar.DECEMBER, 18, 9)),
            note("b", "B", updatedAt = at(2026, Calendar.DECEMBER, 18, 15)),
            note("c", "C", updatedAt = at(2026, Calendar.DECEMBER, 16, 12)),
            note("t", "Trashed", updatedAt = at(2026, Calendar.DECEMBER, 17, 12)) { it.copy(isTrashed = true) },
        )
        val days = Timeline.group(notes, Timeline.DateField.CREATED, utc)
        assertEquals(2, days.size)
        assertEquals(listOf("b", "a"), days[0].notes.map { it.note.id })
        assertEquals(listOf("c"), days[1].notes.map { it.note.id })
        assertEquals(2, Timeline.daysBetween(days[1].dayStartMillis, days[0].dayStartMillis))
    }

    @Test
    fun `auto-archive picks only stale notes that are safe to archive`() {
        val old = now - 200 * AutoArchive.DAY_MILLIS
        val notes = listOf(
            note("stale", "Stale", updatedAt = old),
            note("opened", "Opened recently", updatedAt = old) { it.copy(lastOpenedAt = now - AutoArchive.DAY_MILLIS) },
            note("pinned", "Pinned", updatedAt = old) { it.copy(isPinned = true) },
            note("locked", "Locked", updatedAt = old) { it.copy(isLocked = true) },
            note("reminder", "Reminder", updatedAt = old) { it.copy(reminderTimeMillis = now + 1000) },
            note("archived", "Archived", updatedAt = old) { it.copy(isArchived = true) },
            note("fresh", "Fresh", updatedAt = now),
        )
        assertEquals(listOf("stale"), AutoArchive.staleNotes(notes, afterMonths = 6, nowMillis = now).map { it.note.id })
        assertTrue(AutoArchive.staleNotes(notes, afterMonths = 0, nowMillis = now).isEmpty())
        assertTrue(AutoArchive.staleNotes(notes, afterMonths = 12, nowMillis = now).isEmpty())
    }
}
