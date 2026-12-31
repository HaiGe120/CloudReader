package io.github.haige120.cloudreader.desktop

import androidx.compose.ui.awt.ComposePanel
import com.sun.net.httpserver.HttpServer
import io.github.haige120.cloudreader.core.reader.ReaderTranslation
import io.github.haige120.cloudreader.core.reader.BookEdition
import io.github.haige120.cloudreader.core.reader.ReadingPlace
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.web.WebView
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.event.MouseEvent
import java.awt.Component
import java.awt.Container
import java.awt.Rectangle
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.*

class DesktopWordTranslationTest {
    @Rule @JvmField val folder = TemporaryFolder()

    @Test fun savedTargetSurvivesAndEnglishSystemsGetADifferentLanguage() {
        assertEquals("French", translationTarget("", Locale.FRANCE))
        assertEquals("Simplified Chinese", translationTarget("", Locale.US))
        assertEquals("Traditional Chinese", translationTarget("", Locale.TAIWAN))
        assertEquals("Italian", translationTarget("Italian", Locale.FRANCE))
    }

    @Test fun cardRequiresConsentAndCancelsStaleRequests() {
        val settings = DesktopSettings(folder.root.toPath().resolve("settings.properties"))
        val requests = LinkedBlockingQueue<String>()
        val first = CompletableDeferred<String>()
        val layer = swing {
            DesktopTranslationLayer(settings) { word, _ ->
                requests.offer(word)
                if (word == "first") first.await() else "second answer"
            }.apply { attach(JPanel()); setSize(220, 180) }
        }
        fun select(text: String) = swing { layer.highlight(DesktopHighlight(text, Rectangle(198, 155, 18, 14))) }
        try {
            select("disabled")
            assertNull(requests.poll(ReaderTranslation.DELAY_MS * 2, TimeUnit.MILLISECONDS))
            settings.save(mapOf(TRANSLATE_WORDS to "true"))
            select("two words")
            assertNull(requests.poll(ReaderTranslation.DELAY_MS * 2, TimeUnit.MILLISECONDS))
            select("transient")
            select("“first,”")
            assertEquals("first", requests.poll(5, TimeUnit.SECONDS))
            select("second")
            first.complete("stale answer")
            assertEquals("second", requests.poll(5, TimeUnit.SECONDS))
            eventually("Only the current word should appear") {
                swing { layer.find<JTextArea>()?.text == "second answer" }
            }
            swing {
                layer.doLayout()
                val card = layer.getComponentsInLayer(JLayeredPane.PALETTE_LAYER).single()
                assertTrue(card.isVisible)
                assertTrue(layer.bounds.contains(card.bounds))
                (card as Container).find<JButton>()!!.doClick()
                assertFalse(card.isVisible)
            }
            select("cancelled")
            swing { layer.highlight(null) }
            assertNull(requests.poll(ReaderTranslation.DELAY_MS * 2, TimeUnit.MILLISECONDS))
        } finally { swing { layer.close() } }
    }

