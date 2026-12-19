package com.example.domain

import com.example.data.local.TagEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Mirrors web/src/domain/insights.test.ts so both apps behave the same. */
class InsightsTest {
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min, 0) }.timeInMillis
    private fun tag(id: String, name: String) = TagEntity(id = id, name = name, createdAt = 0)
    private fun note(id: String = java.util.UUID.randomUUID().toString(), title: String = "", body: String = "", tags: List<String> = emptyList(),
        locked: Boolean = false, trashed: Boolean = false, items: List<Pair<String, Boolean>> = emptyList(), created: Long = 0, updated: Long = created,
        reminder: Long? = null, fp: String? = null, attachments: List<String> = emptyList()) =
        INote(id = id, title = title, body = body, tagIds = tags, isPrivate = locked, isTrashed = trashed, items = items,
            isChecklist = items.isNotEmpty(), createdAt = created, updatedAt = updated, reminderTimeMillis = reminder, sourceFingerprint = fp,
            attachmentText = attachments, attachmentCount = attachments.size)

    @Test fun tokenizes() {
        assertEquals(listOf("receipt", "mum", "passport", "renewal"), Insights.tokenize("The receipts for Mum's passport renewal"))
        assertEquals(listOf("battery", "glass"), Insights.tokenize("Batteries and glasses"))
        assertEquals(listOf("First point.", "Second point!", "item one", "done thing"),
            Insights.splitPassages("First point. Second point!\n- item one\n[x] done thing\n\n"))
    }

    private val askNotes = listOf(
        note("wifi", "Home wifi", "The router password is blue-falcon-42. Router is in the hall cupboard."),
        note("car", "Car service", "Car insurance renews on 3 March. Policy number HX-4411."),
        note("shop", "Groceries", items = listOf("milk" to false, "router batteries" to false)),
        note("secret", "Bank", "router password is not here", locked = true),
        note("old", "Old wifi", "router password was hunter2", trashed = true),
    )

    @Test fun askFindsAnswerAndCites() {
        val r = Insights.ask(askNotes, "What is the wifi router password?")
        assertEquals("wifi", r.sources[0].noteId)
        assertEquals("The router password is blue-falcon-42.", r.answer[0])
        assertFalse(r.sources.any { it.noteId == "secret" || it.noteId == "old" })
        assertEquals("car", Insights.ask(askNotes, "when does the insurance renew").sources[0].noteId)
        assertEquals("shop", Insights.ask(askNotes, "milk").sources[0].noteId)
        assertTrue(Insights.ask(askNotes, "what is the").sources.isEmpty())
        val p = Insights.askGeminiPrompt(Insights.ask(askNotes, "router password"))
        assertTrue(p.contains("Question: router password"))
        assertTrue(p.contains("[1] Home wifi"))
        assertTrue(p.contains("- The router password is blue-falcon-42."))
    }

    @Test fun relatedAndTags() {
        val tags = listOf(tag("t1", "Travel"), tag("t2", "Recipes"))
        val trip = note("a", "Goa trip", "Flights to Goa, beach hotel booking, packing sunscreen", listOf("t1"))
        val notes = listOf(
            trip,
            note("b", "Goa hotel", "Beach hotel booking confirmation for Goa", listOf("t1")),
            note("c", "Pasta", "Tomato sauce, garlic, basil", listOf("t2")),
            note("d", "Packing", "sunscreen, hat, beach towel, flights printout"),
            note("e", "Linked", "see [[Goa trip]] beach hotel"),
        )
        val r = Insights.related(trip, notes, tags)
        assertEquals("b", r[0].note.id)
        assertEquals("#Travel", r[0].reasons[0])
        assertTrue(r.any { it.note.id == "d" })
        assertFalse(r.any { it.note.id == "c" })
        assertFalse(Insights.related(notes[4], notes, tags).any { it.note.id == "a" })
        assertEquals(listOf("Travel"), Insights.suggestTags(notes[3], notes, tags).map { it.name })
        assertEquals(listOf("Recipes"), Insights.suggestTags(note(body = "new recipe idea"), notes, tags).map { it.name })
    }

    @Test fun entities() {
        val e = Insights.extractEntities(
            "Met Dr. Sharma in New Delhi on 12 Dec 2026 about the lease. Call @Shehnaz tomorrow on +91 98765 43210 or mail shehnaz@example.com. " +
                "Deposit ₹25,000 and \$40 fee, details at https://example.com/lease. Lease lease lease renewal.",
        )
        assertEquals(listOf("Shehnaz", "Sharma"), e.people)
        assertEquals(listOf("New Delhi"), e.places)
        assertEquals(listOf("12 Dec 2026", "tomorrow"), e.dates)
        assertEquals(listOf("₹25,000", "\$40"), e.amounts)
        assertEquals(listOf("shehnaz@example.com"), e.emails)
        assertEquals(listOf("+91 98765 43210"), e.phones)
        assertEquals(listOf("https://example.com/lease"), e.links)
        assertEquals("lease", e.topics[0])
    }

    @Test fun graph() {
        val notes = listOf(
            note("a", "Alpha", "see [[Beta]]"), note("b", "Beta", "garden roses pruning"), note("c", "Gamma", "garden roses pruning schedule"),
            note("d", "Delta", "unrelated", listOf("t")), note("e", "Eps", "other", listOf("t")),
        )
        val g = Insights.buildGraph(notes)
        assertEquals(5, g.nodes.size)
        assertEquals(Insights.EdgeKind.LINK, g.edges.first { it.from == "a" && it.to == "b" }.kind)
        assertEquals(Insights.EdgeKind.SIMILAR, g.edges.first { it.from == "b" && it.to == "c" }.kind)
        assertEquals(Insights.EdgeKind.TAG, g.edges.first { it.from == "d" && it.to == "e" }.kind)
        assertEquals(g.nodes, Insights.buildGraph(notes).nodes)
        g.nodes.forEach { assertTrue(it.x in 20..980 && it.y in 20..980) }
    }

    @Test fun search() {
        val s = Insights.parseSearch("\"blue falcon\" router in:all")
        assertEquals(listOf("router"), s.terms)
        assertEquals(listOf("blue falcon"), s.phrases)
        assertTrue(s.everywhere)
        val n = note(body = "the blue  falcon flies", attachments = listOf("TOTAL 450.00"))
        assertTrue(Insights.matchesSearch(n, Insights.parseSearch("\"blue falcon\"")))
        assertFalse(Insights.matchesSearch(n, Insights.parseSearch("\"falcon blue\"")))
        assertTrue(Insights.matchesSearch(n, Insights.parseSearch("falcon blue")))
        assertTrue(Insights.matchesSearch(n, Insights.parseSearch("total 450")))
        var r = emptyList<String>()
        for (q in listOf("a", "wifi", "tax", "WIFI")) r = Insights.pushRecentSearch(r, q, 2)
        assertEquals(listOf("WIFI", "tax"), r)
        val sug = Insights.searchSuggestions("pa", listOf(note(title = "Passport renewal", body = "passport photos needed")), listOf(tag("t", "Packing")), listOf("pasta recipe", "tax"))
        assertEquals(listOf("RECENT:pasta recipe", "TAG:Packing", "TITLE:Passport renewal", "WORD:passport"), sug.map { "${it.kind}:${it.text}" })
    }

    @Test fun receipts() {
        val r = Insights.parseReceipt("FRESH MART\nGST No 29ABC\nDate: 18/12/2026\nMilk 2 x 30.00 60.00\nBread 45.00\nSubtotal 105.00\nCGST 2.50\nTOTAL ₹ 110.00\nPaid by card")
        assertEquals(Insights.Receipt("FRESH MART", "18/12/2026", "110.00", "₹"), r)
        assertEquals("FRESH MART · ₹110.00 · 18/12/2026", Insights.receiptTitle(r!!))
        assertNull(Insights.parseReceipt("Shopping list: milk, bread, total of 3 things"))
    }

    @Test fun habits() {
        val now = at(2026, 12, 19, 20)
        var body = "Drink 2 litres"
        body = Insights.toggleHabitDay(body, "2026-12-18")
        body = Insights.toggleHabitDay(body, "2026-12-19")
        assertEquals("Drink 2 litres\n✓ 2026-12-19\n✓ 2026-12-18", body)
        assertEquals("Drink 2 litres\n✓ 2026-12-18", Insights.toggleHabitDay(body, "2026-12-19"))
        val s = Insights.habitStats(Insights.habitDays("✓ 2026-12-18\n✓ 2026-12-17\n✓ 2026-12-16\n✓ 2026-12-10\n✓ 2026-12-09"), now)
        assertEquals(Insights.HabitStats(3, 3, false, 5), s)
        val g = Insights.habitGrid(2, now)
        assertEquals("2026-12-14", g[1][0])
        assertEquals("2026-12-20", g[1][6])
        assertEquals("2026-12-07", g[0][0])
    }

    @Test fun journalDiscoveryFollowUps() {
        val now = at(2026, 12, 19, 10)
        assertEquals("journal:2026-12-19", Insights.journalKey(now))
        assertEquals(Insights.journalPrompt(now), Insights.journalPrompt(at(2026, 12, 19, 23)))
        assertNotEquals(Insights.journalPrompt(now), Insights.journalPrompt(at(2026, 12, 20, 10)))
        val notes = listOf(note("o", "Old idea", created = at(2026, 1, 1)), note("n", "New", created = now), note("l", "Locked", locked = true, created = at(2025, 1, 1)))
        assertEquals("o", Insights.resurfacedNote(notes, now)?.id)
        assertEquals("n", Insights.randomNote(notes, 0.99, "o")?.id)
        assertNull(Insights.randomNote(emptyList(), 0.5))
        assertEquals(listOf(at(2026, 12, 22, 9), at(2026, 12, 26, 9), at(2027, 1, 2, 9)), Insights.followUpOptions(now).map { it.at })
    }

    @Test fun statsAndSummary() {
        val now = at(2026, 12, 19, 10)
        val notes = listOf(
            note(title = "A", body = "one two three", created = at(2026, 12, 19), tags = listOf("t")),
            note(title = "B", created = at(2026, 12, 18), reminder = at(2026, 12, 19, 15)),
            note(title = "C", created = at(2026, 6, 1), reminder = at(2026, 12, 1, 9)),
            note(title = "Water", fp = "habit", body = "✓ 2026-12-18", created = at(2026, 12, 1)),
            note(fp = "daily:2026-12-19", items = listOf("call bank" to false, "done" to true), created = now),
        )
        val s = Insights.stats(notes, listOf(tag("t", "Work")), now)
        assertEquals(5, s.total)
        assertEquals(Insights.Bar("Dec 26", 4), s.perMonth[11])
        assertEquals(1, s.perMonth[5].count)
        assertEquals(listOf(Insights.Bar("Work", 1)), s.topTags)
        assertEquals(2, s.currentStreak)
        val d = Insights.dailySummary(notes, now)
        assertEquals(listOf("B"), d.dueToday.map { it.title })
        assertEquals(listOf("C"), d.overdue.map { it.title })
        assertEquals(listOf("call bank"), d.openTasks.map { it.second })
        assertEquals(listOf("Water"), d.habitsLeft.map { it.title })
        assertEquals(Insights.DashboardCard.TODAY, Insights.normalizeDashboard(null)[0])
        assertEquals(listOf(Insights.DashboardCard.STATS, Insights.DashboardCard.TODAY), Insights.normalizeDashboard("stats,nope,today"))
        assertEquals(listOf(Insights.DashboardCard.STATS, Insights.DashboardCard.TODAY),
            Insights.moveCard(listOf(Insights.DashboardCard.TODAY, Insights.DashboardCard.STATS), Insights.DashboardCard.STATS, -1))
    }

    @Test fun coversOrderClipboard() {
        assertEquals(Insights.Cover.Image("img1"), Insights.parseCover("img:img1", listOf("img1")))
        assertNull(Insights.parseCover("img:gone", listOf("img1")))
        assertTrue(Insights.parseCover("grad:ocean") is Insights.Cover.Gradient)
        assertNull(Insights.parseCover("grad:nope"))
        assertEquals(1.5, Insights.orderBetween(1.0, 2.0), 0.0)
        assertEquals(1.0, Insights.orderBetween(null, 2.0), 0.0)
        assertEquals(6.0, Insights.orderBetween(5.0, null), 0.0)
        var body = ""
        body = Insights.addClip(body, "first", "Web", at(2026, 12, 19, 9, 5))
        body = Insights.addClip(body, "second\nline", "Pixel 8", at(2026, 12, 19, 9, 6))
        assertEquals("From Pixel 8 · 2026-12-19 09:06" to "second\nline", Insights.latestClip(body))
        assertEquals(2, Insights.addClip(body, "x", "Web", 0, 2).split("---").size)
    }

    @Test fun map() {
        assertEquals(256.0 to 256.0, Insights.project(0.0, 0.0, 1))
        val f = Insights.fitMap(listOf(Insights.MapPoint("a", 19.07, 72.87, ""), Insights.MapPoint("b", 18.52, 73.85, "")), 800.0, 600.0)
        assertEquals(10, f.zoom)
        val t = Insights.visibleTiles(Insights.MapView(1, 256.0, 256.0), 512.0, 512.0)
        assertEquals(4, t.size)
        assertEquals(0, t[0].left)
        assertEquals("https://tile.openstreetmap.org/1/0/0.png", t[0].url)
    }
}
