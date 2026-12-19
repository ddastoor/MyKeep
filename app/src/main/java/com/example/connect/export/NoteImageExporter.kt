package com.example.connect.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.example.data.local.AttachmentType
import com.example.data.local.NoteWithDetails
import com.example.domain.ReadAloud
import com.example.ui.theme.NoteColorTint
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * "Share as image" and "Share as PDF": draws a note as a clean card (same layout as the web app's
 * noteImage.ts), 1080 px wide, then writes a PNG or an A4 PDF whose pages are slices of it.
 */
object NoteImageExporter {
    private const val WIDTH = 1080
    private const val PAD = 72
    private const val MAX_HEIGHT = 16_000
    private const val INK = 0xFF1F1B16.toInt()
    private const val MUTED = 0xFF6B645A.toInt()

    private sealed interface Block {
        val height: Int
    }

    private class TextBlock(val layout: StaticLayout, val indent: Int, val box: Boolean?, val gapBefore: Int) : Block {
        override val height: Int get() = gapBefore + layout.height
    }

    private class ImageBlock(val bitmap: Bitmap, val h: Int) : Block {
        override val height: Int get() = h + 24
    }

    private fun paint(size: Float, bold: Boolean, color: Int, strike: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.create(Typeface.SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
        isStrikeThruText = strike
    }

    private fun layout(text: String, p: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.coerceAtLeast(50))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.25f)
            .setIncludePad(false)
            .build()

