package com.example

import com.example.capture.ClipboardOfferPolicy
import com.example.capture.ImageTextFormatter
import com.example.capture.LinkPreview
import com.example.capture.LinkPreviewParser
import com.example.capture.QuickCaptureController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCaptureLogicTest {

    @Test
    fun `parser prefers Open Graph tags and decodes entities`() {
        val html = """
            <html><head>
              <title>Fallback title</title>
              <meta property="og:title" content="Tom &amp; Jerry&#39;s &quot;Guide&quot;">
              <meta name="description" content="Plain description">
              <meta property='og:description' content='OG description'>
              <meta content="/img/cover.png" property="og:image" />
              <meta property="og:site_name" content="Example Site">
            </head></html>
        """.trimIndent()
        val preview = LinkPreviewParser.parse(html, "https://www.example.com/articles/1")
        assertEquals("Tom & Jerry's \"Guide\"", preview.title)
        assertEquals("OG description", preview.description)
        assertEquals("https://www.example.com/img/cover.png", preview.imageUrl)
        assertEquals("Example Site", preview.siteName)
    }

    @Test
    fun `parser falls back to the title tag and host`() {
        val html = "<html><head><TITLE>\n  Simple   page \n</TITLE><meta name=\"description\" content=\"Desc\"></head></html>"
        val preview = LinkPreviewParser.parse(html, "https://www.news.org/x")
        assertEquals("Simple page", preview.title)
        assertEquals("Desc", preview.description)
        assertNull(preview.imageUrl)
        assertEquals("news.org", preview.siteName)
    }

    @Test
    fun `parser ignores non-http image urls`() {
        val html = """<meta property="og:image" content="javascript:alert(1)">"""
        assertNull(LinkPreviewParser.parse(html, "https://a.com").imageUrl)
    }

    @Test
    fun `extracts the first url without trailing punctuation`() {
        assertEquals(
            "https://example.com/path?q=1",
            LinkPreviewParser.extractFirstUrl("Check this out: https://example.com/path?q=1. Thoughts?"),
        )
        assertNull(LinkPreviewParser.extractFirstUrl("no links here"))
        assertTrue(LinkPreviewParser.isBareUrl("  https://example.com/a  "))
        assertFalse(LinkPreviewParser.isBareUrl("read https://example.com/a"))
    }

    @Test
    fun `clipboard policy offers new text once and skips noise`() {
        val text = "Pick up the dry cleaning on Friday"
        val fp = ClipboardOfferPolicy.fingerprint(text)
        assertTrue(ClipboardOfferPolicy.shouldOffer(text, isSensitive = false, lastOfferedFingerprint = null, alreadySaved = false))
        assertFalse(ClipboardOfferPolicy.shouldOffer(text, isSensitive = false, lastOfferedFingerprint = fp, alreadySaved = false))
        assertFalse(ClipboardOfferPolicy.shouldOffer(text, isSensitive = true, lastOfferedFingerprint = null, alreadySaved = false))
        assertFalse(ClipboardOfferPolicy.shouldOffer(text, isSensitive = false, lastOfferedFingerprint = null, alreadySaved = true))
        assertFalse(ClipboardOfferPolicy.shouldOffer("   ", isSensitive = false, lastOfferedFingerprint = null, alreadySaved = false))
        assertFalse(ClipboardOfferPolicy.shouldOffer("ok", isSensitive = false, lastOfferedFingerprint = null, alreadySaved = false))
        assertFalse(ClipboardOfferPolicy.shouldOffer("482913", isSensitive = false, lastOfferedFingerprint = null, alreadySaved = false))
        assertFalse(
            ClipboardOfferPolicy.shouldOffer(
                "x".repeat(ClipboardOfferPolicy.MAX_LENGTH + 1),
                isSensitive = false,
                lastOfferedFingerprint = null,
                alreadySaved = false,
            )
        )
        assertEquals(fp, ClipboardOfferPolicy.fingerprint("  $text \n"))
    }

    @Test
    fun `clipboard preview is one short line`() {
        assertEquals("a b c", ClipboardOfferPolicy.preview("a\n b\tc"))
        val long = ClipboardOfferPolicy.preview("word ".repeat(30), maxChars = 20)
        assertTrue(long.length <= 20)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun `image text is cleaned and appended once under a heading`() {
        assertNull(ImageTextFormatter.clean("  \n \n"))
        assertEquals("TOTAL 12.50\n\nThank you", ImageTextFormatter.clean("  TOTAL 12.50 \n\n\n Thank you \n\n"))

        val once = ImageTextFormatter.appendTo("Lunch receipt", "TOTAL 12.50")
        assertEquals("Lunch receipt\n\nText from image:\nTOTAL 12.50", once)
        assertEquals(once, ImageTextFormatter.appendTo(once, "TOTAL 12.50"))
        assertEquals("Text from image:\nHi", ImageTextFormatter.appendTo("", "Hi"))
    }

    @Test
    fun `link body keeps shared text and adds the page description`() {
        val preview = LinkPreview(url = "https://a.com", description = "A great read")
        assertEquals("https://a.com\n\nA great read", QuickCaptureController.buildLinkBody("https://a.com", preview))
        assertEquals("A great read", QuickCaptureController.buildLinkBody("", preview))
        assertEquals("https://a.com", QuickCaptureController.buildLinkBody("https://a.com", null))
    }
}
