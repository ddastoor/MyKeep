package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.capture.QrPhotoTools
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentType
import com.example.ui.components.QrPhotoDetectorBanner
import com.example.ui.theme.MyKeepTheme
import com.example.visual.LayoutLint
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class QrPhotoToolsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `describePayload formats UPI, Wi-Fi, URL, vCard, tel, mailto, and plain text cleanly`() {
        val upi = QrPhotoTools.describePayload("upi://pay?pa=pavwalla@paytm&pn=Pavwalla%20Shop&am=120")
        assertEquals(QrPhotoTools.PayloadKind.UPI, upi.kind)
        assertEquals("UPI · Pavwalla Shop", upi.title)
        assertTrue(upi.subtitle.contains("pavwalla@paytm"))
        assertTrue(upi.subtitle.contains("₹120"))
        assertTrue(QrPhotoTools.isCleanQrCaption(upi.caption))

        val wifi = QrPhotoTools.describePayload("WIFI:T:WPA;S:HomeFiber;P:secret123;;")
        assertEquals(QrPhotoTools.PayloadKind.WIFI, wifi.kind)
        assertEquals("Wi-Fi · HomeFiber", wifi.title)

        val url = QrPhotoTools.describePayload("https://www.example.com/menu?table=4")
        assertEquals(QrPhotoTools.PayloadKind.URL, url.kind)
        assertEquals("Link · example.com", url.title)

        val vcard = QrPhotoTools.describePayload("BEGIN:VCARD\nVERSION:3.0\nFN:Asha Rao\nTEL:+919876543210\nEND:VCARD")
        assertEquals(QrPhotoTools.PayloadKind.CONTACT, vcard.kind)
        assertEquals("Contact · Asha Rao", vcard.title)

        val tel = QrPhotoTools.describePayload("tel:+919876543210")
        assertEquals(QrPhotoTools.PayloadKind.PHONE, tel.kind)
        assertTrue(tel.title.contains("+919876543210"))

        val mail = QrPhotoTools.describePayload("mailto:hello@example.com")
        assertEquals(QrPhotoTools.PayloadKind.EMAIL, mail.kind)
        assertTrue(mail.title.contains("hello@example.com"))

        val plain = QrPhotoTools.describePayload("Parcel locker PIN 4821")
        assertEquals(QrPhotoTools.PayloadKind.TEXT, plain.kind)
        assertTrue(plain.title.contains("Parcel locker"))
    }

    @Test
    fun `renderCleanSquareQrBitmap and writeCleanSquareQrPng round-trip exact 1024x1024 square PNG`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val payload = "upi://pay?pa=pavwalla@paytm&pn=Pavwalla%20Bread&cu=INR"
        val tmp = File.createTempFile("mykeep-clean-qr-", ".png")
        try {
            val written = QrPhotoTools.writeCleanSquareQrPng(payload, tmp, sizePx = 1024)
            assertTrue("PNG should be created", written && tmp.exists() && tmp.length() > 500L)

            val decoded = runBlocking { QrPhotoTools.decodeQrFromFile(context, tmp) }
            assertEquals(payload, decoded)

            val bmp = QrPhotoTools.renderCleanSquareQrBitmap(payload, 512)
            assertEquals(512, bmp.width)
            assertEquals(512, bmp.height)
            assertEquals(Color.WHITE, bmp.getPixel(0, 0))
            assertEquals(Color.WHITE, bmp.getPixel(511, 511))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `decodeQrFromBitmap recovers QR code embedded inside a noisy rectangular photo`() {
        val payload = "upi://pay?pa=bakery.shop@okicici&pn=Local%20Bakery"
        val clean = QrPhotoTools.renderCleanSquareQrBitmap(payload, 280)

        // Simulate a rectangular real-world photo (900x600) with dark noisy background and QR sticker off-center
        val photo = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(photo)
        canvas.drawColor(Color.rgb(45, 36, 32))
        val paint = Paint().apply { color = Color.rgb(180, 110, 60) }
        canvas.drawRect(0f, 0f, 900f, 120f, paint)
        canvas.drawBitmap(clean, 80f, 150f, null)

        val decoded = QrPhotoTools.decodeQrFromBitmap(photo)
        assertEquals(payload, decoded)
    }

    @Test
    fun `hasMatchingCleanQr detects already-inserted reconstructed QR accurately`() {
        val payload = "upi://pay?pa=pavwalla@paytm&pn=Pavwalla"
        val rawPhoto = AttachmentEntity(
            id = "raw1",
            noteId = "n1",
            type = AttachmentType.IMAGE,
            localPath = "/tmp/raw.jpg",
            mimeType = "image/jpeg",
            caption = "",
        )
        val cleanQr = AttachmentEntity(
            id = "qr1",
            noteId = "n1",
            type = AttachmentType.IMAGE,
            localPath = "/tmp/clean.png",
            mimeType = "image/png",
            caption = "Clean QR · Pavwalla",
            transcript = payload,
        )
        assertFalse(QrPhotoTools.hasMatchingCleanQr(listOf(rawPhoto), payload))
        assertTrue(QrPhotoTools.hasMatchingCleanQr(listOf(rawPhoto, cleanQr), payload))
    }

    @Test
    fun `UI QrPhotoDetectorBanner auto-detects QR photo, passes LayoutLint, and inserts clean QR`() {
        val payload = "upi://pay?pa=pavwalla@paytm&pn=Pavwalla%20Shop"
        val qrFile = File.createTempFile("mykeep-photo-qr-", ".png")
        try {
            val clean = QrPhotoTools.renderCleanSquareQrBitmap(payload, 320)
            FileOutputStream(qrFile).use { clean.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val rawPhoto = AttachmentEntity(
                id = "att_photo_1",
                noteId = "note_qr_1",
                type = AttachmentType.IMAGE,
                localPath = qrFile.absolutePath,
                mimeType = "image/png",
                caption = "",
            )
            var attachments by mutableStateOf(listOf(rawPhoto))
            var insertedPayload by mutableStateOf<String?>(null)

            composeRule.setContent {
                MyKeepTheme {
                    Column(Modifier.fillMaxWidth()) {
                        QrPhotoDetectorBanner(
                            attachments = attachments,
                            manualScanRequest = 0,
                            onInsertQr = { p ->
                                insertedPayload = p
                                attachments = attachments + AttachmentEntity(
                                    id = "att_clean_qr",
                                    noteId = "note_qr_1",
                                    type = AttachmentType.IMAGE,
                                    localPath = qrFile.absolutePath,
                                    mimeType = "image/png",
                                    caption = QrPhotoTools.describePayload(p).caption,
                                    transcript = p,
                                )
                            },
                            onCopyPayload = {},
                        )
                    }
                }
            }

            composeRule.waitUntil(6_000L) {
                composeRule.onAllNodes(hasTestTag("qr_detected_card")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("qr_detected_card").assertIsDisplayed()
            composeRule.onNodeWithText("UPI · Pavwalla Shop", substring = true).assertIsDisplayed()
            composeRule.onNodeWithTag("insert_clean_qr_button").assertIsDisplayed()

            val issues = LayoutLint.check(composeRule.onRoot().fetchSemanticsNode())
            assertTrue("QrPhotoDetectorBanner LayoutLint: $issues", issues.isEmpty())

            // Tap Insert clean QR -> fires callback & automatically dismisses auto-banner once clean QR exists!
            composeRule.onNodeWithTag("insert_clean_qr_button").performClick()
            composeRule.waitForIdle()
            assertEquals(payload, insertedPayload)
            composeRule.onNodeWithTag("qr_detected_card").assertDoesNotExist()
        } finally {
            qrFile.delete()
        }
    }
}
