package io.github.haige120.cloudreader.desktop

import androidx.compose.ui.awt.ComposeWindow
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
