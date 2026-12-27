package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import io.github.haige120.cloudreader.core.reader.PreparedPublication
import io.github.haige120.cloudreader.core.reader.PublicationChapter
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Point
import java.awt.image.BufferedImage
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.swing.JScrollPane
import javax.swing.SwingUtilities

class DesktopReaderNavigationTest {
    @Rule @JvmField val folder = TemporaryFolder()

    @Test fun newReadersScrollButSavedLayoutsAndCustomColorsSurvive() {
        val settings = DesktopSettings(folder.root.toPath().resolve("settings.properties"))
        assertEquals(ReaderLayout.SCROLL, settings.readerAppearance().layout)
        settings.save(mapOf("reader.layout" to "obsolete"))
        assertEquals(ReaderLayout.SCROLL, settings.readerAppearance().layout)
        for (layout in ReaderLayout.entries) {
            settings.save(mapOf("reader.layout" to layout.name, "reader.theme" to "Custom",
                "reader.customBackground" to "#D3AE40", "reader.customForeground" to "#410A58"))
            val value = settings.readerAppearance().resolveSystem(true)
            assertEquals(layout, value.layout)
            assertEquals("#D3AE40", value.paperColor())
            assertEquals("#410A58", value.inkColor())
        }
    }

    @Test fun readingPaperAndInkMatchTheChosenAppearance() {
        fun colors(theme: String, dark: Boolean = false) = ReadingAppearance(theme = theme).resolveSystem(dark).let {
            it.paperColor() to it.inkColor()
        }
        assertEquals("#FFFFFF" to "#000000", colors("System"))
        assertEquals("#000000" to "#FFFFFF", colors("System", true))
        assertEquals("#FBFAF7" to "#212121", colors("Light", true))
        assertEquals("#F4ECDB" to "#403326", colors("Sepia"))
        assertEquals("#131416" to "#E0DED6", colors("Dark"))
    }

    @Test fun textTitleIsVisualOnlyAndEscapedIndependentlyFromSourceText() {
        val title = "Boats \"at sea\" & <img src=bad>"
        val source = "river <script> & shore\nnext line"
        val document = org.jsoup.Jsoup.parse(plainTextDocument(title, source))
        val article = document.select("article").single()
        assertEquals(title, article.attr("data-title"))
        assertTrue(article.children().isEmpty())
        assertEquals(source, document.body().wholeText())
    }

    @Test fun bookLinksRespectThePreparedChapterAndNoteBoundary() {
        val root = folder.newFolder("prepared book")
        val page = root.resolve("p 1.xhtml").apply { writeText("<p>Chapter</p>") }
        val note = root.resolve("notes.html").apply { writeText("""<p id="other">Other</p><p id="n-1">Footnote</p>""") }
        val book = PreparedPublication(root, listOf(PublicationChapter("Title", page)))
        val target = requireNotNull(book.resolveLink(page.toURI().toASCIIString() + "#a%20b"))
        assertEquals(0, target.chapter)
        assertEquals("a b", target.fragment)
        val link = requireNotNull(book.resolveLink(note.toURI().toASCIIString() + "#n-1"))
        assertNull(link.chapter)
        assertEquals("Footnote", link.noteText())
        assertNull(book.resolveLink(root.toURI().toString() + "%2e%2e/other.html"))
        assertNull(book.resolveLink(root.resolve("photo.jpg").toURI().toString()))
        assertNull(book.resolveLink("file://server/share/note.xhtml"))
        assertNull(book.resolveLink("https://example.invalid/a.xhtml"))
    }

    @Test fun continuousComicsScrollSeekThenAlignToFacingPages() {
        val root = folder.newFolder("comic")
        val images = List(5) { index ->
            root.resolve("page-$index.png").also {
                ImageIO.write(BufferedImage(140, 240, BufferedImage.TYPE_INT_RGB), "png", it)
            }
        }
        val record = BookRecord(newBookId(), "Comic", BookFormat.CBZ, images.first().toPath(), Instant.now(), progress = .5)
        val positions = LinkedBlockingQueue<Pair<Double, String>>()
        lateinit var host: ComicDesktopHost
        lateinit var scroll: JScrollPane
        SwingUtilities.invokeAndWait {
            host = ComicDesktopHost(record, PreparedPublication(root, images = images), {}, { p, location -> positions.offer(p to location) })
            scroll = host.component as JScrollPane
            scroll.setSize(950, 560)
            scroll.doLayout()
            host.appearance(ReadingAppearance(layout = ReaderLayout.SCROLL))
        }
        try {
            assertEquals(.5 to "comic:2", positions.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                host.zoomBy(.5)
                scroll.doLayout()
                assertEquals(scroll.height * 2, scroll.viewport.viewPosition.y)
                assertTrue(scroll.viewport.viewSize.height >= scroll.height * 5)
                scroll.viewport.viewPosition = Point(0, scroll.height * 3)
            }
            assertEquals(.75 to "comic:3", positions.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { host.appearance(ReadingAppearance(layout = ReaderLayout.SPREAD)) }
            assertEquals(.5 to "comic:2", positions.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { host.seek(1.0) }
            assertEquals(1.0 to "comic:4", positions.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { host.previous() }
            assertEquals(.5 to "comic:2", positions.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { host.seek(0.0) }
            assertEquals(.0 to "comic:0", positions.poll(10, TimeUnit.SECONDS))
        } finally { SwingUtilities.invokeAndWait { host.close() } }
    }

    @Test fun pdfContextIsBoundedToTheCurrentPageAndItsImmediateNeighbors() {
        val file = folder.newFile("context.pdf")
        PDDocument().use { doc ->
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            for (index in 1..5) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText()
                    it.setFont(font, 14f)
                    it.newLineAtOffset(50f, 560f)
                    it.showText("Segment $index")
                    it.endText()
                }
            }
            doc.save(file)
        }
        val record = BookRecord(newBookId(), "Context", BookFormat.PDF, file.toPath(), Instant.now(), localLocation = "pdf:2")
        val positions = LinkedBlockingQueue<Pair<Double, String>>()
        val context = LinkedBlockingQueue<String>()
        lateinit var host: PdfDesktopHost
        SwingUtilities.invokeAndWait {
            host = PdfDesktopHost(record, {}, { p, location -> positions.offer(p to location) })
            host.component.setSize(700, 550)
            host.component.doLayout()
            host.appearance(ReadingAppearance(layout = ReaderLayout.SCROLL))
        }
        try {
            assertEquals(.6 to "pdf:2", positions.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { host.selection { _, nearby -> context.offer(nearby) } }
            assertEquals("Segment 2\n\nSegment 3\n\nSegment 4", context.poll(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { host.seek(.2) }
            assertEquals(.2 to "pdf:0", positions.poll(10, TimeUnit.SECONDS))
        } finally { SwingUtilities.invokeAndWait { host.close() } }
    }
}
