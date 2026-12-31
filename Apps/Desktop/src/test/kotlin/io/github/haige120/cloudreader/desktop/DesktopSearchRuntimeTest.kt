package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.PageTurns
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import io.github.haige120.cloudreader.core.reader.*
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.web.WebView
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JFrame
import javax.swing.SwingUtilities
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Test the real PDFBox and JavaFX surfaces on the Windows and Debian runners. */
class DesktopSearchRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Before fun requireDisplay() = assumeTrue(System.getenv("CLOUDREADER_GUI_TESTS") == "1")

    private fun <T> swing(block: () -> T): T = FutureTask(block).also(SwingUtilities::invokeAndWait).get()

    private fun await(label: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        fail(label)
    }

    private fun ReflowDesktopHost.script(source: String): Any? {
        val task = FutureTask { ((component as JFXPanel).scene.root as WebView).engine.executeScript(source) }
        Platform.runLater(task)
        return task.get(5, TimeUnit.SECONDS)
    }

    @Test fun exactOccurrenceSurvivesFontLayoutResizeReopenAndBack() {
        val file = tmp.newFile("prepared.html")
        file.writeText("<html><head></head><body>" + (1..90).joinToString("") {
            "<p>One quiet <b>river</b> through the hills. " + "A line to rewrap with changing type. ".repeat(4) + "</p>"
        } + "</body></html>")
        val edition = desktopBookEdition(file).token
        val publication = PreparedPublication(tmp.root, listOf(PublicationChapter("Water", file)))
        val original = BookRecord(newBookId(), "River", BookFormat.EPUB, file.toPath(), Instant.now(), progress = .125)
        val reports = AtomicInteger()
        val saved = LinkedBlockingQueue<Pair<Double, String>>()
        val actions = ReaderActions(checkpoint = { value, location -> saved.offer(value to location) })
        lateinit var window: JFrame
        lateinit var host: ReflowDesktopHost
        fun open(book: BookRecord, width: Int) {
            reports.set(0)
            swing {
                window = JFrame("CloudReader isolated occurrence check")
                host = ReflowDesktopHost(book, publication, {}, { _, _ -> reports.incrementAndGet() }, {}, actions,
                    ReadingAppearance(fontSize = 18, layout = ReaderLayout.PAGE))
                window.add(host.component)
                window.setSize(width, 570)
                window.isVisible = true
            }
            await("WebKit must render the initial passage") { reports.get() > 0 }
        }
        fun close() = swing { host.close(); window.dispose() }
        open(original, 390)
        try {
            val found = runBlocking { host.find.index.search("quiet river") }
            assertEquals(90, found.matches.size)
            val hit = found.matches[57]
            fun isVisible(): Boolean = host.script("""
                (() => {
                    const r = cloudPassage.range(${hit.place.offset},${hit.length});
                    if (!r || r.toString() !== 'quiet river') return false;
                    const b=r.getClientRects()[0];
                    return b.left < innerWidth && b.right > 0 && b.top < innerHeight && b.bottom > 0;
                })()
            """.trimIndent()) == true
            assertTrue("Initial pagination must leave the revision untouched", saved.isEmpty())
            swing { host.find.select(57, found) }
            val (value, location) = requireNotNull(saved.poll(10, TimeUnit.SECONDS))
            assertEquals(hit.place, ReadingPlace.decode(location, edition, value))
            assertTrue(value > .4)
            await("Occurrence 58 must be inside the WebKit viewport", ::isVisible)
            for (mode in listOf(ReaderLayout.SPREAD, ReaderLayout.SCROLL)) {
                val count = reports.get()
                swing {
                    window.setSize(860, 620)
                    host.appearance(ReadingAppearance(fontSize = 30, layout = mode))
                }
                await("WebKit must report the new $mode layout") { reports.get() > count }
                val viewport = host.script("""JSON.stringify({x:scrollX,y:scrollY,w:innerWidth,h:innerHeight,
                    rect:cloudPassage.range(${hit.place.offset},${hit.length}).getBoundingClientRect(),
                    size:document.scrollingElement.scrollHeight,style:getComputedStyle(document.body).columnWidth})""")
                assertTrue("Reflow must preserve occurrence 58 in $mode: $viewport", isVisible())
                assertTrue("Reflow must not change the portable position", saved.isEmpty())
            }
            val excerpt = LinkedBlockingQueue<Pair<String, String>>()
            host.script("""
                const selection = getSelection();
                selection.removeAllRanges();
                selection.addRange(cloudPassage.range(${hit.place.offset},${hit.length}));
            """.trimIndent())
            swing { host.selection { text, nearby -> excerpt.offer(text to nearby) } }
            val (selected, context) = requireNotNull(excerpt.poll(5, TimeUnit.SECONDS))
            assertEquals("quiet river", selected)
            assertTrue(context.contains("One quiet river through the hills."))
            assertTrue(context.length <= 18_000)
            host.script("getSelection().removeAllRanges()")
            val more = runBlocking { host.find.index.search("the hills") }
            swing { host.find.select(70, more) }
            assertNotNull(saved.poll(10, TimeUnit.SECONDS))
            swing { host.find.back() }
            assertEquals(original.progress, requireNotNull(saved.poll(10, TimeUnit.SECONDS)).first, 0.0)
            assertFalse(isVisible())
            swing { host.find.select(57, found) }
            val visited = requireNotNull(saved.poll(10, TimeUnit.SECONDS))
            swing { host.find.dismiss() }
            assertTrue("Closing search keeps the result in view", isVisible())
            close()
            open(original.copy(progress = visited.first, localLocation = visited.second), 348)
            await("A narrower reopen must restore the same occurrence", ::isVisible)
            assertTrue(saved.isEmpty())
            swing { host.find.select(68, found); host.seek(.21) }
            await("Explicit navigation must supersede a pending search") { saved.lastOrNull()?.first == .21 }
            assertFalse(swing { host.find.active })
        } finally { close() }
    }

    @Test fun aShortBilingualTextDoesNotOfferAPhantomNextPage() {
        val file = tmp.newFile("short.html")
        file.writeText(plainTextDocument("Water", "小河\n\nOne quiet river."))
        val publication = PreparedPublication(tmp.root, listOf(PublicationChapter("Water", file)))
        val turns = LinkedBlockingQueue<PageTurns>()
        val saved = AtomicInteger()
        val frame = swing { JFrame("CloudReader one-page check") }
        val host = swing {
            val reader = ReflowDesktopHost(BookRecord(newBookId(), "Water", BookFormat.TXT, file.toPath(), Instant.now(),
                progress = .35), publication, {}, { _, _ -> }, {},
                ReaderActions(navigation = { turns.offer(it) }, checkpoint = { _, _ -> saved.incrementAndGet() }),
                ReadingAppearance(layout = ReaderLayout.SPREAD))
            frame.add(reader.component)
            frame.setSize(875, 460)
            frame.isVisible = true
            reader
        }
        try {
            assertEquals(PageTurns(false, false), turns.poll(15, TimeUnit.SECONDS))
            assertEquals("小河\n\nOne quiet river.", host.script("document.querySelector('article').textContent"))
            assertEquals(0, saved.get())
        } finally { swing { host.close(); frame.dispose() } }
    }

    @Test fun oddFinalSpreadIsVisibleAndHasNoPhantomPage() {
        val file = tmp.newFile("spread.html")
        file.writeText("<html><head></head><body>" + (1..5).joinToString("") {
            """<div id="p$it" style="height:70vh;break-inside:avoid">Page $it</div>"""
        } + "</body></html>")
        val publication = PreparedPublication(tmp.root, listOf(PublicationChapter("Odd", file)))
        val status = AtomicReference("")
        val frame = swing { JFrame("CloudReader isolated spread check") }
        val host = swing {
            val reader = ReflowDesktopHost(BookRecord(newBookId(), "Odd", BookFormat.FB2, file.toPath(), Instant.now()),
                publication, { status.set(it) }, { _, _ -> }, {}, initialAppearance = ReadingAppearance(layout = ReaderLayout.SPREAD))
            frame.add(reader.component)
            frame.setSize(900, 590)
            frame.isVisible = true
            reader
        }
        try {
            await("Spread must show five physical pages") { status.get().contains("1–2 of 5") }
            swing { host.next() }
            await("The gutter must advance exactly two pages") { status.get().contains("3–4 of 5") }
            swing { host.next() }
            await("Last spread must retain the unpaired fifth page") { status.get().contains("Page 5 of 5") }
            assertEquals(true, host.script("Math.abs(document.getElementById('p5').getBoundingClientRect().left) < 3"))
        } finally { swing { host.close(); frame.dispose() } }
    }

    @Test fun pdfTextOnPageThreeAndReturnToPageOne() {
        val file = tmp.newFile("test.pdf")
        PDDocument().use { document ->
            document.documentInformation.title = "Three Leaves"
            document.documentInformation.author = "N. Snow"
            for (n in 1..3) {
                val page = PDPage()
                document.addPage(page)
                if (n == 3) PDPageContentStream(document, page).use {
                    it.beginText()
                    it.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 16f)
                    it.newLineAtOffset(72f, 700f)
                    it.showText("Found a silver key")
                    it.endText()
                }
            }
            document.save(file)
        }
        val repo = FileLibraryRepository(tmp.newFolder().toPath())
        val book = (repo.importBook(file.toPath()) as ImportResult.Imported).book
        assertEquals("N. Snow", book.author)
        assertEquals("Three Leaves", book.title)
        assertArrayEquals(file.readBytes(), Files.readAllBytes(book.sourcePath))
        val status = AtomicReference("")
        val saved = LinkedBlockingQueue<Double>()
        val frame = swing { JFrame("CloudReader isolated PDF check") }
        val host = swing {
            val reader = PdfDesktopHost(book, { status.set(it) }, { _, _ -> },
                ReaderActions(checkpoint = { value, _ -> saved.offer(value) }))
            frame.add(reader.component)
            frame.setSize(700, 610)
            frame.isVisible = true
            reader
        }
        try {
            await("The first page should open") { status.get() == "Page 1 of 3" }
            val find = swing { requireNotNull(host.find) }
            val results = runBlocking { find.index.search("silver key") }
            assertEquals("Page 3", results.matches.single().sectionTitle)
            assertTrue(saved.isEmpty())
            swing { find.select(0, results) }
            await("PDF search must reach page 3") { status.get() == "Page 3 of 3" }
            assertEquals(1.0, requireNotNull(saved.poll(5, TimeUnit.SECONDS)), 0.0)
            swing { find.back() }
            await("PDF Back must restore page 1") { status.get() == "Page 1 of 3" }
            assertEquals(0.0, requireNotNull(saved.poll(5, TimeUnit.SECONDS)), 0.0)
        } finally { swing { host.close(); frame.dispose() } }
    }
}
