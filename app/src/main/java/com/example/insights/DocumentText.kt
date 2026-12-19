package com.example.insights

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.capture.ImageTextRecognizer
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/**
 * Text of an attached document, kept with the attachment so search and Ask MyKeep can read it.
 * Plain text, Markdown, CSV, JSON and HTML are read directly; Word (.docx) from its XML; PDFs
 * page by page with on-device text recognition (Android has no PDF text API; the web uses pdf.js).
 */
object DocumentText {
    const val MAX_CHARS = 200_000
    const val MAX_PDF_PAGES = 30

    /** MIME types the file picker offers for "Attach document". */
    val PICKER_TYPES = arrayOf(
        "application/pdf", "text/plain", "text/markdown", "text/csv", "application/json", "text/html",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    )

    fun isDocument(mime: String, name: String = ""): Boolean {
        val m = mime.substringBefore(';').lowercase()
        val ext = name.substringAfterLast('.', "").lowercase()
        return m == "application/pdf" || m.startsWith("text/") || m == "application/json" ||
            m == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
            ext in setOf("pdf", "txt", "md", "csv", "json", "html", "htm", "docx")
    }

    fun extension(mime: String, name: String = ""): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isNotEmpty() && ext.length <= 5) return ext
        return when (mime.substringBefore(';').lowercase()) {
            "application/pdf" -> "pdf"
            "text/markdown" -> "md"
            "text/csv" -> "csv"
            "application/json" -> "json"
            "text/html" -> "html"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            else -> "txt"
        }
    }

    suspend fun extract(file: File, mime: String, ocr: ImageTextRecognizer?): String {
        val m = mime.substringBefore(';').lowercase()
        val text = runCatching {
            when {
                m == "application/pdf" || file.extension.equals("pdf", true) -> pdfText(file, ocr)
                m.endsWith("wordprocessingml.document") || file.extension.equals("docx", true) -> docxText(file)
                m == "text/html" || file.extension.lowercase() in setOf("html", "htm") -> htmlText(file.readText())
                else -> file.readText()
            }
        }.getOrDefault("")
        return text.replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim().take(MAX_CHARS)
    }

    /** The words in a .docx: paragraphs from word/document.xml, one per line. */
    fun docxText(file: File): String = ZipFile(file).use { zip ->
        val entry = zip.getEntry("word/document.xml") ?: return ""
        val xml = zip.getInputStream(entry).bufferedReader().readText()
        xml.replace(Regex("</w:p>"), "\n").replace(Regex("<w:tab/>"), "\t").replace(Regex("<w:br/>"), "\n")
            .replace(Regex("<[^>]+>"), "").let(::decodeEntities)
    }

    fun htmlText(html: String): String =
        decodeEntities(html.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ").replace(Regex("(?i)<(br|/p|/div|/li|/h\\d)[^>]*>"), "\n").replace(Regex("<[^>]+>"), " "))

    private fun decodeEntities(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    private suspend fun pdfText(file: File, ocr: ImageTextRecognizer?): String {
        if (ocr == null) return ""
        val out = StringBuilder()
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                for (i in 0 until minOf(pdf.pageCount, MAX_PDF_PAGES)) {
                    val page = pdf.openPage(i)
                    val scale = 2f
                    val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtMost(2400), (page.height * scale).toInt().coerceAtMost(3400), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.close()
                    val tmp = File.createTempFile("pdfpage", ".png", file.parentFile)
                    FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bmp.recycle()
                    ocr.recognize(tmp)?.let { out.append(it).append("\n\n") }
                    tmp.delete()
                    if (out.length > MAX_CHARS) break
                }
            }
        }
        return out.toString()
    }

    /** A preview of the first PDF page, or null for other documents. */
    fun pdfThumbnail(file: File, width: Int = 480): Bitmap? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                if (pdf.pageCount == 0) return null
                pdf.openPage(0).use { page ->
                    val h = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                    Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(Color.WHITE)
                        page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }.getOrNull()

    fun pageCount(file: File): Int = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
    }.getOrDefault(0)
}