    @Test fun composeTextSelectionShowsTranslationWithoutSendingBookOrSearch() {
        assumeTrue(System.getenv("CLOUDREADER_GUI_TESTS") == "1")
        val requests = LinkedBlockingQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { request ->
            requests.offer(request.requestBody.reader().readText())
            val payload = """{"choices":[{"message":{"content":"rivière"}}]}""".toByteArray()
            request.sendResponseHeaders(200, payload.size.toLong())
            request.responseBody.use { it.write(payload) }
        }
        server.start()
        var window: JFrame? = null
        try {
            val root = folder.root.toPath()
            val settings = DesktopSettings(root.resolve("settings.properties"))
            settings.save(mapOf(TRANSLATE_WORDS to "true", TRANSLATION_LANGUAGE to "French", "ai.webSearch" to "true",
                "ai.protocol" to "openAIChatCompletions", "ai.model" to "fixture",
                "ai.endpoint" to "http://127.0.0.1:${server.address.port}/v1/chat/completions",
                "credentials.plaintext" to "true"))
            val secrets = DesktopSecrets(root, settings)
            secrets.write(originKey(settings.profile().desktopOrigin()), "temporary-fixture")
            val file = Files.writeString(root.resolve("fixture.txt"), "river and private surrounding text\n".repeat(120))
            val book = BookRecord(newBookId(), "Private title", BookFormat.TXT, file, Instant.now(), localLocation = "txt:0")
            val positions = LinkedBlockingQueue<Pair<Double, String>>()
            val frame = swing {
                JFrame("CloudReader isolated word translation").apply {
                    add(ComposePanel().apply {
                        setContent {
                            DesktopReader(book, root.resolve("cache"), settings, secrets, false, {}, { fraction, anchor -> positions.offer(fraction to anchor) }, { _, _ -> })
                        }
                    })
                    setSize(830, 600)
                    isVisible = true
                }
            }
            window = frame
            eventually("The native WebKit panel must mount") { swing { frame.find<JFXPanel>() != null } }
            val panel = swing { frame.find<JFXPanel>()!! }
            fun script(code: String): Any? {
                val task = FutureTask { (panel.scene?.root as? WebView)?.engine?.executeScript(code) }
                Platform.runLater(task)
                return task.get(5, TimeUnit.SECONDS)
            }
            eventually("The text must be ready to select") {
                script("window.reader !== undefined && !!document.querySelector('article')") == true
            }
            fun viewport() = script("[innerWidth, innerHeight, scrollX, scrollY].join(',')")
            fun headerVisible() = swing {
                val hit = SwingUtilities.getDeepestComponentAt(frame.contentPane, frame.contentPane.width / 2, 26)
                hit != null && hit !== panel && !SwingUtilities.isDescendingFrom(hit, panel)
            }
            // Wait until JavaFX has left the default unmounted 800x600 viewport.
            eventually("The mounted WebKit viewport should match the panel") {
                val size = swing { panel.size }
                size.width > 0 && script("innerWidth === ${size.width} && innerHeight === ${size.height}") == true
            }
            assertNull("Opening and reflow must preserve the saved position", positions.poll(550, TimeUnit.MILLISECONDS))
            assertEquals(true, script("document.body.scrollHeight > innerHeight && scrollY === 0"))
            val originalWidth = script("innerWidth")
            positions.clear()
            swing { frame.setSize(690, 520) }
            eventually("A window resize should reflow the chapter") { script("innerWidth") != originalWidth }
            assertNull("Opening and reflow must preserve the saved position", positions.poll(550, TimeUnit.MILLISECONDS))
            assertEquals("Keep the generated title above the first line", true, script("scrollY === 0"))
            val initial = viewport()
            assertFalse("Books open with a clear reading surface", headerVisible())
            script("window.nativeReader.tap()")
            eventually("Controls must sit above the WebKit view") { headerVisible() }
            assertEquals("Opening controls must preserve the reading viewport", initial, viewport())
            script("""
                const range = document.createRange(), content = document.querySelector('article').firstChild
                range.setStart(content, 0); range.setEnd(content, 5)
                window.getSelection().removeAllRanges(); window.getSelection().addRange(range)
            """.trimIndent())
            val payload = requests.poll(10, TimeUnit.SECONDS)
            assertNotNull("WebKit selection should initiate a translation", payload)
            assertTrue(payload.contains("river"))
            assertTrue(payload.contains("French"))
            assertFalse(payload.contains("Private title"))
            assertFalse(payload.contains("private surrounding"))
            assertFalse(payload.contains("web_search"))
            eventually("The answer must appear in the same reader") {
                swing { frame.find<DesktopTranslationLayer>()?.find<JTextArea>()?.let { it.isShowing && it.text == "rivière" } == true }
            }
            eventually("Controls should make room for the translation") { !headerVisible() }
            assertEquals("Selecting text should preserve the reading viewport", initial, viewport())
            assertEquals("river", script("String(window.getSelection())"))
            script("window.getSelection().removeAllRanges()")
            eventually("Clearing the selection should remove the translation") {
                swing { frame.find<DesktopTranslationLayer>()?.find<JTextArea>()?.isShowing == false }
            }
            assertTrue(requests.isEmpty())
            assertTrue("Selection and translation never seek", positions.isEmpty())
            script("reader.turn(1)")
            val (progress, location) = requireNotNull(positions.poll(10, TimeUnit.SECONDS))
            assertTrue("An actual turn must still checkpoint", progress > 0)
            val place = ReadingPlace.decode(location, BookEdition.read(file.toFile()).token, progress)
            assertTrue(requireNotNull(place).offset > 0)
        } finally {
            swing { window?.dispose() }
            server.stop(0)
        }
    }

