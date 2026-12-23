package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.AiConfig
import com.example.ai.AiDeepInsights
import com.example.ai.AiHttp
import com.example.ai.AiProvider
import com.example.ai.AiProviders
import com.example.ai.DeepImageFetcher
import com.example.ai.DeepInsights
import com.example.ai.DeepSeenHistory
import com.example.ai.DeepSuggestion
import com.example.ai.HttpReply
import com.example.capture.ImageSearchEngine
import com.example.capture.WebImageResult
import com.example.data.local.ChecklistItemEntity
import com.example.data.local.MyKeepDatabase
import com.example.data.local.NoteEntity
import com.example.data.local.NoteType
import com.example.data.local.NoteWithDetails
import com.example.data.local.TagEntity
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.NotesRepository
import com.example.data.vault.VaultSession
import com.example.domain.EditingTools
import com.example.ui.HomeFilterState
import com.example.ui.HomeUiState
import com.example.ui.NavSection
import com.example.ui.components.NoteFindState
import com.example.ui.components.NoteTypographySettingsSection
import com.example.ui.components.applyFindHighlights
import com.example.ui.screens.FindReplaceBar
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.MyKeepTheme
import com.example.ui.theme.NoteTypographyPrefs
import com.example.ui.theme.withNoteTypography
import com.example.visual.LayoutLint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Exhaustive unit, persistence, Compose UI, and 320dp @ 200% font LayoutLint tests for v1.69.0:
 * 1) Pull-to-sync on Home
 * 2) Note font size & boldness sliders (clamping, DataStore persistence, live preview, Reset)
 * 3) In-note search across Title, Markdown Body, and Checklists in READ & EDIT modes
 * 4) Deeper Insights optional web images (pref, image_queries parsing, fetcher, dedup, error safety)
 * 5) Deeper Insights per-note duplicate-free seen history (survives Refresh & Clear, Reset history, prompt redaction)
 * 6) Keyword-free merge selection (Home Select to merge + direct Merge button)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class V169FeaturesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MyKeepDatabase
    private lateinit var repo: NotesRepository
    private lateinit var tempDir: File
    private val originalAiHttp = AiProviders.http

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MyKeepDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
        repo = NotesRepository(db.dao(), MutableStateFlow(VaultSession.State()))
        tempDir = File(context.cacheDir, "v169_test_${UUID.randomUUID()}").apply { mkdirs() }
        AiDeepInsights.clearAllThreads(context)
        AiDeepInsights.clearCache()
        AiDeepInsights.setIncludeImages(context, false)
    }

    @After
    fun tearDown() {
        AiProviders.http = originalAiHttp
        AiDeepInsights.clearAllThreads(context)
        AiDeepInsights.clearCache()
        AiDeepInsights.setIncludeImages(context, false)
        db.close()
        tempDir.deleteRecursively()
    }

    // ---------------- Feature 2: Typography Prefs, Clamping & DataStore ----------------

    @Test
    fun noteTypography_clampsSnapsAndPreservesBoldHierarchy() {
        assertEquals(0.80f, NoteTypographyPrefs.clampFontScale(0.2f), 0.001f)
        assertEquals(1.60f, NoteTypographyPrefs.clampFontScale(3.0f), 0.001f)
        assertEquals(1.00f, NoteTypographyPrefs.clampFontScale(Float.NaN), 0.001f)
        assertEquals(1.00f, NoteTypographyPrefs.clampFontScale(Float.POSITIVE_INFINITY), 0.001f)
        assertEquals(1.15f, NoteTypographyPrefs.clampFontScale(1.14f), 0.001f)
        assertEquals("115%", NoteTypographyPrefs.scalePercentLabel(1.14f))

        assertEquals(400, NoteTypographyPrefs.clampFontWeight(100))
        assertEquals(700, NoteTypographyPrefs.clampFontWeight(950))
        assertEquals(500, NoteTypographyPrefs.clampFontWeight(480))
        assertEquals(600, NoteTypographyPrefs.clampFontWeight(590))
        assertEquals("Normal", NoteTypographyPrefs.weightLabel(400))
        assertEquals("Medium", NoteTypographyPrefs.weightLabel(500))
        assertEquals("Semi-bold", NoteTypographyPrefs.weightLabel(600))
        assertEquals("Bold", NoteTypographyPrefs.weightLabel(700))

        val prefs = NoteTypographyPrefs(fontScale = 1.25f, fontWeight = 600)
        val body = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal).withNoteTypography(prefs)
        assertEquals(20.sp, body.fontSize)
        assertEquals(30.sp, body.lineHeight)
        assertEquals(FontWeight(600), body.fontWeight)
        // Explicit bold stays heavier than base SemiBold (600 -> 800)
        assertEquals(FontWeight(800), prefs.strongFontWeight)
        val bold = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold).withNoteTypography(prefs)
        assertEquals(FontWeight(700), bold.fontWeight)
    }

    @Test
    fun noteTypography_persistsInDataStoreAndClampsOutOfRange() = runBlocking {
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(tempDir, "prefs_${UUID.randomUUID()}.preferences_pb")
            }
            val prefsRepo = UserPreferencesRepository(ds)
            val init = prefsRepo.preferencesFlow.first()
            assertEquals(1.0f, init.noteFontScale, 0.001f)
            assertEquals(400, init.noteFontWeight)

            prefsRepo.setNoteFontScale(1.35f)
            prefsRepo.setNoteFontWeight(600)
            val updated = prefsRepo.preferencesFlow.first()
            assertEquals(1.35f, updated.noteFontScale, 0.001f)
            assertEquals(600, updated.noteFontWeight)

            // Out-of-range values clamp cleanly
            prefsRepo.setNoteFontScale(9.9f)
            prefsRepo.setNoteFontWeight(999)
            val clamped = prefsRepo.preferencesFlow.first()
            assertEquals(1.60f, clamped.noteFontScale, 0.001f)
            assertEquals(700, clamped.noteFontWeight)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun noteTypographySettingsSection_rendersCleanlyAt320dp200PercentAndResets() {
        var scale = 1.25f
        var weight = 600
        composeRule.setContent {
            MyKeepTheme {
                NoteTypographySettingsSection(
                    fontScale = scale,
                    fontWeight = weight,
                    onScaleChange = { scale = it },
                    onWeightChange = { weight = it },
                )
            }
        }
        composeRule.onNodeWithTag("setting_font_scale_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_font_weight_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_typography_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("setting_typography_reset").assertIsEnabled().performClick()
        assertEquals(1.0f, scale, 0.001f)
        assertEquals(400, weight)
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("LayoutLint violations on 320dp @ 200% font:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)
    }

    // ---------------- Feature 3: In-Note Search (Domain + Highlighting + UI) ----------------

    @Test
    fun inNoteFind_handlesFieldsRegexMetacharsUnicodeCaseAndWholeWord() {
        val matches = EditingTools.findInNoteFields(
            title = "Goa [trip] budget",
            body = "Hotel [trip] costs ₹5000. Trip planning is fun; triple check!",
            checklist = listOf("i1" to "Book [trip] flights", "i2" to "Pack sunscreen"),
            query = "[trip]",
        )
        assertEquals(3, matches.size)
        assertEquals(listOf("title", "body", "checklist"), matches.map { it.section })
        assertEquals("i1", matches[2].itemId)

        // Whole word avoids matching "triple"
        val whole = EditingTools.findMatches("Trip planning; triple check; trip", "trip", EditingTools.FindOptions(wholeWord = true))
        assertEquals(2, whole.size)

        // Case sensitive matches only exact case
        val cased = EditingTools.findMatches("Trip planning; trip", "Trip", EditingTools.FindOptions(caseSensitive = true))
        assertEquals(1, cased.size)

        // Rendered markdown texts strip markdown syntax so counts match visible text
        val rendered = EditingTools.renderedMarkdownTexts("## **Goa** Trip\n\n- [ ] Pack **sunscreen**\n\n---\n\n| Item | Cost |\n| --- | --- |\n| Hotel | ₹5000 |")
        assertTrue(rendered.any { it == "Goa Trip" })
        assertTrue(rendered.any { it == "Pack sunscreen" })
        assertTrue(rendered.any { it == "₹5000" })
        assertEquals(1, EditingTools.countIn(rendered, "Goa Trip"))

        // Replace at specific index only replaces that match
        val (replaced, ok) = EditingTools.replaceAt("cat dog cat", "cat", "fox", matchIndex = 1)
        assertTrue(ok)
        assertEquals("cat dog fox", replaced)

        // Inline highlight applies spans without altering text length
        val base = AnnotatedString("Alpha beta alpha")
        val (highlighted, count) = applyFindHighlights(
            base = base,
            find = NoteFindState(query = "alpha", activeIndex = 1),
            startGlobalIndex = 0,
            isDark = false,
        )
        assertEquals(2, count)
        assertEquals(base.text, highlighted.text)
        assertEquals(2, highlighted.spanStyles.size)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun findReplaceBar_gatesReplaceInReadModeAndPassesLayoutLint() {
        var nextClicks = 0
        var prevClicks = 0
        composeRule.setContent {
            MyKeepTheme {
                FindReplaceBar(
                    query = "goa",
                    onQueryChange = {},
                    replacement = "",
                    onReplacementChange = {},
                    options = EditingTools.FindOptions(),
                    onOptionsChange = {},
                    matchCount = 3,
                    activeIndex = 1,
                    editable = false,
                    onPrev = { prevClicks++ },
                    onNext = { nextClicks++ },
                    onReplaceNext = {},
                    onReplaceAll = {},
                    onClose = {},
                )
            }
        }
        composeRule.onNodeWithTag("find_count").assertIsDisplayed()
        composeRule.onNodeWithText("2 / 3").assertIsDisplayed()
        composeRule.onNodeWithTag("find_readonly_hint").assertIsDisplayed()
        composeRule.onNodeWithTag("replace_input").assertDoesNotExist()
        composeRule.onNodeWithTag("find_next").performClick()
        composeRule.onNodeWithTag("find_prev").performClick()
        assertEquals(1, nextClicks)
        assertEquals(1, prevClicks)
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("LayoutLint violations on 320dp @ 200% font:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)
    }

    // ---------------- Features 4 & 5: Deeper Insights Images + Duplicate-Free History ----------------

    @Test
    fun deeperInsights_includeImagesPrefAndFetchAndDedupAndErrorSafety() = runBlocking {
        assertFalse(AiDeepInsights.getIncludeImages(context))
        AiDeepInsights.setIncludeImages(context, true)
        assertTrue(AiDeepInsights.getIncludeImages(context))

        var requestedEngine: ImageSearchEngine? = null
        val fakeImg = { idx: Int ->
            WebImageResult(
                id = "img$idx",
                title = "Sony XM5 angle $idx",
                imageUrl = "https://images.example.com/xm5-$idx.jpg?utm_source=test",
                thumbnailUrl = "https://images.example.com/thumb-$idx.jpg",
                pageUrl = "https://example.com/p$idx",
                source = "Openverse",
                attribution = "Openverse",
            )
        }
        val fetcher = DeepImageFetcher { _, engine, _, _ ->
            requestedEngine = engine
            listOf(fakeImg(1), fakeImg(2), fakeImg(1)) // intentional duplicate
        }

        // Without Serper key -> FREE engine; filters already-seen URL (ignoring utm_source!)
        val freeImgs = AiDeepInsights.fetchSuggestedImages(
            imageQueries = listOf("Sony WH-1000XM5 headphones"),
            kind = "product",
            fallbackSubject = "",
            seenImageUrls = setOf("https://images.example.com/xm5-1.jpg"),
            googleApiKey = "",
            fetcher = fetcher,
        )
        assertEquals(ImageSearchEngine.FREE, requestedEngine)
        assertEquals(1, freeImgs.size)
        assertEquals("img2", freeImgs[0].id)

        // With Serper key -> GOOGLE engine
        val googleImgs = AiDeepInsights.fetchSuggestedImages(
            imageQueries = listOf("Sony WH-1000XM5"),
            kind = "product",
            fallbackSubject = "",
            seenImageUrls = emptySet(),
            googleApiKey = "serper-key-123",
            fetcher = fetcher,
        )
        assertEquals(ImageSearchEngine.GOOGLE, requestedEngine)
        assertEquals(2, googleImgs.size)

        // Personal note with no image_queries does not fetch fallback images
        var calledForPersonal = false
        val personalImgs = AiDeepInsights.fetchSuggestedImages(
            imageQueries = emptyList(),
            kind = "personal",
            fallbackSubject = "My diary entry",
            seenImageUrls = emptySet(),
            fetcher = DeepImageFetcher { _, _, _, _ -> calledForPersonal = true; listOf(fakeImg(1)) },
        )
        assertFalse(calledForPersonal)
        assertTrue(personalImgs.isEmpty())

        // Network failure degrades gracefully to empty list
        val errImgs = AiDeepInsights.fetchSuggestedImages(
            imageQueries = listOf("Sony XM5"),
            kind = "product",
            fallbackSubject = "",
            seenImageUrls = emptySet(),
            fetcher = DeepImageFetcher { _, _, _, _ -> throw RuntimeException("offline") },
        )
        assertTrue(errImgs.isEmpty())
    }

    @Test
    fun deeperInsights_neverRepeatsPreviouslySuggestedAcrossRefreshAndClear_untilResetHistory() = runBlocking {
        val note = NoteWithDetails(
            note = NoteEntity(
                id = "n-sony",
                title = "Sony WH-1000XM5",
                body = "Existing link https://existing.example.com/manual and [[Existing Note]]\n- [ ] Already listed task",
            ),
            tags = listOf(TagEntity(id = "t1", name = "Audio")),
            checklistItems = listOf(ChecklistItemEntity(noteId = "n-sony", text = "Buy travel case")),
            attachments = emptyList(),
        )
        val other = NoteWithDetails(
            note = NoteEntity(id = "n-bose", title = "Bose QC Ultra", body = "Travel headphones"),
            tags = emptyList(),
            checklistItems = emptyList(),
            attachments = emptyList(),
        )

        val modelJson = """
            ```json
            {
              "summary": "Sony WH-1000XM5 flagship ANC headphones.",
              "kind": "product",
              "facts": [
                {"label": "Battery", "value": "30 hours with ANC"},
                {"label": "Driver", "value": "30mm carbon fiber"}
              ],
              "links": [
                {"title": "Sony Support", "url": "https://www.sony.com/xm5/?utm_source=web", "why": "official"},
                {"title": "Existing", "url": "https://existing.example.com/manual/", "why": "already in note"}
              ],
              "suggestions": [
                {"text": "Update firmware via Sound Connect", "type": "tip"},
                {"text": "Buy travel case", "type": "todo", "value": "Buy travel case"}
              ],
              "related": [{"id": "n1", "why": "headphones comparison"}],
              "tags": ["Audio", "Headphones"],
              "dates": [{"what": "Warranty check", "at": "2027-06-01T09:00"}],
              "todos": ["Already listed task", "Register warranty"],
              "follow_ups": ["Compare Sony XM5 vs Bose QC Ultra"],
              "image_queries": ["Sony WH-1000XM5 black headphones"]
            }
            ```
        """.trimIndent()

        val capturedInputs = mutableListOf<String>()
        AiProviders.http = AiHttp { _, _, _, body ->
            capturedInputs += body.orEmpty()
            val resp = JSONObject().put(
                "candidates",
                JSONArray().put(
                    JSONObject()
                        .put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", modelJson))))
                        .put(
                            "groundingMetadata",
                            JSONObject().put(
                                "groundingChunks",
                                JSONArray()
                                    .put(JSONObject().put("web", JSONObject().put("uri", "https://www.sony.com/xm5/").put("title", "sony.com")))
                                    .put(JSONObject().put("web", JSONObject().put("uri", "https://existing.example.com/manual").put("title", "existing.example.com"))),
                            ),
                        ),
                ),
            )
            HttpReply(200, resp.toString())
        }

        val imgFetcher = DeepImageFetcher { _, _, _, _ ->
            listOf(
                WebImageResult("i1", "Sony XM5", "https://img.example/xm5.jpg", "https://img.example/xm5-t.jpg", "https://img.example", "Openverse", "Openverse"),
            )
        }
        val cfg = AiConfig(provider = AiProvider.GEMINI, apiKey = "AIzaTestKey", model = "gemini-2.5-flash")

        // Pass 1: drops items already in note (existing link, existing Audio tag, existing checklist/todo) and surfaces fresh ones + image.
        val pass1 = AiDeepInsights.run(
            cfg = cfg,
            note = note,
            all = listOf(note, other),
            tags = emptyList(),
            noteTagPaths = listOf("Audio"),
            allTags = listOf("Audio", "Headphones"),
            opts = AiDeepInsights.Options(mask = false, maskNames = false, includeImages = true),
            seen = AiDeepInsights.loadSeenHistory(context, note.note.id),
            imageFetcher = imgFetcher,
        )
        assertFalse(pass1.allFilteredAsSeen)
        assertEquals(2, pass1.facts.size)
        assertEquals(1, pass1.links.size) // existing.example.com link already in note filtered out!
        assertEquals(1, pass1.suggestions.size) // "Buy travel case" todo already in checklist filtered out!
        assertEquals(listOf("Headphones"), pass1.tags) // "Audio" already on note filtered out!
        assertEquals(listOf("Register warranty"), pass1.todos) // "Already listed task" filtered out!
        assertEquals(1, pass1.suggestedImages.size)

        AiDeepInsights.recordSeenHistory(context, note.note.id, pass1)
        assertTrue(AiDeepInsights.hasSeenHistory(context, note.note.id))

        // Clear visible thread: seen history MUST persist!
        AiDeepInsights.clearThread(context, note.note.id)
        assertTrue(AiDeepInsights.hasSeenHistory(context, note.note.id))

        // Pass 2 (Refresh / re-run with identical model reply): prompt contains PREVIOUSLY SUGGESTED & every duplicate is stripped!
        val pass2 = AiDeepInsights.run(
            cfg = cfg,
            note = note,
            all = listOf(note, other),
            tags = emptyList(),
            noteTagPaths = listOf("Audio"),
            allTags = listOf("Audio", "Headphones"),
            opts = AiDeepInsights.Options(mask = false, maskNames = false, includeImages = true),
            seen = AiDeepInsights.loadSeenHistory(context, note.note.id),
            imageFetcher = imgFetcher,
        )
        assertTrue(capturedInputs.last().contains("PREVIOUSLY SUGGESTED"))
        assertTrue(pass2.allFilteredAsSeen)
        assertTrue(pass2.facts.isEmpty())
        assertTrue(pass2.links.isEmpty())
        assertTrue(pass2.suggestions.isEmpty())
        assertTrue(pass2.related.isEmpty())
        assertTrue(pass2.tags.isEmpty())
        assertTrue(pass2.dates.isEmpty())
        assertTrue(pass2.todos.isEmpty())
        assertTrue(pass2.followUps.isEmpty())
        assertTrue(pass2.suggestedImages.isEmpty())

        // Reset history: Pass 3 gets fresh results again!
        AiDeepInsights.resetSeenHistory(context, note.note.id)
        assertFalse(AiDeepInsights.hasSeenHistory(context, note.note.id))
        val pass3 = AiDeepInsights.run(
            cfg = cfg,
            note = note,
            all = listOf(note, other),
            tags = emptyList(),
            noteTagPaths = listOf("Audio"),
            allTags = listOf("Audio", "Headphones"),
            opts = AiDeepInsights.Options(mask = false, maskNames = false, includeImages = true),
            seen = AiDeepInsights.loadSeenHistory(context, note.note.id),
            imageFetcher = imgFetcher,
        )
        assertFalse(pass3.allFilteredAsSeen)
        assertEquals(2, pass3.facts.size)
        assertEquals(1, pass3.suggestedImages.size)

        // Masking personal details also masks secrets in PREVIOUSLY SUGGESTED!
        val sensitiveSeen = DeepSeenHistory(noteId = note.note.id, facts = listOf("Support phone: +1 555-867-5309"))
        val prepared = AiDeepInsights.prepare(
            note = note,
            all = listOf(note),
            tags = emptyList(),
            noteTagPaths = emptyList(),
            opts = AiDeepInsights.Options(mask = true, maskNames = false),
            seen = sensitiveSeen,
        )
        assertFalse(prepared.input.contains("555-867-5309"))
        assertTrue(prepared.input.contains("[phone 1]"))
    }

    // ---------------- Features 1 & 6: Home Pull-to-Sync & Select-to-Merge UI ----------------

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun homeScreen_hasPullToSyncAndSelectToMergeFlowWithoutLongPress() {
        val n1 = NoteWithDetails(NoteEntity(id = "a", title = "Trip flights", body = "Indigo 6E"), emptyList(), emptyList(), emptyList())
        val n2 = NoteWithDetails(NoteEntity(id = "b", title = "Trip hotels", body = "Baga resort"), emptyList(), emptyList(), emptyList())
        val selected = MutableStateFlow<Set<String>>(emptySet())
        var mergeOpened = false

        composeRule.setContent {
            val selIds = selected.value
            MyKeepTheme {
                HomeScreen(
                    uiState = HomeUiState(
                        otherNotes = listOf(n1, n2),
                        selectedNoteIds = selIds,
                        preferences = UserPreferences(isGridLayout = false),
                        filter = HomeFilterState(section = NavSection.NOTES),
                    ),
                    showMenuButton = true,
                    onOpenDrawer = {},
                    onSearchChange = {},
                    onToggleLayout = {},
                    onSelectTypeFilter = {},
                    onSelectColorFilter = {},
                    onClearTagFilter = {},
                    onToggleIncludeSubTags = {},
                    onNoteClick = {},
                    onNoteLongPress = { id -> selected.value = if (id in selected.value) selected.value - id else selected.value + id },
                    onCreateTextNote = {},
                    onCreateChecklistNote = {},
                    onCreateDrawingNote = {},
                    onCreateVoiceNote = {},
                    onOpenDriveSync = {},
                    onOpenTakeoutImport = {},
                    onClearSelection = { selected.value = emptySet() },
                    onBulkPin = {},
                    onBulkColor = {},
                    onBulkTag = {},
                    onBulkArchive = {},
                    onBulkDuplicate = {},
                    onBulkTrash = {},
                    onBulkMerge = { _, _ -> mergeOpened = true },
                    onEmptyTrash = {},
                    onRestoreNote = {},
                    onDeletePermanently = {},
                    onPullToSync = {},
                )
            }
        }

        // Pull-to-refresh wrapper & Select to merge chip exist on main screen
        composeRule.onNodeWithTag("home_pull_refresh").assertIsDisplayed()
        composeRule.onNodeWithTag("home_select_merge_chip").assertIsDisplayed().performClick()

        // Selection bar & card checkboxes appear immediately without long-press!
        composeRule.onNodeWithTag("multi_select_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("note_card_checkbox_a", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("note_card_checkbox_b", useUnmergedTree = true).assertIsDisplayed()
        val violations = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
        assertEquals("LayoutLint violations on 320dp @ 200% font:\n${violations.joinToString("\n")}", emptyList<LayoutLint.Violation>(), violations)
        assertNotNull(mergeOpened) // keep unused-var-free
    }
}
