package io.github.haige120.cloudreader.desktop

import androidx.compose.ui.awt.ComposeWindow
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingTimer
import java.util.concurrent.atomic.AtomicLong
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.input.KeyCode
import javafx.scene.input.KeyEvent
import javafx.scene.web.WebView
import java.awt.Container
import java.awt.Window
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.accessibility.Accessible
import javax.swing.SwingUtilities
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercise the reader shortcut and Compose dialog in one isolated desktop window. */
class DesktopFindDialogTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun <T> swing(block: () -> T): T = FutureTask(block).also(SwingUtilities::invokeAndWait).get()
    private fun <T> fx(block: () -> T): T = FutureTask(block).also(Platform::runLater).get(5, TimeUnit.SECONDS)
    private fun await(label: String, ready: () -> Boolean) {
        val timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
        while (System.nanoTime() < timeout) {
            if (ready()) return
            Thread.sleep(80)
        }
        fail(label)
    }

    private fun panel(root: Container): JFXPanel? = root.components.firstNotNullOfOrNull {
        when (it) {
            is JFXPanel -> it
            is Container -> panel(it)
            else -> null
        }
    }

    private fun nodes(view: Accessible): List<javax.accessibility.AccessibleContext> {
        val context = view.accessibleContext ?: return emptyList()
        return listOf(context) + (0 until context.accessibleChildrenCount).flatMap {
            context.getAccessibleChild(it)?.let(::nodes).orEmpty()
        }
    }

    @Test fun appearanceChangesTheMountedPageAndResetPreservesItsBounds() {
        assumeTrue(System.getenv("CLOUDREADER_GUI_TESTS") == "1")
        val root = tmp.root.toPath()
        val settings = DesktopSettings(root.resolve("appearance.properties"))
        settings.save(mapOf("reader.customBackground" to "#123456"))
        val secrets = DesktopSecrets(root, settings)
        val file = Files.writeString(root.resolve("reading.txt"), "The tide comes in.\n".repeat(200))
        val book = BookRecord(newBookId(), "Tide", BookFormat.TXT, file, Instant.now())
        val clock = AtomicLong(0L)
        val elapsed = AtomicLong(12_000L)
        val timer = ReadingTimer({ elapsed.get() }, { _, ms -> elapsed.set(ms) }, now = clock::get)
        val window = swing {
            ComposeWindow().apply {
                title = "CloudReader isolated appearance check"
                setSize(830, 680)
                setContent {
                    DesktopReader(book, root.resolve("cache"), settings, secrets, false, {},
                        { _, _ -> }, { _, _ -> }, timer = timer)
                }
                isVisible = true
                toFront()
            }
        }
        try {
            await("WebKit should be mounted") { swing { panel(window) != null } }
            val host = swing { requireNotNull(panel(window)) }
            await("The first passage must be ready") { fx { (host.scene?.root as? WebView)?.opacity == 1.0 } }
            val frame = swing { host.bounds }
            fun click(label: String) {
                var names = listOf<String>()
                try {
                    await("Expected an accessible $label action on the book") {
                        swing {
                            val controls = nodes(window)
                            names = controls.flatMap { listOfNotNull(it.accessibleName, it.accessibleDescription) }
                            controls.firstOrNull {
                                (it.accessibleName == label || label in it.accessibleDescription.orEmpty().split(", ")) &&
                                    (it.accessibleAction?.accessibleActionCount ?: 0) > 0
                            }
                                ?.accessibleAction?.doAccessibleAction(0) == true
                        }
                    }
                } catch (failure: AssertionError) {
                    throw AssertionError("$label was unavailable in $names", failure)
                }
            }
            click("Show reading controls")
            click("Reading appearance")
            click("Sepia")
            click("Increase text size")
            await("A larger sepia page should be persisted") {
                settings.readerAppearance().let { it.fontSize == 21 && it.theme == "Sepia" }
            }
            await("Actual WebKit content should use sepia paper") {
                fx { (host.scene.root as WebView).engine.executeScript(
                    "getComputedStyle(document.body).backgroundColor === 'rgb(244, 236, 219)'"
                ) == true }
            }
            click("More appearance options")
            click("One page")
            await("The layout must be persisted") { settings.readerAppearance().layout == ReaderLayout.PAGE }
            click("Reset appearance")
            click("Done")
            await("Reset must restore the system theme and scrolling") {
                settings.readerAppearance().let { it.layout == ReaderLayout.SCROLL && it.fontSize == 20 && it.theme == "System" }
            }
            assertEquals("#123456", settings.readerAppearance().customBackground)
            assertEquals("The navigator should never resize", frame, swing { host.bounds })
            click("Hide reading controls")
            await("A compact progress strip should include reading time") {
                swing { nodes(window).any { "Reading time" in it.accessibleDescription.orEmpty().split(", ") } }
            }
            if (swing { window.isFocused }) {
                clock.addAndGet(5_000L)
                await("A focused book must count time") { swing { timer.elapsed(book.id.value) == 17_000L } }
            }
        } finally { swing { window.dispose() } }
        await("Closing must save active time") { elapsed.get() == 12_000L + clock.get() }
    }

    @Test fun controlFFindsTheLastLineAndBackReturnsToTheFirstPage() {
        assumeTrue(System.getenv("CLOUDREADER_GUI_TESTS") == "1")
        val root = tmp.root.toPath()
        val settings = DesktopSettings(root.resolve("isolated.properties"))
        val secrets = DesktopSecrets(root, settings)
        val input = "A river flows to the sea.\n".repeat(120) + "Snow at the furthest bend.\n"
        val file = Files.writeString(root.resolve("fixture.txt"), input)
        val book = BookRecord(newBookId(), "Water", BookFormat.TXT, file, Instant.now())
        val positions = LinkedBlockingQueue<Double>()
        val window = swing {
            ComposeWindow().apply {
                title = "CloudReader isolated find check"
                setSize(820, 640)
                setContent {
                    DesktopReader(book, root.resolve("cache"), settings, secrets, false, {},
                        { progress, _ -> positions.offer(progress) }, { _, _ -> })
                }
                isVisible = true
            }
        }
        try {
            await("The WebKit panel should be mounted") { swing { panel(window) != null } }
            val panel = swing { requireNotNull(panel(window)) }
            await("The book should render") { fx { (panel.scene?.root as? WebView)?.opacity == 1.0 } }
            fx {
                (panel.scene.root as WebView).fireEvent(KeyEvent(KeyEvent.KEY_PRESSED, "f", "f", KeyCode.F,
                    false, true, false, false))
            }
            fun controls() = Window.getWindows().filter { it.isShowing }.flatMap(::nodes)
            await("Ctrl+F must display the Find in Book dialog") {
                swing { controls().any { it.accessibleName == "Find in Book" } }
            }
            swing { controls().first { it.accessibleEditableText != null }.accessibleEditableText.setTextContents("snow") }
            await("The result list should match the last line") {
                swing { controls().any { it.accessibleName == "1 match" } }
            }
            assertTrue("Opening search must not change progress", positions.isEmpty())
            fun click(label: String) {
                await("Expected the action '$label'") {
                    swing {
                        val action = controls().firstOrNull { it.accessibleName?.contains(label) == true }
                            ?.accessibleAction
                        action != null && action.doAccessibleAction(0)
                    }
                }
            }
            click("Snow at the furthest bend")
            assertTrue("The selected match should move to the last page",
                requireNotNull(positions.poll(8, TimeUnit.SECONDS)) > .9)
            click("Back")
            assertEquals(0.0, requireNotNull(positions.poll(8, TimeUnit.SECONDS)), 0.0)
            assertEquals(true, fx { (panel.scene.root as WebView).engine.executeScript("scrollY === 0") })
        } finally { swing { window.dispose() } }
    }
}
