package com.example

import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.domain.CaptureTools
import com.example.domain.CaptureTools.ActionKind
import com.example.domain.CaptureTools.Item
import com.example.domain.CaptureTools.TextAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/** Same cases as web/src/domain/capture.test.ts, so both apps behave alike. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CaptureToolsTest {

    private val day = 86_400_000L
    private fun at(y: Int, m: Int, d: Int, h: Int = 9, min: Int = 0): Long =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, min, 0) }.timeInMillis

    private fun items(vararg t: String) = t.mapIndexed { i, x -> Item("i$i", x, false) }
    private fun entities(vararg t: String) = t.mapIndexed { i, x -> ChecklistItemEntity(id = "i$i", noteId = "n", text = x, sortOrder = i) }
    private fun details(note: NoteEntity, items: List<ChecklistItemEntity> = emptyList()) = NoteWithDetails(note = note, checklistItems = items)

    @Test fun whatsAppListFormat() {
        val list = items("Milk", "Eggs", "  ").toMutableList()
        list[1] = list[1].copy(isChecked = true)
        assertEquals("*Groceries*\n☐ Milk\n☑ Eggs", CaptureTools.checklistToWhatsApp("Groceries", list))
        assertEquals("*Hi*\nPlain text", CaptureTools.noteToWhatsApp("Hi", "Plain text", NoteType.TEXT, emptyList()))
        assertEquals("https://wa.me/?text=a%20b", CaptureTools.whatsAppSendUrl("a b"))
        assertEquals("https://wa.me/919876543210?text=x", CaptureTools.whatsAppSendUrl("x", "98765 43210"))
    }

    @Test fun ticksItemsFromAReply() {
        val list = items("Milk", "Eggs", "Brown bread", "Rice", "Dal", "Tomatoes", "Onion")
        val reply = listOf(
            "[19/12/26, 10:15:30 AM] Mum: ☑ Milk", "☐ Eggs", "got brown bread and rice", "dal ✅", "tomato", "something else entirely",
        ).joinToString("\n")
        assertEquals(listOf("Milk", "Brown bread", "Rice", "Dal", "Tomatoes"), CaptureTools.matchReply(reply, list).map { it.text })
    }

    @Test fun replyDoesNotTickLooseWordsOrTickedItems() {
        val list = listOf(Item("a", "Milk", true), Item("b", "Oil", false))
        assertTrue(CaptureTools.matchReply("☑ Milk\nwill buy oil later", list).isEmpty())
        assertEquals(listOf("Oil"), CaptureTools.matchReply("done: oil", list).map { it.text })
    }

    private val android = listOf(
        "19/12/2026, 09:58 - Messages and calls are end-to-end encrypted.",
        "19/12/2026, 10:15 - Mum: Milk", "Eggs", "- bread",
        "19/12/2026, 10:16 - Dad: <Media omitted>",
        "20/12/2026, 08:01 - Dad: milk",
        "20/12/2026, 08:02 - Mum: ✅ Eggs",
    ).joinToString("\n")
    private val ios = "\u200e[19/12/26, 10:15:30 AM] Mum: Milk\n[19/12/26, 10:16:02 AM] Dad: \u200eimage omitted\n[20/12/26, 8:01 PM] Dad: Rice"

    @Test fun readsAndroidAndIphoneChats() {
        val a = CaptureTools.parseWhatsAppChat(android)
        assertEquals(listOf("Mum", "Dad", "Mum"), a.map { it.sender })
        assertEquals("Milk\nEggs\n- bread", a[0].text)
        val i = CaptureTools.parseWhatsAppChat(ios)
        assertEquals(listOf("Mum:Milk", "Dad:Rice"), i.map { "${it.sender}:${it.text}" })
        assertEquals("8:01 PM", i[1].time)
    }

    @Test fun chatToListWithoutRepeats() {
        assertEquals(
            listOf(CaptureTools.ListLine("Milk", false), CaptureTools.ListLine("Eggs", true), CaptureTools.ListLine("bread", false)),
            CaptureTools.chatToChecklistItems(CaptureTools.parseWhatsAppChat(android)),
        )
        assertEquals("### 19/12/26\n**Mum** 10:15:30 AM: Milk\n\n### 20/12/26\n**Dad** 8:01 PM: Rice", CaptureTools.chatToNoteBody(CaptureTools.parseWhatsAppChat(ios)))
        assertEquals("Family Groceries", CaptureTools.chatNameFromFile("WhatsApp Chat with Family Groceries.txt"))
    }

    @Test fun findsPhonesUpiAndAddresses() {
        val text = listOf(
            "Plumber Raju +91 98765 43210, or 080-2345 6789",
            "Pay rent to landlord@okicici (not me@gmail.com)",
            "Address: 12, 5th Cross Road, Indiranagar, Bengaluru 560038",
            "Meeting on 12/03/2027 at 10:30, order 1234",
        ).joinToString("\n")
        assertEquals(
            listOf(
                TextAction(ActionKind.PHONE, "+91 98765 43210"),
                TextAction(ActionKind.PHONE, "080-2345 6789"),
                TextAction(ActionKind.UPI, "landlord@okicici"),
                TextAction(ActionKind.ADDRESS, "12, 5th Cross Road, Indiranagar, Bengaluru 560038"),
            ),
            CaptureTools.findActions(text),
        )
    }

    @Test fun whatsAppNumbersAndMapLinks() {
        assertEquals("442079460958", CaptureTools.whatsAppNumber("+44 20 7946 0958"))
        assertEquals("919876543210", CaptureTools.whatsAppNumber("09876543210"))
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=12.97%2C77.59", CaptureTools.directionsUrl(null, null, 12.97, 77.59))
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=Cafe%2C%20MG%20Road", CaptureTools.directionsUrl("Cafe", "MG Road", null, null))
    }

    @Test fun readsGoogleMapsShares() {
        assertEquals(
            CaptureTools.MapsPlace("Toit", "298, 100 Feet Rd, Indiranagar, Bengaluru, Karnataka 560038", "https://maps.app.goo.gl/AbC123", null, null),
            CaptureTools.parseMapsShare("Toit\n298, 100 Feet Rd, Indiranagar, Bengaluru, Karnataka 560038\nhttps://maps.app.goo.gl/AbC123"),
        )
        CaptureTools.parseMapsShare("Toit, 298 100 Feet Rd https://maps.app.goo.gl/AbC123")!!.let {
            assertEquals("Toit", it.name); assertEquals("298 100 Feet Rd", it.address)
        }
        CaptureTools.parseMapsShare("https://www.google.com/maps/place/Lalbagh+Botanical+Garden/@12.9507,77.5848,17z/data=x")!!.let {
            assertEquals("Lalbagh Botanical Garden", it.name); assertEquals(12.9507, it.lat!!, 1e-9); assertEquals(77.5848, it.lng!!, 1e-9)
        }
        assertEquals("Shared place", CaptureTools.parseMapsShare("https://maps.app.goo.gl/xyz", "Shared place")!!.name)
        assertNull(CaptureTools.parseMapsShare("just text https://example.com"))
    }

    @Test fun slashQueries() {
        assertEquals(CaptureTools.SlashQuery(6, "ta"), CaptureTools.slashQuery("Hello /ta", 9))
        assertEquals(CaptureTools.SlashQuery(0, ""), CaptureTools.slashQuery("/", 1))
        assertNull(CaptureTools.slashQuery("and/or", 6))
        assertNull(CaptureTools.slashQuery("http://x", 8))
        assertEquals(listOf("table"), CaptureTools.matchSlash("tab").map { it.id })
        assertEquals(listOf("checklist"), CaptureTools.matchSlash("todo").map { it.id })
    }

    @Test fun slashInsertsText() {
        assertEquals(CaptureTools.SlashResult("Shop \n- [ ] ", 12), CaptureTools.applySlash("checklist", "Shop /ch", 5, 8))
        assertEquals(CaptureTools.SlashResult("## ", 3), CaptureTools.applySlash("h2", "/h2", 0, 3))
        assertEquals(CaptureTools.SlashResult("Paid on 19 Dec 2026", 19), CaptureTools.applySlash("date", "Paid on /date", 8, 13, at(2026, 12, 19)))
        assertEquals(CaptureTools.SlashResult("see [[]]", 6), CaptureTools.applySlash("link", "see /link", 4, 9))
        assertEquals(CaptureTools.SlashResult("a  b", 2, needsTemplate = true), CaptureTools.applySlash("template", "a /tem b", 2, 6))
        assertEquals("Expires: 19 Dec 2027", CaptureTools.applySlash("expiry", "/exp", 0, 4, at(2026, 12, 19)).text)
    }

    @Test fun readsLooseDates() {
        assertEquals(at(2027, 3, 12), CaptureTools.parseLooseDate("2027-03-12"))
        assertEquals(at(2027, 3, 12), CaptureTools.parseLooseDate("12/03/2027"))
        assertEquals(at(2027, 3, 12), CaptureTools.parseLooseDate("12 March 2027"))
        assertEquals(at(2027, 3, 12), CaptureTools.parseLooseDate("Mar 12th, 2027"))
        assertEquals(at(2027, 3, 31), CaptureTools.parseLooseDate("03/2027"))
        assertEquals(at(2028, 2, 29), CaptureTools.parseLooseDate("Feb 2028"))
        assertNull(CaptureTools.parseLooseDate("31/02/2027"))
        assertNull(CaptureTools.parseLooseDate("soon"))
    }

    @Test fun expiryLineAndReminder() {
        assertEquals(at(2027, 3, 12), CaptureTools.noteExpiry("Passport", "No. Z1234567\nValid until: 12 Mar 2027"))
        assertEquals(at(2027, 3, 12) - 30 * day, CaptureTools.expiryReminderTime(at(2027, 3, 12), at(2026, 12, 19)))
        assertEquals(at(2026, 12, 20), CaptureTools.expiryReminderTime(at(2027, 1, 2), at(2026, 12, 19, 15)))
        assertNull(CaptureTools.expiryReminderTime(at(2026, 1, 2), at(2026, 12, 19)))
        assertEquals("Expires in 10 days", CaptureTools.expiryLabel(at(2026, 12, 29), at(2026, 12, 19, 20)))
        assertEquals("Expired 3 days ago", CaptureTools.expiryLabel(at(2026, 12, 16), at(2026, 12, 19)))
    }

    @Test fun writesExpiryLine() {
        assertEquals("Expires: 5 Jan 2027\nPolicy 42", CaptureTools.withExpiryLine("Policy 42", at(2027, 1, 5)))
        assertEquals("A\nExpires: 1 Feb 2028", CaptureTools.withExpiryLine("A\nExpires: 5 Jan 2027", at(2028, 2, 1)))
        assertEquals("A", CaptureTools.withExpiryLine("Expires: 5 Jan 2027\nA", null))
    }

    @Test fun listsExpiringNotesAndPlansRemindersOnce() {
        val a = details(NoteEntity(id = "a", title = "Insurance", body = "Expires: 1 Mar 2027"))
        val b = details(NoteEntity(id = "b", title = "Warranty", body = "Expiry date - 2027-01-10", reminderTimeMillis = 5))
        val c = details(NoteEntity(id = "c", title = "Old", body = "Expires: 1 Jan 2020"))
        val d = details(NoteEntity(id = "d", title = "Locked", body = "Expires: 1 Jan 2028", isLocked = true))
        assertEquals(listOf("Old", "Warranty", "Insurance"), CaptureTools.expiringNotes(listOf(a, b, c, d)).map { it.details.note.title })
        val plan = CaptureTools.expiryRemindersToSet(listOf(a, b, c), emptySet(), at(2026, 12, 19))
        assertEquals(listOf(CaptureTools.PlannedReminder("a", "a@${at(2027, 3, 1)}", at(2027, 3, 1) - 30 * day)), plan)
        assertTrue(CaptureTools.expiryRemindersToSet(listOf(a), setOf(plan[0].key), at(2026, 12, 19)).isEmpty())
    }

    @Test fun onThisDayFindsEarlierYears() {
        val now = at(2026, 12, 19, 14)
        val notes = listOf(
            NoteEntity(title = "Two years", createdAt = at(2024, 12, 19, 8)),
            NoteEntity(title = "Last year", createdAt = at(2025, 12, 19, 22)),
            NoteEntity(title = "Today", createdAt = at(2026, 12, 19, 8)),
            NoteEntity(title = "Other day", createdAt = at(2025, 12, 18)),
            NoteEntity(title = "Trashed", createdAt = at(2023, 12, 19), isTrashed = true),
        )
        assertEquals(listOf("Last year:1", "Two years:2"), CaptureTools.onThisDay(notes, now).map { "${it.note.title}:${it.yearsAgo}" })
    }

    @Test fun qrRoundTripAndWebCompatibility() {
        val list = entities("Milk", "Eggs").toMutableList()
        list[1] = list[1].copy(isChecked = true)
        val link = CaptureTools.qrLink("Groceries", "", NoteType.CHECKLIST, list)
        assertFalse(link.truncated)
        assertTrue(link.url.startsWith("https://ddastoor.github.io/MyKeep/#/qr?d="))
        assertEquals(CaptureTools.QrNote("Groceries", "", listOf("Milk" to false, "Eggs" to true)), CaptureTools.decodeQrPayload(link.url.substringAfter("d=")))
        assertNull(CaptureTools.decodeQrPayload("garbage"))
        // Made by the web app (fflate raw deflate) for {"t":"Hi","b":"there"}.
        assertEquals(CaptureTools.QrNote("Hi", "there", null), CaptureTools.decodeQrPayload(WEB_PAYLOAD))
    }

    @Test fun qrCutsLongNotes() {
        var seed = 7L
        val body = buildString { repeat(4000) { seed = (seed * 1103515245 + 12345) % 2147483648; append((33 + seed % 90).toInt().toChar()) } }
        val link = CaptureTools.qrLink("Long", body, NoteType.TEXT, emptyList())
        assertTrue(link.truncated)
        assertTrue(link.url.substringAfter("d=").length <= 2100)
    }

    @Test fun onlyANoteWithNothingAtAllIsEmpty() {
        assertTrue(CaptureTools.isAbsolutelyEmpty(" ", "", listOf("", " "), 0, 0, null, false))
        assertFalse(CaptureTools.isAbsolutelyEmpty("", "", listOf("Milk"), 0, 0, null, false))
        assertFalse(CaptureTools.isAbsolutelyEmpty("", "", emptyList(), 1, 0, null, false))
        assertFalse(CaptureTools.isAbsolutelyEmpty("", "", emptyList(), 0, 1, null, false))
        assertFalse(CaptureTools.isAbsolutelyEmpty("", "", emptyList(), 0, 0, 5L, false))
        assertFalse(CaptureTools.isAbsolutelyEmpty("", "", emptyList(), 0, 0, null, true))
    }

    private companion object {
        const val WEB_PAYLOAD = "q1YqUbJS8shU0lFKAjJKMlKLUpVqAQ"
    }
}
