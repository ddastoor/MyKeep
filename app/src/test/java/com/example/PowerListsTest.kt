package com.example

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.domain.ColorRule
import com.example.domain.GmailLabelImport
import com.example.domain.Kanban
import com.example.domain.LineItem
import com.example.domain.MessengerText
import com.example.domain.PackingList
import com.example.domain.PriceQuantity
import com.example.domain.SmartFolder
import com.example.domain.SpokenList
import com.example.domain.SubChecklists
import com.example.domain.TrashPolicy
import com.example.domain.TrashPolicy.DAY
import com.example.domain.WeekView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** Same cases as web/src/domain/powerLists.test.ts, so both apps behave alike. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PowerListsTest {

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min, 0) }.timeInMillis

    private fun note(
        title: String = "",
        body: String = "",
        colorKey: String = "DEFAULT",
        reminder: Long? = null,
        isTrashed: Boolean = false,
        tags: List<String> = emptyList(),
        items: List<Triple<String, Boolean, Int>> = emptyList(),
    ): NoteWithDetails {
        val n = NoteEntity(
            title = title, body = body, colorKey = colorKey, reminderTimeMillis = reminder, isTrashed = isTrashed,
            noteType = if (items.isEmpty()) NoteType.TEXT else NoteType.CHECKLIST,
        )
        return NoteWithDetails(
            note = n,
            checklistItems = items.mapIndexed { i, (t, c, ind) -> ChecklistItemEntity(noteId = n.id, text = t, isChecked = c, sortOrder = i, indentLevel = ind) },
            tags = tags.map { TagEntity(id = it, name = it) },
        )
    }

    @Test
    fun subChecklistsCascade() {
        val indents = listOf(0, 1, 1, 2, 0)
        assertEquals(listOf(true, true, true, true, false), SubChecklists.toggle(indents, listOf(false, false, false, false, false), 0))
        assertEquals(listOf(true, true, true, true, false), SubChecklists.toggle(indents, listOf(false, true, false, true, false), 2))
        assertEquals(listOf(false, true, false, false, false), SubChecklists.toggle(indents, listOf(true, true, true, true, false), 3))
        val items = note(items = listOf(Triple("Trip", false, 0), Triple("Passport", false, 1))).sortedChecklist
        assertEquals(listOf(true, true), SubChecklists.toggleItems(items, items[0].id).map { it.isChecked })
        assertEquals(1, SubChecklists.indent(listOf(0, 0), 1, true))
        assertEquals(1, SubChecklists.indent(listOf(0, 1), 1, true))
        assertEquals(0, SubChecklists.indent(listOf(0), 0, true))
        assertEquals(1, SubChecklists.indent(listOf(0, 2), 1, false))
    }

    @Test
    fun priceAndQuantity() {
        assertEquals(LineItem(2.0, "Milk", 1.2, ""), PriceQuantity.parse("2 x Milk @ 1.20"))
        assertEquals(LineItem(1.0, "Eggs", 60.0, "₹"), PriceQuantity.parse("Eggs ₹60"))
        assertEquals(LineItem(3.0, "Bread", 2.5, "$"), PriceQuantity.parse("Bread x3 - $2.50"))
        assertEquals(LineItem(3.0, "apples", 40.0, "₹"), PriceQuantity.parse("3 apples 40₹"))
        assertEquals(LineItem(1.0, "Rice", 120.0, "₹"), PriceQuantity.parse("Rice Rs. 120"))
        assertEquals(LineItem(1.0, "3 eggs", null, ""), PriceQuantity.parse("3 eggs"))
        val t = PriceQuantity.totals(listOf("2 x Milk @ $1.20" to true, "Eggs $3" to false, "Salt" to false))!!
        assertEquals(5.4, t.total, 1e-9); assertEquals(3.0, t.remaining, 1e-9); assertEquals(2.4, t.inCart, 1e-9)
        assertEquals(2, t.pricedItems); assertEquals("$", t.currency)
        assertNull(PriceQuantity.totals(listOf("Salt" to false)))
        assertEquals("$5.40", PriceQuantity.money(5.4, "$"))
        assertEquals("₹12", PriceQuantity.money(12.0, "₹"))
    }

    @Test
    fun voiceToChecklist() {
        assertEquals(listOf("Milk", "Eggs", "Bread"), SpokenList.split("milk, eggs and bread"))
        assertEquals(listOf("Apples", "Bananas", "Oranges"), SpokenList.split("add apples comma bananas then oranges."))
        assertEquals(emptyList<String>(), SpokenList.split("  "))
    }

    @Test
    fun packingListScales() {
        val short = PackingList.generate(3, setOf(PackingList.Weather.HOT), setOf(PackingList.Activity.BEACH)).map { it.text }
        assertTrue("Underwear x 4" in short); assertTrue("Swimsuit" in short); assertTrue("Sunscreen" in short)
        val long = PackingList.generate(14, setOf(PackingList.Weather.COLD), emptySet()).map { it.text }
        assertTrue("Underwear x 8" in long); assertTrue("Laundry bag" in long); assertTrue("Warm coat" in long)
    }

    @Test
    fun smartFolders() {
        val closure = { id: String -> if (id == "bills") setOf("bills", "bills-power") else setOf(id) }
        val f = SmartFolder(name = "Bills due", tagIds = listOf("bills"), hasReminder = true)
        assertTrue(f.matches(note(tags = listOf("bills-power"), reminder = 5), closure))
        assertFalse(f.matches(note(tags = listOf("bills-power")), closure))
        assertFalse(f.matches(note(tags = listOf("other"), reminder = 5), closure))
        assertFalse(f.matches(note(tags = listOf("bills"), reminder = 5, isTrashed = true), closure))
        val g = SmartFolder(name = "Open groceries", text = "grocery", hasOpenItems = true)
        assertTrue(g.matches(note(title = "Grocery run", items = listOf(Triple("Milk", false, 0))), closure))
        assertFalse(g.matches(note(title = "Grocery run", items = listOf(Triple("Milk", true, 0))), closure))
        assertEquals(listOf(f, g), SmartFolder.decodeAll(SmartFolder.encodeAll(listOf(f, g))))
    }

    @Test
    fun colorRules() {
        val rules = listOf(
            ColorRule("1", ColorRule.TEXT, "urgent", "CORAL"),
            ColorRule("2", ColorRule.MENTION, "Shehnaz", "PURPLE"),
            ColorRule("3", ColorRule.TAG, "t1", "GREEN"),
        )
        assertEquals("CORAL", ColorRule.effectiveColor(note(body = "This is URGENT!"), rules))
        assertEquals("DEFAULT", ColorRule.effectiveColor(note(body = "not urgently"), rules))
        assertEquals("PURPLE", ColorRule.effectiveColor(note(body = "call @shehnaz"), rules))
        assertEquals("GREEN", ColorRule.effectiveColor(note(tags = listOf("t1")), rules))
        assertEquals("BLUE", ColorRule.effectiveColor(note(body = "urgent", colorKey = "BLUE"), rules))
        assertEquals(rules, ColorRule.decodeAll(ColorRule.encodeAll(rules)))
    }

    @Test
    fun kanban() {
        assertEquals(Kanban.Column.TODO, Kanban.columnOf(listOf(false, false)))
        assertEquals(Kanban.Column.DOING, Kanban.columnOf(listOf(true, false)))
        assertEquals(Kanban.Column.DONE, Kanban.columnOf(listOf(true, true)))
        assertEquals(Kanban.Column.TODO, Kanban.columnOf(emptyList()))
        assertEquals(listOf(true, true), Kanban.moveTo(listOf(false, false), Kanban.Column.DONE))
        assertEquals(listOf(false, false), Kanban.moveTo(listOf(true, true), Kanban.Column.TODO))
        assertEquals(listOf(true, false), Kanban.moveTo(listOf(false, false), Kanban.Column.DOING))
        assertEquals(listOf(true, false), Kanban.moveTo(listOf(true, true), Kanban.Column.DOING))
        assertEquals(Kanban.Column.DOING, Kanban.columnOf(Kanban.moveTo(listOf(false, false, false), Kanban.Column.DOING)))
    }

    @Test
    fun weekView() {
        assertEquals(at(2026, 12, 14, 0), WeekView.weekStart(at(2026, 12, 19)))
        assertEquals(at(2026, 12, 14, 0), WeekView.weekStart(at(2026, 12, 14, 0)))
        assertEquals(at(2026, 12, 14, 0), WeekView.weekStart(at(2026, 12, 20, 23)))
        assertEquals(at(2026, 12, 21, 0), WeekView.weekStart(at(2026, 12, 19), 1))
        val w = WeekView.weekStart(at(2026, 12, 19))
        val notes = listOf(
            note(title = "Dentist", reminder = at(2026, 12, 16, 10)),
            note(title = "Later", reminder = at(2026, 12, 29, 10)),
            note(title = "Jobs", items = listOf(Triple("Pay rent on friday", false, 0), Triple("Buy milk", false, 0), Triple("call at 5", false, 0))),
        )
        val e = WeekView.entries(notes, w)
        assertEquals(listOf("Dentist", "Pay rent on friday"), e.map { it.text })
        assertEquals(Calendar.FRIDAY, Calendar.getInstance().apply { timeInMillis = e[1].at }.get(Calendar.DAY_OF_WEEK))
    }

    @Test
    fun trashWarnsBeforeDeleting() {
        val now = 100 * DAY
        val trashed = linkedMapOf("old" to now - 31 * DAY, "nearly" to now - (29.5 * DAY).toLong(), "new" to now - DAY)
        assertEquals(TrashPolicy.Plan(listOf("old", "nearly"), emptyList()), TrashPolicy.plan(trashed, 30, emptyMap(), now))
        assertEquals(TrashPolicy.Plan(emptyList(), listOf("old")), TrashPolicy.plan(trashed, 30, mapOf("old" to now - 2 * DAY, "nearly" to now - 2 * DAY), now))
        assertEquals(emptyList<String>(), TrashPolicy.plan(trashed, 30, mapOf("old" to now - 1000), now).toDelete)
        assertEquals(TrashPolicy.Plan(emptyList(), emptyList()), TrashPolicy.plan(trashed, 0, emptyMap(), now))
    }

    @Test
    fun messengerText() {
        val n = note(title = "Groceries", items = listOf(Triple("Milk", false, 0), Triple("Eggs", true, 1)))
        assertEquals("Groceries\n\n⬜ Milk\n    ✅ Eggs", MessengerText.of(n))
        assertEquals("Groceries\n\n⬜ Milk", MessengerText.of(n, includeTicked = false))
    }

    @Test
    fun gmailLabelImport() {
        val d = GmailLabelImport.draft("m1", "t1", "Flight to Goa", "\"Air India\" <no-reply@air.example>", "Fri, 18 Dec 2026", "Your PNR is X1\n\n\n\nThanks")
        assertEquals(
            GmailLabelImport.Draft("gmail-label:m1", "Flight to Goa", "From: Air India\nDate: Fri, 18 Dec 2026\n\nYour PNR is X1\n\nThanks", "https://mail.google.com/mail/u/0/#all/t1", "Gmail: Flight to Goa"),
            d,
        )
        assertEquals("Hello there\nBye & thanks", GmailLabelImport.htmlToText("<p>Hello&nbsp;<b>there</b></p><style>x{}</style><div>Bye &amp; thanks</div>"))
    }

}
