package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiConfig
import com.example.ai.AiDeepInsights
import com.example.ai.AiHttp
import com.example.ai.AiKeyCipher
import com.example.ai.AiKeyStore
import com.example.ai.AiNoteSheet
import com.example.ai.AiPreset
import com.example.ai.AiPresets
import com.example.ai.AiProvider
import com.example.ai.AiProviders
import com.example.ai.DeepImageFetcher
import com.example.ai.DeepInsights
import com.example.ai.DeepInsightsActions
import com.example.ai.DeepInsightsSection
import com.example.ai.DeepSeenHistory
import com.example.ai.DeepSuggestion
import com.example.ai.DeepThread
import com.example.ai.DeepTurn
import com.example.ai.HttpReply
import com.example.ai.PresetResult
import com.example.capture.ImageSearchEngine
import com.example.capture.WebImageResult
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.ui.screens.PickNotesToMergeContent
import com.example.ui.screens.matchesPickNotesQuery
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.util.UUID

/**
 * Exhaustive unit, Compose UI, and 320dp @ 200% font LayoutLint tests for v1.72.0:
 * - Part A: Zero-duplicate Deeper Insights (reworded note facts, phones, codes, bullets, reminded dates),
 *   multi-page image fetching + Wikimedia stem/caption dedup, rotating fresh-angle prompts,
 *   1-shot silent novelty retry, and "+ More insights" appending rounds without losing prior rounds.
 * - Part B: Lossless AI "Restructure note" featured banner, style picker, automated Preservation Audit,
 *   1-tap "Restore missing details" retry, Compare before/after view, and [x]/[ ] checklist preservation.
 * - Part C: Multi-search keyword filtering, additive "Select all (N)", "Selected (N)" chip, and
 *   persistent removable chips tray inside Pick notes (Merge).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class V172DeepInsightsAndRestructureTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val originalAiHttp = AiProviders.http

    private class PlainTestCipher : AiKeyCipher {
        override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray> = ByteArray(12) { 1 } to plain
        override fun decrypt(iv: ByteArray, data: ByteArray): ByteArray = data
        override fun reset() {}
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AiProviders.resetBackupKeyForTests()
        AiProviders.resetBusyForTests()
    }

    @After
    fun tearDown() {
        AiProviders.http = originalAiHttp
        AiProviders.resetBackupKeyForTests()
        AiProviders.resetBusyForTests()
    }

    private fun geminiJsonReply(obj: JSONObject, sourceHost: String? = null): HttpReply {
        val cand = JSONObject()
            .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "```json\n$obj\n```"))))
        if (sourceHost != null) {
            cand.put(
                "groundingMetadata",
                JSONObject().put(
                    "groundingChunks",
                    JSONArray().put(JSONObject().put("web", JSONObject().put("uri", "https://$sourceHost/guide").put("title", sourceHost))),
                ),
            )
        }
        return HttpReply(200, JSONObject().put("candidates", JSONArray().put(cand)).toString())
    }

    // ==================== PART A: ZERO-DUPLICATE DEEPER INSIGHTS & + MORE INSIGHTS ====================

    @Test
    fun deeperInsights_blocksRewordedNoteFactsPhonesCodesBulletsAndRemindedDates_whileKeepingNetNew() {
        val remindedMs = com.example.ai.AiTools.parseLocalTime("2027-06-01T09:00")!!
        val note = NoteWithDetails(
            note = NoteEntity(
                id = "n-basu",
                title = "Basu Tailors",
                body = "Shop 1, Sion East, Mumbai.\nPhone: +91 98201-12345\nAMFI Reg: ARN-364941\nBattery lasts 30 hours.\n- Call Basu before Friday",
                reminderTimeMillis = remindedMs,
            ),
            tags = listOf(TagEntity(id = "t1", name = "Tailors")),
            checklistItems = listOf(ChecklistItemEntity(noteId = "n-basu", text = "Buy denim fabric")),
            attachments = listOf(
                AttachmentEntity(
                    noteId = "n-basu",
                    type = AttachmentType.IMAGE,
                    localPath = "/tmp/arvind.jpg",
                    caption = "Arvind (company)",
                ),
            ),
        )

        // noteForPrompt includes active reminder timestamp so AI sees it.
        assertTrue(AiPresets.noteForPrompt(note, listOf("Tailors")).contains("Reminder set:"))

        val raw = DeepInsights(
            summary = "Bespoke denim tailor insights.",
            kind = "place",
            facts = listOf(
                "Location" to "Sion East, Mumbai", // already in body under different label!
                "Contact" to "98201-12345", // phone already in body!
                "Registration" to "ARN-364941", // code already in body!
                "Battery life" to "Up to 30 hours with ANC", // topic + number already in body!
                "Driver" to "30mm carbon fiber", // net-new! must NOT false-positive on "30"
                "Opening hours" to "10 AM - 8 PM Tue-Sun", // net-new!
            ),
            suggestions = listOf(
                DeepSuggestion("Visit Shop 1, Sion East, Mumbai", "tip", null, null, null), // already in note!
                DeepSuggestion("Remind me about fitting", "reminder", null, "2027-06-01T09:05", null), // within 15m of reminder!
                DeepSuggestion("Ask about selvedge shrinkage allowance", "tip", null, null, null), // net-new!
            ),
            dates = listOf(
                "Existing fitting" to "2027-06-01T09:05", // within 15m of existing reminder!
                "Summer fabric sale" to "2027-07-15T09:00", // net-new un-reminded date!
            ),
            todos = listOf(
                "Call Basu before Friday", // plain bullet already in body!
                "Buy denim fabric", // already in checklist!
                "Ask about selvedge fabric shrinkage", // net-new!
            ),
            suggestedImages = listOf(
                WebImageResult("im1", "Arvind (company)", "https://img.example/arvind.jpg", "https://img.example/arvind-t.jpg", "https://example.com", "Wikipedia", "Wikipedia"),
                WebImageResult("im2", "Selvedge denim loom", "https://img.example/loom.jpg", "https://img.example/loom-t.jpg", "https://example.com", "Wikimedia", "Wikimedia"),
            ),
        )

        val deduped = AiDeepInsights.deduplicateResult(raw, note, listOf("Tailors"), listOf(note), DeepSeenHistory.EMPTY, isMorePass = false)
        assertEquals(listOf("Driver", "Opening hours"), deduped.facts.map { it.first })
        assertEquals(listOf("Ask about selvedge shrinkage allowance"), deduped.suggestions.map { it.text })
        assertEquals(listOf("Summer fabric sale"), deduped.dates.map { it.first })
        assertEquals(listOf("Ask about selvedge fabric shrinkage"), deduped.todos)
        assertEquals(listOf("im2"), deduped.suggestedImages.map { it.id })
    }

    @Test
    fun deeperInsights_paginatesImagesDedupsWikimediaStemsAndRetriesOnceOnDuplicateRound() = runBlocking {
        // Wikimedia different thumb widths resolve to the exact same canonical stem!
        assertEquals(
            "arvind_store_mumbai",
            AiDeepInsights.imageCanonicalStem("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg"),
        )
        assertEquals(
            AiDeepInsights.imageCanonicalStem("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg"),
            AiDeepInsights.imageCanonicalStem("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/960px-Arvind_store_mumbai.jpg"),
        )
        assertEquals(
            AiDeepInsights.imageCanonicalStem("https://upload.wikimedia.org/wikipedia/commons/a/Arvind_store_mumbai.jpg"),
            AiDeepInsights.imageCanonicalStem("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg"),
        )

        // Paginated image fetcher automatically advances to page 2 when page 1 items were seen!
        val pagesRequested = mutableListOf<Int>()
        val pagedFetcher = DeepImageFetcher { _, _, _, page ->
            pagesRequested += page
            when (page) {
                1 -> listOf(
                    WebImageResult("p1", "Arvind store", "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg", "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg", "https://en.wikipedia.org", "Wikipedia", "Wikipedia"),
                )
                2 -> listOf(
                    WebImageResult("p2-dup-stem", "Arvind storefront", "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/960px-Arvind_store_mumbai.jpg", "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/960px-Arvind_store_mumbai.jpg", "https://en.wikipedia.org", "Wikipedia", "Wikipedia"),
                    WebImageResult("p2-fresh", "Japanese selvedge loom", "https://upload.wikimedia.org/wikipedia/commons/b/Selvedge_loom.jpg", "https://thumb.wikimedia.org/wikipedia/commons/thumb/b/640px-Selvedge_loom.jpg", "https://en.wikipedia.org", "Wikipedia", "Wikipedia"),
                )
                else -> emptyList()
            }
        }
        val imgs = AiDeepInsights.fetchSuggestedImages(
            imageQueries = listOf("Arvind denim"),
            kind = "topic",
            fallbackSubject = "",
            seenImageUrls = setOf("https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-Arvind_store_mumbai.jpg"),
            fetcher = pagedFetcher,
            seenImageStems = setOf("arvind_store_mumbai"),
        )
        assertTrue(pagesRequested.contains(2))
        assertEquals(listOf("p2-fresh"), imgs.map { it.id })

        // 1-shot silent novelty retry: Pass 2 attempt 1 returns duplicates -> automatically retries ONCE with CRITICAL RETRY -> returns fresh facts!
        val note = NoteWithDetails(
            note = NoteEntity(id = "n-retry", title = "Sony WH-1000XM5", body = "Wireless headphones"),
            tags = emptyList(),
            checklistItems = emptyList(),
            attachments = emptyList(),
        )
        val seen = DeepSeenHistory(
            noteId = "n-retry",
            rounds = 1,
            summaries = listOf("Overview of Sony WH-1000XM5 specs."),
            facts = listOf("Battery: 30 hours with ANC"),
            imageUrls = listOf("https://img.example/xm5-1.jpg"),
            imageQueries = listOf("Sony XM5 side view"),
        )
        var callCount = 0
        val capturedPrompts = mutableListOf<String>()
        AiProviders.http = AiHttp { _, _, _, body ->
            callCount++
            capturedPrompts += body.orEmpty()
            if (callCount == 1) {
                // Attempt 1 repeats already-seen fact (reworded!)
                geminiJsonReply(
                    JSONObject()
                        .put("summary", "Repeated overview.")
                        .put("kind", "product")
                        .put("facts", JSONArray().put(JSONObject().put("label", "Battery life").put("value", "30 hours with ANC")))
                        .put("image_queries", JSONArray().put("Sony XM5 side view")),
                )
            } else {
                // Attempt 2 pivots to a brand-new angle!
                geminiJsonReply(
                    JSONObject()
                        .put("summary", "Comparing competing ANC alternatives and earpad care.")
                        .put("kind", "product")
                        .put("facts", JSONArray().put(JSONObject().put("label", "Hinge care").put("value", "Store flat in hardshell case to avoid swivel stress")))
                        .put("image_queries", JSONArray().put("Sony XM5 replacement earpads")),
                )
            }
        }
        val cfg = AiConfig(AiProvider.GEMINI, "AIzaTestKey", "gemini-2.5-flash")
        val res = AiDeepInsights.run(
            cfg = cfg,
            note = note,
            all = listOf(note),
            tags = emptyList(),
            noteTagPaths = emptyList(),
            allTags = emptyList(),
            opts = AiDeepInsights.Options(mask = false, maskNames = false, includeImages = false),
            seen = seen,
        )
        assertEquals(2, callCount)
        assertTrue(capturedPrompts[0].contains("FRESH-ANGLE DISCOVERY PASS"))
        assertTrue(capturedPrompts[1].contains("CRITICAL RETRY"))
        assertFalse(res.allFilteredAsSeen)
        assertEquals(listOf("Hinge care"), res.facts.map { it.first })
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun deepInsightsSection_moreInsightsAppendsRound2AndPassesLayoutLint() {
        val prefs = context.getSharedPreferences("v172_deep_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val keys = AiKeyStore(prefs, PlainTestCipher())
        keys.save(AiProvider.GEMINI, "gemini-flash-latest", "AIzaTestKey123456")

        val noteId = "note-more-${UUID.randomUUID()}"
        val note = NoteWithDetails(
            note = NoteEntity(id = noteId, title = "Sony WH-1000XM5", body = "Considering buying"),
            tags = emptyList(),
            checklistItems = emptyList(),
            attachments = emptyList(),
        )
        val round1 = DeepInsights(
            summary = "Flagship ANC headphones.",
            kind = "product",
            facts = listOf("Battery" to "30 hours with ANC"),
        )
        AiDeepInsights.saveThread(
            context,
            DeepThread(
                noteId = noteId,
                updatedAt = System.currentTimeMillis(),
                turns = listOf(DeepTurn(id = "t1", question = null, webSearch = true, result = round1)),
            ),
        )
        AiDeepInsights.recordSeenHistory(context, noteId, round1)

        AiProviders.http = AiHttp { _, _, _, _ ->
            geminiJsonReply(
                JSONObject()
                    .put("summary", "Alternatives and durability tips for long-term ownership.")
                    .put("kind", "product")
                    .put("facts", JSONArray().put(JSONObject().put("label", "Alternative").put("value", "Bose QC Ultra offers deeper earcups"))),
            )
        }

        val actions = DeepInsightsActions(
            onOpenNote = {},
            onLinkNote = {},
            onAddTag = {},
            onSetReminder = {},
            onAddTodos = {},
            onNewChecklist = {},
            onAppendText = { _, _ -> },
        )

        try {
            composeRule.setContent {
                MyKeepTheme {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        DeepInsightsSection(
                            keys = keys,
                            details = note,
                            allNotes = listOf(note),
                            noteTagPaths = emptyList(),
                            allTagPaths = emptyList(),
                            actions = actions,
                        )
                    }
                }
            }

            composeRule.onNodeWithTag("deep_more_insights").performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag("deep_turn_1").fetchSemanticsNodes().isNotEmpty()
            }
            // Both Round 1 and appended Round 2 are present!
            composeRule.onNodeWithTag("deep_turn_0").assertExists()
            composeRule.onNodeWithTag("deep_round_label_1").assertTextContains("More insights · Round 2", substring = true)
            composeRule.onNodeWithTag("deep_turn_facts_1").assertExists()

            val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
            assertEquals("LayoutLint violations:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)
        } finally {
            AiDeepInsights.clearThread(context, noteId)
            AiDeepInsights.resetSeenHistory(context, noteId)
        }
    }

    // ==================== PART B: LOSSLESS AI RESTRUCTURE NOTE ====================

    @Test
    fun restructureNote_preservationAuditDetectsMissingDetailsAndPassesWhenRestored() {
        val body = "Contact Nitesh Patidar at nitesh@example.com or +91 98201-12345.\n" +
            "AMFI Reg ARN-364941, fee ₹5,000 due 12/03/2027.\n" +
            "See https://patidarfinancialfreedom.com/plan and [[Tax Planning 2027]]."
        val checklist = listOf("Verify KYC documents" to true, "Sign mandate" to false)

        // Lossy draft drops URL, [[note link]], phone, code, price, and unchecks the done item!
        val lossy = PresetResult(
            text = "## Advisor\nNitesh Patidar — email nitesh@example.com. Date: 12/03/2027.\n- [ ] Verify KYC documents\n- [ ] Sign mandate",
        )
        val warnAudit = AiPresets.auditRestructurePreservation(body, checklist, lossy)
        assertFalse(warnAudit.passed)
        assertTrue(warnAudit.missingItems.any { it.contains("patidarfinancialfreedom.com") })
        assertTrue(warnAudit.missingItems.any { it.contains("[[Tax Planning 2027]]") })
        assertTrue(warnAudit.missingItems.any { it.contains("98201") })
        assertTrue(warnAudit.missingItems.any { it.contains("ARN-364941") })
        assertTrue(warnAudit.missingItems.any { it.contains("5,000") })
        assertTrue(warnAudit.missingItems.any { it.contains("Verify KYC documents") })

        val fixPrompt = AiPresets.buildRestructureFixInput(body, lossy, warnAudit.missingItems, "Sections & bullets")
        assertTrue(fixPrompt.contains("MISSING DETAILS TO RESTORE"))
        assertTrue(fixPrompt.contains("ARN-364941"))

        // Lossless draft keeps every single detail and [x] checked state!
        val lossless = PresetResult(
            text = "## Advisor Details\n" +
                "- **Name:** Nitesh Patidar\n" +
                "- **Email:** nitesh@example.com\n" +
                "- **Phone:** +91 98201-12345\n" +
                "- **AMFI Reg:** ARN-364941\n" +
                "- **Fee:** ₹5,000 (due 12/03/2027)\n" +
                "- **Website:** https://patidarfinancialfreedom.com/plan\n" +
                "- **Related:** [[Tax Planning 2027]]\n\n" +
                "## Tasks\n- [x] Verify KYC documents\n- [ ] Sign mandate",
        )
        val okAudit = AiPresets.auditRestructurePreservation(body, checklist, lossless)
        assertTrue("Expected lossless audit to pass, missing=${okAudit.missingItems}", okAudit.passed)
        assertTrue(okAudit.missingItems.isEmpty())

        // parseChecklistLine preserves [x] / [ ] states cleanly
        assertEquals("Book flights" to true, AiPresets.parseChecklistLine("[x] Book flights"))
        assertEquals("Pack bags" to false, AiPresets.parseChecklistLine("[ ] Pack bags"))
        assertEquals("Plain entry" to false, AiPresets.parseChecklistLine("Plain entry"))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun aiNoteSheet_restructureFlowWarnsRestoresInOneTapAndTogglesCompare() {
        val prefs = context.getSharedPreferences("v172_restructure_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val keys = AiKeyStore(prefs, PlainTestCipher())
        keys.save(AiProvider.GEMINI, "gemini-flash-latest", "AIzaTestKey123456")

        val body = "Pay ₹5,000 to Basu Tailors (+91 98201-12345) via https://basu.example.com and check [[Fabric Notes]]."
        val details = NoteWithDetails(
            note = NoteEntity(id = "n-r1", title = "Basu Order", body = body),
            tags = emptyList(),
            checklistItems = emptyList(),
            attachments = emptyList(),
        )

        var callNum = 0
        AiProviders.http = AiHttp { _, _, _, _ ->
            callNum++
            val text = if (callNum == 1) {
                // First pass accidentally drops ₹5,000 and [[Fabric Notes]]
                "## Basu Tailors\n- Phone: +91 98201-12345\n- Link: https://basu.example.com"
            } else {
                // 1-tap Restore missing details fixes everything!
                "## Basu Tailors\n- Amount: ₹5,000\n- Phone: +91 98201-12345\n- Link: https://basu.example.com\n- Related: [[Fabric Notes]]"
            }
            HttpReply(
                200,
                JSONObject().put(
                    "candidates",
                    JSONArray().put(
                        JSONObject().put(
                            "content",
                            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", JSONObject().put("text", text).toString()))),
                        ),
                    ),
                ).toString(),
            )
        }

        var appliedBody: String? = null
        composeRule.setContent {
            MyKeepTheme {
                AiNoteSheet(
                    keys = keys,
                    details = details,
                    body = body,
                    selection = null,
                    allTags = emptyList(),
                    noteTags = emptyList(),
                    onApply = { appliedBody = it.body },
                    onSetReminder = {},
                    onNewNote = { _, _, _ -> },
                    onReminderNotes = {},
                    onAskAssistant = {},
                    onDeepInsights = {},
                    onDismiss = {},
                )
            }
        }

        // Open featured Restructure note card -> style picker -> Auto (best fit)
        composeRule.onNodeWithTag("ai_sheet_restructure").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("ai_restructure_panel").assertExists()
        composeRule.onNodeWithTag("ai_restructure_auto").performScrollTo().performClick()

        // Audit catches dropped ₹5,000 & [[Fabric Notes]] -> 1-tap Restore missing details fixes them!
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("ai_restructure_audit_warn").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("ai_restructure_audit_ok").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("ai_note_error").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("ai_note_error").fetchSemanticsNodes().firstOrNull()?.let { errNode ->
            throw AssertionError("Restructure failed with error: " + errNode.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString())
        }
        composeRule.onNodeWithTag("ai_restructure_audit_warn").assertExists()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ai_restructure_fix").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("ai_restructure_audit_ok").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("ai_note_error").fetchSemanticsNodes().isNotEmpty() ||
                callNum >= 2
        }
        assertEquals("Expected restore HTTP call #2 (callNum=$callNum)", 2, callNum)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("ai_restructure_audit_ok").fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithTag("ai_note_error").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("ai_restructure_audit_ok").assertExists()

        // Toggle Compare before / after view -> renders cleanly with 0 LayoutLint violations
        composeRule.onNodeWithTag("ai_restructure_compare_tab").performScrollTo().performClick()
        composeRule.onNodeWithTag("ai_restructure_compare_view").performScrollTo().assertExists()
        val violations = LayoutLint.check(composeRule.onNodeWithTag("ai_note_sheet").fetchSemanticsNode())
        assertEquals("LayoutLint violations:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)

        // Replace applies lossless restructured body
        composeRule.onNodeWithTag("ai_apply_replace").performClick()
        assertTrue(appliedBody.orEmpty().contains("₹5,000"))
        assertTrue(appliedBody.orEmpty().contains("[[Fabric Notes]]"))
    }

    // ==================== PART C: MULTI-SEARCH PICK NOTES (MERGE) ====================

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun pickNotesToMerge_multiSearchPreservesPicksSelectAllMatchesAndSelectedTrayPassesLayoutLint() {
        val tTailor = TagEntity(id = "tag-t", name = "Clothing")
        val notes = listOf(
            NoteWithDetails(note = NoteEntity(id = "n1", title = "Basu Tailors", body = "Sion East denim jeans"), tags = listOf(tTailor)),
            NoteWithDetails(note = NoteEntity(id = "n2", title = "Dagli Tailors", body = "Bespoke shirts"), tags = listOf(tTailor)),
            NoteWithDetails(note = NoteEntity(id = "n3", title = "Office chairs", body = "Mahim ergonomic chair"), checklistItems = listOf(ChecklistItemEntity(noteId = "n3", text = "Test lumbar support"))),
            NoteWithDetails(note = NoteEntity(id = "n4", title = "Dentist", body = "Thursday 4pm")),
        )

        // Pure query matcher checks title, body, checklist, and tags with multi-word AND.
        assertTrue(matchesPickNotesQuery(notes[0], "basu clothing"))
        assertTrue(matchesPickNotesQuery(notes[2], "lumbar chair"))
        assertFalse(matchesPickNotesQuery(notes[3], "tailor"))

        var mergedSelection: List<String> = emptyList()
        composeRule.setContent {
            MyKeepTheme {
                PickNotesToMergeContent(
                    activeNotes = notes,
                    onMergeNotes = { ids, _, _, onSuccess ->
                        mergedSelection = ids
                        onSuccess()
                    },
                )
            }
        }

        // Search #1: "tailor" -> Select all (2) grabs both tailor notes!
        composeRule.onNodeWithTag("pick_merge_search").performTextInput("tailor")
        composeRule.onNodeWithTag("pick_merge_select_matches").assertTextContains("Select all (2)", substring = true).performClick()
        composeRule.onNodeWithTag("pick_merge_select_matches").assertTextContains("Deselect matches (2)", substring = true)
        composeRule.onNodeWithTag("pick_merge_selected_tray").assertIsDisplayed()

        // Clear search & Search #2: "lumbar" -> earlier 2 picks STAY selected in tray while list shows Office chairs!
        composeRule.onNodeWithTag("pick_merge_search_clear").performClick()
        composeRule.onNodeWithTag("pick_merge_search").performTextInput("lumbar")
        composeRule.onNodeWithTag("pick_merge_row_n3").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("pick_merge_filter_selected").assertTextContains("Selected (3)", substring = true)
        composeRule.onNodeWithTag("pick_merge_button").assertIsEnabled().assertTextContains("Merge 3…", substring = true)

        // Remove 1 earlier pick directly from the selected chips tray -> drops to 2 selected!
        composeRule.onNodeWithTag("pick_merge_selected_chip_n2").performClick()
        composeRule.onNodeWithTag("pick_merge_button").assertTextContains("Merge 2…", substring = true)

        // Clear search & switch to Selected (2) filter -> shows exact 2 picked notes across both searches!
        composeRule.onNodeWithTag("pick_merge_search_clear").performClick()
        composeRule.onNodeWithTag("pick_merge_filter_selected").performClick()
        composeRule.onNodeWithTag("pick_merge_row_n1").assertExists()
        composeRule.onNodeWithTag("pick_merge_row_n3").assertExists()

        // 0 LayoutLint violations at 320dp @ 200% font scale!
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("LayoutLint violations:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)

        // Confirm merge receives exact combined picks [n1, n3]!
        composeRule.onNodeWithTag("pick_merge_button").performClick()
        composeRule.onNodeWithText("Merge").performClick()
        assertEquals(listOf("n1", "n3"), mergedSelection)
    }

    // ==================== v1.72.1: INSIGHTS AI-KEY SETUP PROMPT ====================

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun deepInsightsSection_withoutKeyShowsSetupPromptAndNavigatesCleanlyAt320dp200Percent() {
        val prefs = context.getSharedPreferences("v1721_nokey_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val keys = AiKeyStore(prefs, PlainTestCipher())
        val normalNote = NoteWithDetails(note = NoteEntity(id = "n-nokey", title = "Asian Store", body = "Check hours"))
        val privateNote = NoteWithDetails(note = NoteEntity(id = "n-priv", title = "Vault Secret", body = "Hidden", isLocked = true))
        val actions = DeepInsightsActions(
            onOpenNote = {}, onLinkNote = null, onAddTag = {}, onSetReminder = {},
            onAddTodos = null, onNewChecklist = {}, onAppendText = null,
        )
        var setupClicked = 0
        var activeNote by mutableStateOf(normalNote)
        composeRule.setContent {
            MyKeepTheme {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    DeepInsightsSection(
                        keys = keys,
                        details = activeNote,
                        allNotes = listOf(normalNote),
                        noteTagPaths = emptyList(),
                        allTagPaths = emptyList(),
                        actions = actions,
                        onSetupAiKey = { setupClicked++ },
                    )
                }
            }
        }
        // Without a key: deep_insights is absent, subtle setup prompt appears and navigates cleanly.
        composeRule.onNodeWithTag("deep_insights").assertDoesNotExist()
        composeRule.onNodeWithTag("deep_insights_setup").assertIsDisplayed()
        composeRule.onNodeWithTag("deep_insights_setup_btn").assertIsDisplayed().performClick()
        assertEquals(1, setupClicked)
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("LayoutLint violations:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)

        // Private notes show neither Deeper insights nor the setup prompt.
        composeRule.runOnIdle { activeNote = privateNote }
        composeRule.onNodeWithTag("deep_insights_setup").assertDoesNotExist()
        composeRule.onNodeWithTag("deep_insights").assertDoesNotExist()
    }
}