    private fun decode(path: String, maxWidth: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    /** The note drawn as a card. */
    fun render(details: NoteWithDetails, tagNames: List<String> = details.tags.map { it.name }): Bitmap {
        val note = details.note
        val tint = NoteColorTint.fromKey(note.colorKey)
        val inner = WIDTH - PAD * 2
        val blocks = mutableListOf<Block>()

        details.attachments.filter { it.type == AttachmentType.IMAGE || it.type == AttachmentType.DRAWING }.take(4).forEach { a ->
            val bmp = decode(a.localPath, inner) ?: return@forEach
            val h = (inner.toFloat() * bmp.height / bmp.width.coerceAtLeast(1)).toInt().coerceAtMost(1400)
            blocks += ImageBlock(bmp, h)
        }
        if (note.title.isNotBlank()) blocks += TextBlock(layout(note.title.trim(), paint(56f, true, INK), inner), 0, null, 0)
        if (note.body.isNotBlank()) {
            for (raw in note.body.lines()) {
                val heading = Regex("^\\s{0,3}(#{1,6})\\s+(.*)$").find(raw)
                val task = Regex("^(\\s*)[-*+]\\s+\\[([ xX])]\\s+(.*)$").find(raw)
                val bullet = Regex("^(\\s*)[-*+•]\\s+(.*)$").find(raw)
                when {
                    heading != null -> blocks += TextBlock(layout(ReadAloud.speakable(heading.groupValues[2]), paint(if (heading.groupValues[1].length <= 2) 46f else 42f, true, INK), inner), 0, null, 12)
                    task != null -> {
                        val done = task.groupValues[2] != " "
                        val indent = minOf(2, task.groupValues[1].length / 2) * 40
                        blocks += TextBlock(layout(ReadAloud.speakable(task.groupValues[3]), paint(40f, false, if (done) MUTED else INK, done), inner - indent - 56), indent, done, 6)
                    }
                    bullet != null -> {
                        val indent = minOf(2, bullet.groupValues[1].length / 2) * 40 + 8
                        blocks += TextBlock(layout("• " + ReadAloud.speakable(bullet.groupValues[2]), paint(40f, false, INK), inner - indent), indent, null, 0)
                    }
                    raw.isBlank() -> blocks += TextBlock(layout(" ", paint(16f, false, INK), inner), 0, null, 0)
                    else -> blocks += TextBlock(layout(ReadAloud.speakable(raw).ifBlank { raw }, paint(40f, false, INK), inner), 0, null, 0)
                }
            }
        }
        val items = details.sortedChecklist.filter { it.text.isNotBlank() }
        items.filter { !it.isChecked }.forEach {
            val indent = it.indentLevel * 48
            blocks += TextBlock(layout(it.text, paint(40f, false, INK), inner - indent - 56), indent, false, 6)
        }
        val done = items.filter { it.isChecked }
        if (done.isNotEmpty()) {
            blocks += TextBlock(layout("${done.size} ticked item${if (done.size == 1) "" else "s"}", paint(30f, true, MUTED), inner), 0, null, 16)
            done.forEach {
                val indent = it.indentLevel * 48
                blocks += TextBlock(layout(it.text, paint(40f, false, MUTED, strike = true), inner - indent - 56), indent, true, 6)
            }
        }
        val footer = listOfNotNull(
            tagNames.takeIf { it.isNotEmpty() }?.joinToString("  ") { "#$it" },
            "MyKeep · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(note.updatedAt)),
        )
        val footerPaint = paint(30f, false, MUTED)
        val footerH = footer.size * 44 + 40

        val contentH = PAD + blocks.sumOf { it.height } + footerH + PAD
        val height = contentH.coerceIn(360, MAX_HEIGHT)
        val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(tint.lightBg.toArgb())
        canvas.drawRect(RectF(3f, 3f, WIDTH - 3f, height - 3f), Paint().apply { style = Paint.Style.STROKE; strokeWidth = 6f; color = tint.lightBorder.toArgb() })
        val limit = height - PAD - footerH
        var y = PAD
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
        for (b in blocks) {
            if (y + b.height > limit) {
                canvas.drawText("…", PAD.toFloat(), (y + 40).toFloat(), paint(40f, false, MUTED))
                break
            }
            when (b) {
                is ImageBlock -> canvas.drawBitmap(b.bitmap, null, Rect(PAD, y, PAD + inner, y + b.h), null)
                is TextBlock -> {
                    val top = y + b.gapBefore
                    var x = PAD + b.indent
                    if (b.box != null) {
                        val s = 34f
                        val firstLineH = b.layout.getLineBottom(0) - b.layout.getLineTop(0)
                        val by = top + (firstLineH - s) / 2f
                        boxPaint.color = if (b.box) MUTED else INK
                        canvas.drawRect(x + 2f, by, x + 2f + s, by + s, boxPaint)
                        if (b.box) {
                            canvas.drawLine(x + 9f, by + s / 2, x + 16f, by + s - 9f, boxPaint)
                            canvas.drawLine(x + 16f, by + s - 9f, x + s - 4f, by + 8f, boxPaint)
                        }
                        x += 56
                    }
                    canvas.save()
                    canvas.translate(x.toFloat(), top.toFloat())
                    b.layout.draw(canvas)
                    canvas.restore()
                }
            }
            y += b.height
        }
        var fy = height - PAD - footer.size * 44 + 50f
        footer.forEach { canvas.drawText(it, PAD.toFloat(), fy, footerPaint); fy += 44f }
        return bitmap
    }

    private fun exportDir(context: Context) = File(context.cacheDir, "exports").apply { mkdirs() }

    private fun fileName(details: NoteWithDetails, ext: String): String =
        (details.note.title.replace(Regex("[\\\\/:*?\"<>|]+"), " ").trim().take(60).ifBlank { "note" }) + ".$ext"

    fun writePng(context: Context, details: NoteWithDetails): File {
        val file = File(exportDir(context), fileName(details, "png"))
        val bmp = render(details)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    /** A4 pages (595 x 842 pt), each a full-width slice of the picture. */
    fun writePdf(context: Context, details: NoteWithDetails): File {
        val file = File(exportDir(context), fileName(details, "pdf"))
        val bmp = render(details)
        val pageW = 595
        val pageH = 842
        val slicePx = (WIDTH * pageH / pageW.toFloat()).toInt()
        val doc = PdfDocument()
        try {
            var top = 0
            var index = 1
            while (top < bmp.height) {
                val h = minOf(slicePx, bmp.height - top)
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, index++).create())
                val scale = pageW / WIDTH.toFloat()
                page.canvas.drawBitmap(bmp, Rect(0, top, WIDTH, top + h), RectF(0f, 0f, pageW.toFloat(), h * scale), Paint(Paint.FILTER_BITMAP_FLAG))
                doc.finishPage(page)
                top += h
            }
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return file
    }

    /** A share-sheet intent for the note as a picture or a PDF. */
    fun shareIntent(context: Context, details: NoteWithDetails, pdf: Boolean): Intent {
        val file = if (pdf) writePdf(context, details) else writePng(context, details)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = if (pdf) "application/pdf" else "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, details.note.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, if (pdf) "Share note as PDF" else "Share note as image").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
