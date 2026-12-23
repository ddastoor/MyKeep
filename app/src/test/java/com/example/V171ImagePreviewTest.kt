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
import androidx.compose.ui.test.assertIsNotEnabled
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
import coil.Coil
import com.example.ai.AiDeepInsights
import com.example.ai.AiKeyCipher
import com.example.ai.AiKeyStore
import com.example.ai.AiProvider
import com.example.ai.DeepInsights
import com.example.ai.DeepInsightsActions
import com.example.ai.DeepInsightsSection
import com.example.ai.DeepThread
import com.example.ai.DeepTurn
import com.example.capture.WEB_IMAGE_ACCEPT
import com.example.capture.WEB_IMAGE_USER_AGENT
import com.example.capture.WebImageHttp
import com.example.capture.WebImageHttpReply
import com.example.capture.WebImageKeyStore
import com.example.capture.WebImageLoader
import com.example.capture.WebImageResult
import com.example.capture.WebImageSearch
import com.example.data.local.NoteEntity
import com.example.data.local.NoteWithDetails
import com.example.ui.components.RemoteWebImage
import com.example.ui.components.WebImagePreviewDialog
import com.example.ui.components.WebImageSearchDialog
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Exhaustive unit, Compose UI, and 320dp @ 200% font LayoutLint tests for v1.71.0:
 * - Compliant Coil User-Agent + Accept headers (fixing Wikimedia HTTP 403 -> 200)
 * - Ordered candidate URL fallback (thumbnailUrl <-> imageUrl) & unsafe URL rejection
 * - RemoteWebImage graceful "Preview unavailable" fallback instead of blank white box
 * - Full-screen WebImagePreviewDialog navigation, in-place Add -> Added state, Close, LayoutLint
 * - Deeper Insights thumbnail tap opens lightbox while corner select multi-selects
 * - Search Web Images corner preview button opens lightbox and toggles Select / Selected in place
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class V171ImagePreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var tempDir: File
    private val originalWebHttp = WebImageSearch.http

    private class PlainTestCipher : AiKeyCipher {
        override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray> = ByteArray(12) { 1 } to plain
        override fun decrypt(iv: ByteArray, data: ByteArray): ByteArray = data
        override fun reset() {}
    }

    private val sampleImages = listOf(
        WebImageResult(
            id = "wm-arvind",
            title = "Arvind (company)",
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/a/arvind-full.jpg",
            thumbnailUrl = "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-arvind.jpg",
            pageUrl = "https://en.wikipedia.org/wiki/Arvind_(company)",
            source = "Wikipedia",
            attribution = "Wikipedia",
        ),
        WebImageResult(
            id = "wm-fashion",
            title = "Fashion design",
            imageUrl = "https://upload.wikimedia.org/wikipedia/commons/f/fashion-full.jpg",
            thumbnailUrl = "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/640px-fashion.jpg",
            pageUrl = "https://en.wikipedia.org/wiki/Fashion_design",
            source = "Wikipedia",
            attribution = "Wikipedia",
        ),
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "v171_test_${UUID.randomUUID()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        WebImageSearch.http = originalWebHttp
        tempDir.deleteRecursively()
    }

    @Test
    fun webImageLoader_attachesCompliantUserAgentAndBuildsDeduplicatedCandidates() {
        val url = "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/640px-arvind.jpg"
        val req = WebImageLoader.imageRequest(context, url)
        assertEquals(url, req.data)
        assertEquals(WEB_IMAGE_USER_AGENT, req.headers["User-Agent"])
        assertEquals(WEB_IMAGE_ACCEPT, req.headers["Accept"])
        assertTrue(WEB_IMAGE_USER_AGENT.startsWith("MyKeep/"))

        // Thumbnail-first for tiles, full-res-first for full-screen preview
        val thumbOrder = WebImageLoader.candidateUrls(sampleImages[0], preferFullRes = false)
        assertEquals(
            listOf(sampleImages[0].thumbnailUrl, sampleImages[0].imageUrl),
            thumbOrder,
        )
        val fullOrder = WebImageLoader.candidateUrls(sampleImages[0], preferFullRes = true)
        assertEquals(
            listOf(sampleImages[0].imageUrl, sampleImages[0].thumbnailUrl),
            fullOrder,
        )

        // Deduplicates identical URLs and rejects unsafe schemes
        val dup = sampleImages[0].copy(thumbnailUrl = sampleImages[0].imageUrl)
        assertEquals(listOf(sampleImages[0].imageUrl), WebImageLoader.candidateUrls(dup, preferFullRes = false))

        val unsafe = sampleImages[0].copy(imageUrl = "javascript:alert(1)", thumbnailUrl = "file:///etc/passwd")
        assertTrue(WebImageLoader.candidateUrls(unsafe, preferFullRes = false).isEmpty())

        // Installing app-wide Coil loader is idempotent
        WebImageLoader.installCoilImageLoader(context)
        WebImageLoader.installCoilImageLoader(context)
        assertNotNull(Coil.imageLoader(context))
    }

    @Test
    fun remoteWebImage_showsUnavailableFallbackWhenNoValidUrls() {
        val broken = WebImageResult(
            id = "bad",
            title = "Broken preview",
            imageUrl = "javascript:void(0)",
            thumbnailUrl = "",
            pageUrl = "",
            source = "Web",
            attribution = "Web",
        )
        composeRule.setContent {
            MyKeepTheme {
                RemoteWebImage(item = broken, preferFullRes = false)
            }
        }
        composeRule.onNodeWithTag("web_image_unavailable").assertIsDisplayed()
        composeRule.onNodeWithText("Preview unavailable").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h568dp-mdpi", fontScale = 2.0f)
    fun webImagePreviewDialog_navigatesAddsInPlaceAndPassesLayoutLintAt320dp200Percent() {
        var addedIds by mutableStateOf(emptySet<String>())
        var dismissed = false
        composeRule.setContent {
            MyKeepTheme {
                WebImagePreviewDialog(
                    images = sampleImages,
                    initialIndex = 0,
                    isCompleted = { it.id in addedIds },
                    onPrimaryAction = { addedIds = addedIds + it.id },
                    onDismiss = { dismissed = true },
                )
            }
        }

        // Initial slide: Arvind (company) · 1 / 2
        composeRule.onNodeWithTag("web_image_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("web_image_preview_title").assertTextContains("Arvind (company)", substring = true)
        composeRule.onNodeWithTag("web_image_preview_counter").assertTextContains("1 / 2", substring = true)
        composeRule.onNodeWithTag("web_image_preview_source").assertIsDisplayed()
        composeRule.onNodeWithTag("web_image_preview_prev").assertIsNotEnabled()
        composeRule.onNodeWithTag("web_image_preview_next").assertIsEnabled()
        composeRule.onNodeWithTag("web_image_preview_add").assertIsEnabled().assertTextContains("Add to note", substring = true)

        // Tap Add to note -> stays open, switches in place to Added & disables
        composeRule.onNodeWithTag("web_image_preview_add").performClick()
        assertEquals(setOf("wm-arvind"), addedIds)
        composeRule.onNodeWithTag("web_image_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("web_image_preview_add").assertIsNotEnabled().assertTextContains("Added", substring = true)

        // Next -> Fashion design · 2 / 2, Add button re-enables for the second image
        composeRule.onNodeWithTag("web_image_preview_next").performClick()
        composeRule.onNodeWithTag("web_image_preview_title").assertTextContains("Fashion design", substring = true)
        composeRule.onNodeWithTag("web_image_preview_counter").assertTextContains("2 / 2", substring = true)
        composeRule.onNodeWithTag("web_image_preview_prev").assertIsEnabled()
        composeRule.onNodeWithTag("web_image_preview_next").assertIsNotEnabled()
        composeRule.onNodeWithTag("web_image_preview_add").assertIsEnabled().assertTextContains("Add to note", substring = true)

        // Prev -> back to Arvind (company), still marked Added
        composeRule.onNodeWithTag("web_image_preview_prev").performClick()
        composeRule.onNodeWithTag("web_image_preview_title").assertTextContains("Arvind (company)", substring = true)
        composeRule.onNodeWithTag("web_image_preview_add").assertIsNotEnabled().assertTextContains("Added", substring = true)

        // 0 LayoutLint violations even at 320dp @ 200% font scale!
        val violations = LayoutLint.check(composeRule.onNodeWithTag("web_image_preview_dialog").fetchSemanticsNode())
        assertEquals(
            "LayoutLint violations on WebImagePreviewDialog at 320dp @ 200%:\n${violations.joinToString("\n")}",
            emptyList<LayoutLint.Violation>(),
            violations,
        )

        // Close button dismisses lightbox
        composeRule.onNodeWithTag("web_image_preview_done").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun deepInsightsSection_tapThumbnailOpensPreviewLightboxAndCornerSelectMultiSelects() {
        val prefs = context.getSharedPreferences("v171_ai_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val keys = AiKeyStore(prefs, PlainTestCipher())
        keys.save(AiProvider.GEMINI, "gemini-flash-latest", "AIzaTestKey123456")

        val noteId = "note-tailors-${UUID.randomUUID()}"
        val note = NoteWithDetails(
            note = NoteEntity(id = noteId, title = "Basu Tailors Sion", body = "Custom denim tailoring"),
            tags = emptyList(),
            checklistItems = emptyList(),
            attachments = emptyList(),
        )
        val thread = DeepThread(
            noteId = noteId,
            updatedAt = System.currentTimeMillis(),
            turns = listOf(
                DeepTurn(
                    id = "turn-1",
                    question = null,
                    webSearch = true,
                    result = DeepInsights(
                        summary = "Custom tailoring in Mumbai specializing in denim.",
                        kind = "place",
                        suggestedImages = sampleImages,
                    ),
                ),
            ),
        )
        AiDeepInsights.saveThread(context, thread)

        val addedBatches = mutableListOf<List<WebImageResult>>()
        val actions = DeepInsightsActions(
            onOpenNote = {},
            onLinkNote = {},
            onAddTag = {},
            onSetReminder = {},
            onAddTodos = {},
            onNewChecklist = {},
            onAppendText = { _, _ -> },
            onAddImages = { list ->
                addedBatches += list
                list.size
            },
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

            composeRule.onNodeWithTag("deep_images_section").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("deep_image_thumb_0").assertIsDisplayed()
            composeRule.onNodeWithTag("deep_image_select_0").assertIsDisplayed()

            // Corner select toggles multi-select without opening lightbox
            composeRule.onNodeWithTag("deep_image_select_0").performClick()
            composeRule.onNodeWithTag("deep_image_select_1").performClick()
            composeRule.onNodeWithTag("deep_images_add_selected").assertIsDisplayed().assertTextContains("Add 2 to note")
            assertTrue(composeRule.onAllNodesWithTag("web_image_preview_dialog").fetchSemanticsNodes().isEmpty())

            // Tapping the thumbnail opens the full-screen preview lightbox
            composeRule.onNodeWithTag("deep_image_thumb_0").performClick()
            composeRule.onNodeWithTag("web_image_preview_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("web_image_preview_title").assertTextContains("Arvind (company)")

            // Adding from inside the lightbox keeps lightbox open and marks Added in place
            composeRule.onNodeWithTag("web_image_preview_add").performClick()
            composeRule.waitUntil(3_000) { addedBatches.isNotEmpty() }
            assertEquals(listOf("wm-arvind"), addedBatches.single().map { it.id })
            composeRule.onNodeWithTag("web_image_preview_add").assertIsNotEnabled().assertTextContains("Added")

            // Closing returns to Deeper Insights with tile 0 marked Added and remaining selection reduced to 1
            composeRule.onNodeWithTag("web_image_preview_close").performClick()
            composeRule.waitUntil(3_000) {
                composeRule.onAllNodesWithTag("web_image_preview_dialog").fetchSemanticsNodes().isEmpty()
            }
            composeRule.onNodeWithTag("deep_images_add_selected").assertTextContains("Add 1 to note")
        } finally {
            AiDeepInsights.clearThread(context, noteId)
        }
    }

    @Test
    fun webImageSearchDialog_previewButtonOpensLightboxAndTogglesSelection() {
        WebImageSearch.http = WebImageHttp { _, url, _, _ ->
            if (url.contains("openverse.org")) {
                val json = """
                    {
                      "page_count": 1,
                      "results": [
                        {
                          "id": "ov1",
                          "title": "Baga Beach Sunset",
                          "url": "https://images.example.com/baga-full.jpg",
                          "thumbnail": "https://images.example.com/baga-thumb.jpg",
                          "foreign_landing_url": "https://flickr.com/photos/baga",
                          "source": "flickr",
                          "width": 1024,
                          "height": 768
                        },
                        {
                          "id": "ov2",
                          "title": "Aguada Fort View",
                          "url": "https://images.example.com/aguada-full.jpg",
                          "thumbnail": "https://images.example.com/aguada-thumb.jpg",
                          "foreign_landing_url": "https://flickr.com/photos/aguada",
                          "source": "flickr",
                          "width": 1024,
                          "height": 768
                        }
                      ]
                    }
                """.trimIndent()
                WebImageHttpReply(200, json.toByteArray(), "application/json")
            } else {
                WebImageHttpReply(200, """{"query":{"pages":{}}}""".toByteArray(), "application/json")
            }
        }
        val keyStore = WebImageKeyStore(
            context.getSharedPreferences("v171_img_key_${UUID.randomUUID()}", Context.MODE_PRIVATE),
            PlainTestCipher(),
        )

        composeRule.setContent {
            MyKeepTheme {
                WebImageSearchDialog(
                    keyStore = keyStore,
                    destDir = tempDir,
                    targetLabel = "Trip",
                    onDismiss = {},
                    onAdd = {},
                )
            }
        }

        composeRule.onNodeWithTag("web_image_query").performTextInput("goa")
        composeRule.onNodeWithTag("web_image_search_btn").performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("web_image_preview_btn_0").fetchSemanticsNodes().isNotEmpty()
        }

        // Tap top-left zoom button -> opens full-screen preview lightbox with Select toggle
        composeRule.onNodeWithTag("web_image_preview_btn_0").performClick()
        composeRule.onNodeWithTag("web_image_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("web_image_preview_title").assertTextContains("Baga Beach Sunset")
        composeRule.onNodeWithTag("web_image_preview_add").assertTextContains("Select")

        // Toggle Select -> Selected in place (stays enabled so user can deselect if desired)
        composeRule.onNodeWithTag("web_image_preview_add").performClick()
        composeRule.onNodeWithTag("web_image_preview_add").assertIsEnabled().assertTextContains("Selected")

        // Close lightbox -> Search dialog still open with 1 image selected
        composeRule.onNodeWithTag("web_image_preview_done").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithTag("web_image_preview_dialog").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("web_image_submit").assertIsEnabled().assertTextContains("Add 1 to Trip")
    }
}
