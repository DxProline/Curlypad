package com.dxproline.editor.ui.editor

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import com.dxproline.editor.data.model.Document
import com.dxproline.editor.data.storage.PrintColors
import com.dxproline.editor.syntax.Languages
import com.dxproline.editor.syntax.Token
import com.dxproline.editor.syntax.TokenStyle
import com.dxproline.editor.columns.nextCell
import java.io.FileOutputStream
import java.io.IOException
import kotlin.concurrent.thread

/** One row on paper. A long line goes on in the next rows, without its number. */
internal class PrintRow(val line: Int, val start: Int, val end: Int, val first: Boolean)

/** Lines cut to [columns] characters, a tab counts up to the next stop. */
internal fun printRows(index: LineIndex, columns: Int, tabSize: Int): List<PrintRow> = buildList {
    val text = index.text
    for (line in 0 until index.lines) {
        val end = index.end(line)
        var start = index.starts[line]
        var at = start
        var column = 0
        var first = true
        while (at < end) {
            val width = if (text[at] == '\t') tabSize - column % tabSize else 1
            if (column + width > columns && at > start) {
                add(PrintRow(line, start, at, first))
                first = false
                start = at
                column = 0
                continue
            }
            column += width
            at = minOf(end, text.nextCell(at))
        }
        add(PrintRow(line, start, end, first))
    }
}

/** File > Print. The system then offers printers and also saving as PDF. Returns what to tell the user when it cannot print. */
internal fun print(context: Context, doc: Document, tabSize: Int, numbers: Boolean, colors: PrintColors): String? {
    val manager = context.getSystemService(PrintManager::class.java) ?: return "This phone cannot print."
    return try {
        manager.print(doc.name, TextPrinter(context, doc.name, doc.value.text, doc.language, tabSize, numbers, colors), null)
        null
    } catch (_: RuntimeException) {
        "Cannot start printer document."
    }
}

private class TextPrinter(
    private val context: Context, private val name: String, text: String, language: String,
    private val tabSize: Int, private val numbers: Boolean, private val colors: PrintColors,
) : PrintDocumentAdapter() {
    private val index = LineIndex(text)
    private val lexer = Languages[language].lexer
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 9f
    }
    private val cell = paint.measureText("0")
    private val height = 11f
    private val margin = if (numbers) index.lines.toString().length + 1 else 0
    private var attributes: PrintAttributes? = null
    private var rows = emptyList<PrintRow>()
    private var perPage = 1

    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
        thread {
            try {
                val probe = PrintedPdfDocument(context, new)
                val area = probe.pageContentRect
                probe.close()
                val columns = maxOf(8, (area.width() / cell).toInt() - margin)
                val next = printRows(index, columns, tabSize)
                if (cancel.isCanceled) return@thread callback.onLayoutCancelled()
                attributes = new
                rows = next
                perPage = maxOf(1, (area.height() / height).toInt())
                callback.onLayoutFinished(PrintDocumentInfo.Builder("$name.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount((rows.size + perPage - 1) / perPage).build(), old != new)
            } catch (_: RuntimeException) {
                callback.onLayoutFailed(null)
            }
        }
    }

    override fun onWrite(pages: Array<out PageRange>, target: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
        thread {
            val document = PrintedPdfDocument(context, attributes ?: return@thread callback.onWriteFailed(null))
            try {
                val highlighter = lexer?.let { Highlighter(it, index).upTo(index.lines) }
                val count = (rows.size + perPage - 1) / perPage
                val wanted = (0 until count).filter { page -> pages.any { page in it.start..it.end } }
                for (page in wanted) {
                    if (cancel.isCanceled) return@thread callback.onWriteCancelled()
                    val sheet = document.startPage(page)
                    draw(sheet, rows.subList(page * perPage, minOf(rows.size, (page + 1) * perPage)), highlighter)
                    document.finishPage(sheet)
                }
                FileOutputStream(target.fileDescriptor).use(document::writeTo)
                callback.onWriteFinished(wanted.map { PageRange(it, it) }.toTypedArray())
            } catch (_: IOException) {
                callback.onWriteFailed(null)
            } catch (_: RuntimeException) {
                callback.onWriteFailed(null)
            } finally {
                document.close()
            }
        }
    }

    private fun draw(page: PdfDocument.Page, rows: List<PrintRow>, highlighter: Highlighter?) {
        val canvas = page.canvas
        val left = page.info.contentRect.left.toFloat()
        val top = page.info.contentRect.top.toFloat()
        // Notepad++ inverts the brightness of the colors, on a white paper that means a dark page.
        val ink = if (colors == PrintColors.INVERT) Color.WHITE else Color.BLACK
        if (colors == PrintColors.INVERT) canvas.drawColor(Color.BLACK)
        var known = -1
        var tokens = emptyList<Token>()
        rows.forEachIndexed { i, row ->
            val base = top + i * height + 9f
            if (numbers && row.first) {
                plain(Color.GRAY)
                canvas.drawText((row.line + 1).toString().padStart(margin - 1), left, base, paint)
            }
            if (row.line != known) {
                known = row.line
                tokens = if (colors == PrintColors.BLACK) emptyList() else highlighter?.tokens(row.line..row.line).orEmpty()
            }
            var at = row.start
            var column = 0
            var token = 0
            while (at < row.end) {
                while (token < tokens.size && tokens[token].end <= at) token++
                val current = tokens.getOrNull(token)?.takeIf { it.start <= at }
                val end = minOf(row.end, current?.end ?: tokens.getOrNull(token)?.start ?: row.end).coerceAtLeast(at + 1)
                if (current == null) plain(ink) else styled(current.style)
                // Every character gets its own place, letters from another font have another width.
                while (at < end) {
                    val next = minOf(end, index.text.nextCell(at)).coerceAtLeast(at + 1)
                    if (index.text[at] == '\t') column += tabSize - column % tabSize
                    else {
                        val piece = index.text.substring(at, next)
                        val x = left + (margin + column) * cell
                        val paper = current?.style?.background?.let { it or Color.BLACK }
                        if (paper != null && colors == PrintColors.WYSIWYG) {
                            val front = paint.color
                            paint.color = paper
                            canvas.drawRect(x, base - 9f, x + cell, base + 2f, paint)
                            paint.color = front
                        }
                        if (piece.isNotBlank()) canvas.drawText(piece, x, base, paint)
                        column++
                    }
                    at = next
                }
            }
        }
    }

    private fun plain(color: Int) {
        paint.color = color
        paint.isFakeBoldText = false
        paint.isUnderlineText = false
        paint.textSkewX = 0f
    }

    private fun styled(style: TokenStyle) {
        plain((if (style.color == TokenStyle.PLAIN) Color.BLACK else style.color or Color.BLACK).let { if (colors == PrintColors.INVERT) Color.rgb(255 - Color.red(it), 255 - Color.green(it), 255 - Color.blue(it)) else it })
        paint.isFakeBoldText = style.bold
        paint.textSkewX = if (style.italic) -.25f else 0f
        paint.isUnderlineText = style.underline
    }
}
