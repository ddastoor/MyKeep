package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.repository.ChecklistSnapshotItem
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import com.example.domain.CaptureTools
import com.example.domain.KnowledgeTools
import com.example.ui.components.NoteConnectionsSection
import com.example.ui.components.QuickPeekNoteDialog
import com.example.ui.components.SlashSnippetDialog
import com.example.ui.components.SpendingScreen
import com.example.ui.screens.TemplatesScreen
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/** Exhaustive domain, privacy, and Compose UI + LayoutLint tests for v1.63.0 features. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class KnowledgeToolsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repo: NotesRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repo = NotesRepository(db.dao(), MutableStateFlow(VaultSession.State()))
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
    }

    @Test
    fun `QuickPeek truncates long body and checklist and strictly masks locked and sensitive notes`() {
        val tag = TagEntity(id = "t1", name = "Project")
        val longBody = "A".repeat(700)
        val manyItems = (1..15).map { i ->
            ChecklistItemEntity(id = "c$i", noteId = "n1", text = "Task $i", isChecked = i % 2 == 0, sortOrder = i)
        }
        val att = AttachmentEntity(id = "a1", noteId = "n1", type = AttachmentType.IMAGE, localPath = "/tmp/1.jpg")
        val details = NoteWithDetails(
            note = NoteEntity(id = "n1", title = "Roadmap", body = longBody, noteType = NoteType.CHECKLIST),
            checklistItems = manyItems,
            attachments = listOf(att),
            tags = listOf(tag),
        )
        val peek = KnowledgeTools.buildQuickPeek(details, listOf(tag))
        assertFalse(peek.isPrivate)
        assertEquals("Roadmap", peek.title)
        assertTrue(peek.bodyPreview.endsWith("…"))
        assertEquals(601, peek.bodyPreview.length)
        assertEquals(12, peek.checklistPreview.size)
        assertEquals(15, peek.totalChecklistCount)
        assertEquals(listOf("Project"), peek.tagNames)
        assertEquals(1, peek.attachmentCount)

        // Vault-locked note must never leak title, body, checklist, tags, or attachment counts.
        val locked = details.copy(note = details.note.copy(id = "n2", title = "Secret PINs", body = "ATM 9988", isLocked = true))
        val lockedPeek = KnowledgeTools.buildQuickPeek(locked, listOf(tag))
        assertTrue(lockedPeek.isPrivate)
        assertEquals("Locked note", lockedPeek.title)
        assertEquals("", lockedPeek.bodyPreview)
        assertTrue(lockedPeek.checklistPreview.isEmpty())
        assertTrue(lockedPeek.tagNames.isEmpty())
        assertEquals(0, lockedPeek.attachmentCount)

        // Individually passworded sensitive note is also masked.
        val sensitive = details.copy(note = details.note.copy(id = "n3", title = "Tax IDs", body = "PAN ABCDE1234F", sensitiveKey = "salt|wrapped"))
        val sensitivePeek = KnowledgeTools.buildQuickPeek(sensitive, listOf(tag))
        assertTrue(sensitivePeek.isPrivate)
        assertEquals("Locked note", sensitivePeek.title)
        assertEquals("", sensitivePeek.bodyPreview)
    }

    @Test
    fun `Spending formats Indian and Western currencies, extracts mixed formats, and respects filters and privacy`() = runBlocking {
        assertEquals("₹", KnowledgeTools.normalizeCurrency("Rs."))
        assertEquals("₹", KnowledgeTools.normalizeCurrency("inr"))
        assertEquals("$", KnowledgeTools.normalizeCurrency("USD"))
        assertEquals("AED", KnowledgeTools.normalizeCurrency("aed"))

        assertEquals("₹1,25,000.50", KnowledgeTools.formatMoney("₹", 125000.5))
        assertEquals("₹12,34,567", KnowledgeTools.formatMoney("₹", 1234567.0))
        assertEquals("₹950", KnowledgeTools.formatMoney("₹", 950.0))
        assertEquals("$1,234.50", KnowledgeTools.formatMoney("$", 1234.5))
        assertEquals("AED 450", KnowledgeTools.formatMoney("AED", 450.0))

        val lineHits = KnowledgeTools.extractLineAmounts("- [ ] Groceries: Rs. 1,250.50", "Fallback")
        assertEquals(1, lineHits.size)
        assertEquals("₹", lineHits[0].first)
        assertEquals(1250.5, lineHits[0].second, 0.001)
        assertEquals("Groceries", lineHits[0].third)

        val suffixHits = KnowledgeTools.extractLineAmounts("Hotel Dubai - 450 AED", "Trip")
        assertEquals(listOf(Triple("AED", 450.0, "Hotel Dubai")), suffixHits)

        // Plain numbers without currency or zero/huge numbers are ignored.
        assertTrue(KnowledgeTools.extractLineAmounts("Call 9876543210 on 2026-12-21", "Plain").isEmpty())
        assertTrue(KnowledgeTools.extractLineAmounts("Free ₹0", "Zero").isEmpty())

        val tz = TimeZone.getTimeZone("UTC")
        fun utc(year: Int, month: Int, day: Int): Long = Calendar.getInstance(tz).apply {
            clear()
            set(year, month, day, 12, 0, 0)
        }.timeInMillis

        val now = utc(2026, Calendar.DECEMBER, 20)
        val foodTag = TagEntity(id = "tag_food", name = "Food")
        val travelTag = TagEntity(id = "tag_travel", name = "Travel")

        val notes = listOf(
            // Current month (Dec 2026)
            NoteWithDetails(
                note = NoteEntity(id = "n_dec", title = "Dec Receipts", body = "₹1,200 Dinner\nRs. 300.50 Coffee", createdAt = utc(2026, Calendar.DECEMBER, 15), updatedAt = utc(2026, Calendar.DECEMBER, 15)),
                checklistItems = listOf(ChecklistItemEntity(id = "c1", noteId = "n_dec", text = "$25.00 Tip", isChecked = false, sortOrder = 0)),
                attachments = emptyList(),
                tags = listOf(foodTag),
            ),
            // Archived receipt from last month (Nov 2026, within 30 days & this year) -> MUST BE INCLUDED
            NoteWithDetails(
                note = NoteEntity(id = "n_nov", title = "Dubai Trip", body = "450 AED Hotel", isArchived = true, createdAt = utc(2026, Calendar.NOVEMBER, 25), updatedAt = utc(2026, Calendar.NOVEMBER, 25)),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = listOf(travelTag),
            ),
            // Last year (Dec 2025)
            NoteWithDetails(
                note = NoteEntity(id = "n_old", title = "2025 Invoice", body = "USD 100 Hosting", createdAt = utc(2025, Calendar.DECEMBER, 5), updatedAt = utc(2025, Calendar.DECEMBER, 5)),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = emptyList(),
            ),
            // Trashed -> EXCLUDED
            NoteWithDetails(
                note = NoteEntity(id = "n_trash", title = "Deleted", body = "₹9,999 Mistake", isTrashed = true, createdAt = now, updatedAt = now),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = listOf(foodTag),
            ),
            // Locked -> EXCLUDED
            NoteWithDetails(
                note = NoteEntity(id = "n_lock", title = "Salary", body = "₹5,00,000 Secret", isLocked = true, createdAt = now, updatedAt = now),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = emptyList(),
            ),
            // Sensitive -> EXCLUDED
            NoteWithDetails(
                note = NoteEntity(id = "n_sens", title = "Bank", body = "$50,000 Savings", sensitiveKey = "s|w", createdAt = now, updatedAt = now),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = emptyList(),
            ),
        )

        val all = KnowledgeTools.summarizeSpending(notes, listOf(foodTag, travelTag), KnowledgeTools.SpendingPeriod.ALL, null, now, tz)
        assertEquals(3, all.noteCount)
        assertEquals(5, all.entries.size)
        assertEquals("₹1,500.50", all.byCurrency.first { it.currency == "₹" }.formatted)
        assertEquals("$125", all.byCurrency.first { it.currency == "$" }.formatted)
        assertEquals("AED 450", all.byCurrency.first { it.currency == "AED" }.formatted)
        assertEquals(listOf("2026-12", "2026-11", "2025-12"), all.byMonth.map { it.monthKey })
        assertTrue(all.byTag.any { it.tagName == "Food" } && all.byTag.any { it.tagName == "Travel" } && all.byTag.any { it.tagName == "Untagged" })

        val thisMonth = KnowledgeTools.summarizeSpending(notes, listOf(foodTag, travelTag), KnowledgeTools.SpendingPeriod.THIS_MONTH, null, now, tz)
        assertEquals(1, thisMonth.noteCount)
        assertEquals(3, thisMonth.entries.size)

        val last30 = KnowledgeTools.summarizeSpending(notes, listOf(foodTag, travelTag), KnowledgeTools.SpendingPeriod.LAST_30_DAYS, null, now, tz)
        assertEquals(2, last30.noteCount)

        val thisYear = KnowledgeTools.summarizeSpending(notes, listOf(foodTag, travelTag), KnowledgeTools.SpendingPeriod.THIS_YEAR, null, now, tz)
        assertEquals(2, thisYear.noteCount)

        val foodOnly = KnowledgeTools.summarizeSpending(notes, listOf(foodTag, travelTag), KnowledgeTools.SpendingPeriod.ALL, foodTag.id, now, tz)
        assertEquals(1, foodOnly.noteCount)
        assertTrue(foodOnly.entries.all { foodTag.id in it.tagIds })
    }

    @Test
    fun `Snippets filter, upsert, delete, encode-decode round-trip, and wire into slash command`() {
        assertEquals(5, KnowledgeTools.BUILT_IN_SNIPPETS.size)
        assertEquals("home_addr", KnowledgeTools.normalizeTrigger("  Home_Addr!! "))

        val added = KnowledgeTools.upsertSnippet(
            KnowledgeTools.BUILT_IN_SNIPPETS,
            KnowledgeTools.TextSnippet(id = "s_addr", title = "Home address", trigger = "", body = "42 Paper St, Pune  ", category = "Personal"),
        )
        assertEquals(6, added.size)
        val created = added.first { it.id == "s_addr" }
        assertEquals("homeaddress", created.trigger)
        assertEquals("42 Paper St, Pune", created.body)

        // Ranking: trigger prefix beats body match.
        val filtered = KnowledgeTools.filterSnippets(added, "call")
        assertEquals("snip_call", filtered.first().id)

        // Update existing by id.
        val updated = KnowledgeTools.upsertSnippet(added, created.copy(body = "99 Editorial Ln", trigger = "addr"))
        assertEquals(6, updated.size)
        assertEquals("addr", updated.first { it.id == "s_addr" }.trigger)

        // Blank title/body rejected safely.
        assertEquals(updated, KnowledgeTools.upsertSnippet(updated, created.copy(title = "   ")))

        // Encode/decode round-trip + edge cases.
        val json = KnowledgeTools.encodeSnippets(updated)
        assertEquals(updated, KnowledgeTools.decodeSnippets(json))
        assertEquals(KnowledgeTools.BUILT_IN_SNIPPETS, KnowledgeTools.decodeSnippets(null))
        assertEquals(KnowledgeTools.BUILT_IN_SNIPPETS, KnowledgeTools.decodeSnippets("not-json"))
        assertEquals(emptyList<KnowledgeTools.TextSnippet>(), KnowledgeTools.decodeSnippets("[]"))

        // Delete.
        val deleted = KnowledgeTools.deleteSnippet(updated, "s_addr")
        assertEquals(5, deleted.size)

        // Slash command contract: /snip matches "snippet" first and signals needsSnippet.
        assertEquals("snippet", CaptureTools.matchSlash("snip").first().id)
        val res = CaptureTools.applySlash("snippet", "Hello /snip", 6, 11)
        assertEquals("Hello ", res.text)
        assertEquals(6, res.cursor)
        assertTrue(res.needsSnippet)
    }

    @Test
    fun `UI QuickPeek, SpendingScreen, and Templates Snippets pass interactions and LayoutLint`() {
        val tag = TagEntity(id = "t_work", name = "Work")
        val target = NoteWithDetails(
            note = NoteEntity(id = "n_ref", title = "Launch Checklist", body = "Ship cleanly on Android & web."),
            checklistItems = listOf(ChecklistItemEntity(id = "i1", noteId = "n_ref", text = "Run Playwright", isChecked = true, sortOrder = 0)),
            attachments = emptyList(),
            tags = listOf(tag),
        )
        var pinnedId: String? = null
        var openedId: String? = null

        composeRule.setContent {
            MyKeepTheme {
                QuickPeekNoteDialog(
                    details = target,
                    tags = listOf(tag),
                    onOpenNote = { openedId = it },
                    onPinReference = { pinnedId = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("quick_peek_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Ship cleanly on Android & web.").assertIsDisplayed()
        composeRule.onNodeWithText("Run Playwright").assertIsDisplayed()
        val peekIssues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("QuickPeek LayoutLint: $peekIssues", peekIssues.isEmpty())
        composeRule.onNodeWithTag("quick_peek_reference").performClick()
        assertEquals("n_ref", pinnedId)
        composeRule.onNodeWithTag("quick_peek_open").performClick()
        assertEquals("n_ref", openedId)
    }

    @Test
    fun `UI QuickPeek masks locked note with zero plaintext leaked`() {
        val locked = NoteWithDetails(
            note = NoteEntity(id = "n_locked", title = "Secret Codes", body = "VAULT_PIN_9988", isLocked = true),
            checklistItems = listOf(ChecklistItemEntity(id = "i1", noteId = "n_locked", text = "Secret step", isChecked = false, sortOrder = 0)),
            attachments = emptyList(),
            tags = emptyList(),
        )
        composeRule.setContent {
            MyKeepTheme {
                QuickPeekNoteDialog(
                    details = locked,
                    tags = emptyList(),
                    onOpenNote = {},
                    onPinReference = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("quick_peek_locked_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_peek_reference").assertDoesNotExist()
        composeRule.onNodeWithText("VAULT_PIN_9988", substring = true).assertDoesNotExist()
        val issues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("Locked QuickPeek LayoutLint: $issues", issues.isEmpty())
    }

    @Test
    fun `UI SpendingScreen totals, filters, and opens source note cleanly`() {
        val foodTag = TagEntity(id = "t_food", name = "Food")
        val now = System.currentTimeMillis()
        val notes = listOf(
            NoteWithDetails(
                note = NoteEntity(id = "n_rec", title = "Lunch Receipt", body = "₹850 Thali\n$12 Coffee", createdAt = now, updatedAt = now),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = listOf(foodTag),
            ),
            NoteWithDetails(
                note = NoteEntity(id = "n_sec", title = "Vault Secret", body = "₹9,00,000 Hidden", isLocked = true, createdAt = now, updatedAt = now),
                checklistItems = emptyList(),
                attachments = emptyList(),
                tags = emptyList(),
            ),
        )
        var openedNoteId: String? = null
        composeRule.setContent {
            MyKeepTheme {
                SpendingScreen(
                    notes = notes,
                    tags = listOf(foodTag),
                    onBack = {},
                    onOpenNote = { openedNoteId = it },
                )
            }
        }
        composeRule.onNodeWithTag("spending_screen").assertIsDisplayed()
        composeRule.onAllNodesWithText("₹850").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("$12").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("₹9,00,000", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("spending_entry_0").performClick()
        assertEquals("n_rec", openedNoteId)
        val spendIssues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("SpendingScreen LayoutLint: $spendIssues", spendIssues.isEmpty())
    }

    @Test
    fun `UI TemplatesScreen Snippets tab creates snippets cleanly`() {
        var saved: KnowledgeTools.TextSnippet? = null

        composeRule.setContent {
            MyKeepTheme {
                TemplatesScreen(
                    templates = emptyList(),
                    onBack = {},
                    onUseTemplate = {},
                    onSaveCustomTemplate = {},
                    onDeleteTemplate = {},
                    snippets = KnowledgeTools.BUILT_IN_SNIPPETS,
                    onSaveSnippet = { saved = it },
                    onDeleteSnippet = {},
                )
            }
        }
        composeRule.onNodeWithTag("templates_tab_snippets").performClick()
        composeRule.onNodeWithTag("snippets_list").assertIsDisplayed()
        val tabIssues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertTrue("Snippets tab LayoutLint: $tabIssues", tabIssues.isEmpty())
        composeRule.onNodeWithTag("create_snippet_button").performClick()
        composeRule.onNodeWithTag("snippet_editor_title").performTextInput("Office Address")
        composeRule.onNodeWithTag("snippet_editor_body").performTextInput("Floor 5, Tech Park")
        composeRule.onNodeWithTag("save_snippet_button").performClick()
        assertEquals("Office Address", saved?.title)
        assertEquals("officeaddress", saved?.trigger)
        assertEquals("Floor 5, Tech Park", saved?.body)
    }

    @Test
    fun `UI SlashSnippetDialog filters built-ins and saves new snippet inline`() {
        var created: KnowledgeTools.TextSnippet? = null
        var picked: KnowledgeTools.TextSnippet? = null

        composeRule.setContent {
            MyKeepTheme {
                SlashSnippetDialog(
                    snippets = KnowledgeTools.BUILT_IN_SNIPPETS,
                    onPick = { picked = it },
                    onSaveNew = { created = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag("slash_snippet_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("snippet_search_input").performTextInput("call")
        composeRule.onNodeWithTag("slash_snippet_snip_call").assertIsDisplayed()
        composeRule.onNodeWithTag("snippet_new_toggle").performClick()
        composeRule.onNodeWithTag("snippet_title_input").performTextInput("Billing Info")
        composeRule.onNodeWithTag("snippet_body_input").performTextInput("GSTIN: 27ABCDE1234F1Z5")
        composeRule.onNodeWithTag("snippet_save_insert_button").performClick()
        assertEquals("Billing Info", created?.title)
        assertEquals("GSTIN: 27ABCDE1234F1Z5", picked?.body)
    }
}
