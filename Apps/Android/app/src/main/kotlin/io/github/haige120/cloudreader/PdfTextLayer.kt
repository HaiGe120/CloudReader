package io.github.haige120.cloudreader

import android.content.Context
import android.graphics.RectF
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import io.github.haige120.cloudreader.core.reader.BookMatch
import io.github.haige120.cloudreader.core.reader.BookMetadata
import java.io.Closeable
import java.io.File
import java.io.StringWriter

/** Embedded text only. AndroidX still renders every PDF and owns the viewport. */
internal class PdfTextLayer(private val context: Context, private val file: File) : Closeable {
    private var document: PDDocument? = null
    private var closed = false

    // One document per open reader. Search and highlight work can race with each other
    // and with the view closing. PDFBox itself requires single-threaded access.
    @Synchronized
    private fun extract(page: Int, match: BookMatch? = null, boxes: MutableList<RectF>? = null): String {
        check(!closed)
        val doc = document ?: open(context, file).also { document = it }
        if (!doc.currentAccessPermission.canExtractContent()) return ""
        val writer = StringWriter()
        object : PDFTextStripper() {
            init { sortByPosition = true }
            override fun processPages(pages: PDPageTree) {
                // Avoid walking the entire page tree for every page of a large book.
                // The stripper starts at zero when bypassing its default page loop.
                startPage = 0
                processPage(pages.get(page))
            }

            override fun writeString(text: String, positions: MutableList<TextPosition>) {
                if (match != null && boxes != null) {
                    var offset = writer.buffer.length
                    for (glyph in positions) {
                        if (offset >= match.place.offset + match.length) break
                        offset += glyph.unicode.length
                        if (offset <= match.place.offset) continue
                        // PDFBox reports a baseline and an estimated glyph height. Include the
                        // descender and the full capital height for a readable selection band.
                        val em = glyph.fontSizeInPt
                        val above = maxOf(glyph.height, em * .82f)
                        boxes += RectF(glyph.x, glyph.y - above, glyph.x + glyph.width, glyph.y + em * .18f)
                    }
                }
                super.writeString(text, positions)
            }
        }.writeText(doc, writer)
        return writer.toString()
    }

    fun text(page: Int): String = extract(page)

    fun bounds(match: BookMatch): List<RectF> = buildList {
        extract(match.place.section, match, this)
    }

    @Synchronized
    override fun close() {
        closed = true
        document?.close()
        document = null
    }

    companion object {
        private fun open(context: Context, file: File): PDDocument {
            PDFBoxResourceLoader.init(context.applicationContext)
            return PDDocument.load(file, MemoryUsageSetting.setupMixed(8L * 1024 * 1024).setTempDir(context.cacheDir))
        }

        fun metadata(context: Context, file: File): BookMetadata = open(context, file).use {
            val info = it.documentInformation
            BookMetadata(info.title, info.author, info.subject)
        }
    }
}