    @Test fun pdfDragReportsOneSelectionAtReleaseAndClearsOnPageTurn() {
        assumeTrue(System.getenv("CLOUDREADER_GUI_TESTS") == "1")
        val file = folder.newFile("select.pdf")
        org.apache.pdfbox.pdmodel.PDDocument().use { document ->
            val page = org.apache.pdfbox.pdmodel.PDPage()
            document.addPage(page)
            document.addPage(org.apache.pdfbox.pdmodel.PDPage())
            org.apache.pdfbox.pdmodel.PDPageContentStream(document, page).use {
                it.beginText()
                it.setFont(org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 16f)
                it.newLineAtOffset(72f, 720f)
                it.showText("Bridge")
                it.endText()
            }
            document.save(file)
        }
        val ready = java.util.concurrent.CountDownLatch(1)
        val highlights = mutableListOf<DesktopHighlight?>()
        val book = BookRecord(newBookId(), "PDF word", BookFormat.PDF, file.toPath(), Instant.now())
        val host = swing { PdfDesktopHost(book, {}, { _, _ -> ready.countDown() }, ReaderActions(highlight = { highlights.add(it) })) }
        val frame = swing { JFrame("CloudReader isolated PDF selection").apply { add(host.component); setSize(800, 900); isVisible = true } }
        try {
            assertTrue(ready.await(20, TimeUnit.SECONDS))
            swing {
                val canvas = (host.component as JScrollPane).viewport.view
                fun event(id: Int, modifiers: Int, x: Int, y: Int, button: Int) {
                    canvas.dispatchEvent(MouseEvent(canvas, id, System.currentTimeMillis(), modifiers, x, y, 1, false, button))
                }
                event(MouseEvent.MOUSE_PRESSED, MouseEvent.BUTTON1_DOWN_MASK, 70, 50, MouseEvent.BUTTON1)
                event(MouseEvent.MOUSE_DRAGGED, MouseEvent.BUTTON1_DOWN_MASK, 395, 130, MouseEvent.NOBUTTON)
                assertTrue(highlights.none { it != null })
                event(MouseEvent.MOUSE_RELEASED, 0, 395, 130, MouseEvent.BUTTON1)
                val selected = highlights.filterNotNull().single()
                assertEquals("Bridge", selected.text)
                assertTrue(host.component.visibleRect.contains(selected.bounds))
                host.next()
                assertNull(highlights.last())
            }
        } finally { swing { host.close(); frame.dispose() } }
    }

    private fun <T> swing(block: () -> T): T = FutureTask(block).also { SwingUtilities.invokeAndWait(it) }.get()

    private fun eventually(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(40)
        }
        assertTrue(message, condition())
    }

    private fun Component.descendants(): Sequence<Component> = sequence {
        yield(this@descendants)
        if (this@descendants is Container) components.forEach { yieldAll(it.descendants()) }
    }

    private inline fun <reified T> Container.find(): T? = descendants().filterIsInstance<T>().firstOrNull()
}
