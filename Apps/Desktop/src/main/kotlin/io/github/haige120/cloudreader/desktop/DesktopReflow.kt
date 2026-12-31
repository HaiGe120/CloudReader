package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.application.PageTurns
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.resumeReflowPosition
import io.github.haige120.cloudreader.core.reader.*
import io.github.haige120.cloudreader.ui.FindInBookState
import javafx.application.Platform
import javafx.animation.PauseTransition
import javafx.scene.input.MouseEvent
import javafx.scene.input.MouseButton
import javafx.scene.input.KeyEvent
import javafx.scene.input.KeyCode
import javafx.util.Duration
import org.w3c.dom.events.EventTarget
import java.awt.Rectangle
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.paint.Color
import javafx.scene.web.WebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import netscape.javascript.JSObject
import org.jsoup.Jsoup
import java.io.File
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.*

internal data class PublicationLink(val file: File, val chapter: Int?, val fragment: String)

/** Resolve WebKit's absolute URL only within this prepared book, never against the original. */
internal fun PreparedPublication.resolveLink(url: String): PublicationLink? = runCatching {
    val uri = URI(url)
    require(uri.scheme == "file" && uri.rawAuthority == null && uri.query == null)
    require(!uri.path.startsWith("//") && '\\' !in uri.path)
    val target = Path.of(URI(url.substringBefore('#'))).normalize()
    require(target.startsWith(root.toPath().toAbsolutePath().normalize()))
    val file = target.toFile()
    require(file.extension.lowercase() in setOf("html", "xhtml", "htm"))
    val index = chapters.indexOfFirst { it.file.absoluteFile == file }.takeIf { it >= 0 }
    PublicationLink(file, index, uri.fragment.orEmpty())
}.getOrNull()

internal fun PublicationLink.noteText(): String {
    val body = Jsoup.parse(file, "UTF-8").body()
    val target = fragment.takeIf { it.isNotBlank() }?.let(body::getElementById)
    return (target?.text()?.ifBlank { target.parent()?.text() } ?: body.text()).take(18_000)
}

/** JavaFX owns the WebView, Swing owns the reader state, and the worker only reads prepared HTML. */
internal class ReflowDesktopHost(
    private val book: BookRecord,
    private val publication: PreparedPublication,
    private val status: (String) -> Unit,
    private val position: (Double, String) -> Unit,
    private val toggle: () -> Unit,
    private val actions: ReaderActions = ReaderActions(),
    initialAppearance: ReadingAppearance = ReadingAppearance(),
) : DesktopReaderHost {
    private val panel = JFXPanel().apply {
        background = java.awt.Color.decode(initialAppearance.paperColor())
        isOpaque = true
    }
    override val component: JComponent get() = panel
    private var web: WebView? = null
    private val portable = resumeReflowPosition(book.progress, publication.chapters.size)
    private val edition = desktopBookEdition(book.sourcePath.toFile()).token
    private val savedPlace = ReadingPlace.decode(book.localLocation, edition, book.progress)
        ?.takeIf { it.section in publication.chapters.indices }
    private val local = book.localLocation?.split(':')?.takeIf { it.first() == "reflow" }
    @Volatile var chapterIndex = savedPlace?.section ?: local?.getOrNull(1)?.toIntOrNull()?.takeIf { it in publication.chapters.indices } ?: portable.first
        private set
    private var fraction = local?.getOrNull(2)?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: portable.second
    private var sourceAnchor = savedPlace?.offset ?: if (book.format == BookFormat.TXT)
        book.localLocation?.removePrefix("txt:")?.toIntOrNull()
            ?: book.textOffset.takeIf { it > 0 && book.localLocation == null }
        else local?.getOrNull(3)?.toIntOrNull()
    // WebKit may first lay out the chapter at the JFXPanel's provisional size. An
    // anchor captured in that viewport can move a newly requested fraction on resize.
    private var initialFraction = fraction.takeIf { sourceAnchor == null && local == null && it > 0.0 }
    private var pendingFragment: String? = null
    private var relativeHeight = savedPlace?.y ?: 0.0
    private var markLength = 0
    private var navigationPending = false
    private var recordedLocation = book.localLocation
    private var exactSeek: Double? = null
    @Volatile private var point = ReadingPoint(book.progress, savedPlace)

    override val find = FindInBookState(BookSearchIndex.prepared(publication), { point },
        visit = { hit -> jumpTo(hit.place, hit.length, null) },
        restore = { origin -> jumpTo(origin.place, 0, origin.progress) },
        clear = {
            Platform.runLater {
                markLength = 0
                if (loaded && !closed.get()) web?.engine?.executeScript("reader.clearMatch()")
            }
        },
    )

    private fun jumpTo(place: ReadingPlace?, length: Int, progress: Double?) = Platform.runLater {
        val (index, fraction) = resumeReflowPosition(progress ?: 0.0, publication.chapters.size)
        navigate(place?.section ?: index, fraction, place = place, length = length, exact = progress)
    }
    @Volatile private var currentAppearance = initialAppearance
    private var loaded = false
    private val closed = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "CloudReader excerpts").apply { isDaemon = true } }
    private val excerptScope = CoroutineScope(SupervisorJob() + worker.asCoroutineDispatcher())
    val bridge = Bridge()
    private var selecting = false
    private var pendingTap: PauseTransition? = null
    init {
        Platform.setImplicitExit(false)
        Platform.runLater {
            if (closed.get()) return@runLater
            val view = WebView().apply {
                pageFill = Color.web(currentAppearance.paperColor())
                opacity = 0.0
            }
            web = view
            view.engine.setCreatePopupHandler { null }
            view.engine.setConfirmHandler { false }
            view.isContextMenuEnabled = false
            view.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
                if (event.code == KeyCode.F && (event.isControlDown || event.isMetaDown)) {
                    event.consume()
                    swing { find.open() }
                }
            }
            // A double-click selects a word even when automatic translation is disabled.
            pendingTap = PauseTransition(Duration.millis(300.0)).apply {
                setOnFinished { if (highlighted().isEmpty()) swing(toggle) }
            }
            view.addEventFilter(MouseEvent.MOUSE_PRESSED) { pendingTap?.stop() }
            if (actions.highlight != null) {
                view.addEventFilter(MouseEvent.MOUSE_PRESSED) { event ->
                    selecting = event.button == MouseButton.PRIMARY
                    clearHighlight()
                }
                view.addEventFilter(MouseEvent.MOUSE_RELEASED) {
                    if (selecting) {
                        selecting = false
                        Platform.runLater { reportSelection() }
                    }
                }
                view.addEventFilter(KeyEvent.KEY_PRESSED) { event ->
                    if (event.code == KeyCode.ESCAPE) clearHighlight()
                }
            }
            view.setOnContextMenuRequested { event ->
                event.consume()
                val text = highlighted()
                if (text.isNotBlank()) {
                    val x = event.x.toInt()
                    val y = event.y.toInt()
                    swing {
                        if (panel.isShowing) JPopupMenu().apply {
                            add("Copy").addActionListener { copyPassage(text) }
                            add("Ask AI").addActionListener { selection { _, nearby -> actions.ask(text, nearby) } }
                            add("Translate").addActionListener { actions.translate(text) }
                        }.show(panel, x, y)
                    }
                }
            }
            view.engine.loadWorker.stateProperty().addListener { _, _, state ->
                if (closed.get()) return@addListener
                if (state == Worker.State.FAILED) swing { actions.failed("This chapter couldn’t be opened.") }
                if (state == Worker.State.SUCCEEDED && isCurrentChapter(view.engine.location)) {
                    val window = view.engine.executeScript("window") as JSObject
                    window.setMember("nativeReader", bridge)
                    view.engine.executeScript(ReflowScript.script)
                    if (actions.highlight != null) {
                        // Listen to the prepared document directly. No translation API is exposed to book scripts.
                        val document = view.engine.document as EventTarget
                        document.addEventListener("selectionchange", {
                            if (!selecting) Platform.runLater { reportSelection() }
                        }, true)
                        document.addEventListener("scroll", { clearHighlight() }, true)
                    }
                    loaded = true
                    configure()
                    restore()
                }
            }
            view.engine.locationProperty().addListener { _, _, location ->
                if (location.isNotEmpty() && location != "about:blank" && !isCurrentChapter(location))
                    view.engine.loadWorker.cancel()
            }
            panel.scene = Scene(view, view.pageFill)
            load()
        }
    }
    private fun isCurrentChapter(url: String) =
        publication.resolveLink(url)?.file == publication.chapters[chapterIndex].file.absoluteFile
    private fun swing(block: () -> Unit) = SwingUtilities.invokeLater { if (!closed.get()) block() }
    private fun clearHighlight() {
        actions.highlight?.let { callback -> swing { callback(null) } }
    }
    private fun reportSelection() {
        val callback = actions.highlight ?: return
        if (selecting || !loaded || closed.get()) return
        val value = web?.engine?.executeScript("""
            (() => {
                const selection = window.getSelection()
                if (!selection || selection.isCollapsed || !selection.rangeCount) return null
                const rect = selection.getRangeAt(0).getBoundingClientRect()
                if (rect.bottom <= 0 || rect.right <= 0 || rect.top >= innerHeight || rect.left >= innerWidth) return null
                return [String(selection).slice(0, 121), rect.left, rect.top, rect.width, rect.height]
            })()
        """.trimIndent()) as? JSObject
        val selection = value?.let {
            fun pixel(index: Int) = (it.getSlot(index) as Number).toInt()
            DesktopHighlight(it.getSlot(0).toString(), Rectangle(pixel(1), pixel(2), pixel(3), pixel(4)))
        }
        if (selection != null) pendingTap?.stop()
        swing { callback(selection) }
    }
    private fun load() {
        clearHighlight()
        selecting = false
        pendingTap?.stop()
        loaded = false
        lastPage = false
        web?.opacity = 0.0
        web?.engine?.load(publication.chapters[chapterIndex].file.toURI().toASCIIString())
    }
    private fun restore() {
        val fragment = pendingFragment
        pendingFragment = null
        // Image-only pages have no usable text anchor, even when well past the cover.
        val anchor = sourceAnchor?.takeIf { it > 0 || fraction == 0.0 }
        web?.engine?.executeScript(when {
            fragment != null -> "reader.restoreFragment(${JsonPrimitive(fragment)})"
            anchor != null -> "reader.restoreSource($anchor,$relativeHeight,$markLength)"
            else -> "reader.restore($fraction)"
        })
    }
    private fun navigate(index: Int, target: Double, fragment: String? = null,
                         place: ReadingPlace? = null, length: Int = 0, exact: Double? = null) {
        if (closed.get() || index !in publication.chapters.indices) return
        clearHighlight()
        initialFraction = null
        val sameChapter = index == chapterIndex
        navigationPending = true
        exactSeek = exact
        sourceAnchor = place?.offset
        relativeHeight = place?.y ?: 0.0
        markLength = length
        fraction = target
        pendingFragment = fragment?.takeIf { it.isNotEmpty() }
        chapterIndex = index
        if (sameChapter && loaded) restore() else load()
    }
    fun openChapter(index: Int) = Platform.runLater { navigate(index, 0.0) }
    override fun seek(progress: Double) {
        val (index, target) = resumeReflowPosition(progress, publication.chapters.size)
        find.dismiss()
        Platform.runLater { navigate(index, target, exact = progress) }
    }
    private fun configure() {
        clearHighlight()
        val p = currentAppearance.validated()
        val bg = p.paperColor()
        val fg = p.inkColor()
        panel.scene?.fill = Color.web(bg)
        web?.pageFill = Color.web(bg)
        // JavaFX paints the WebKit scrollbar separately from the document.
        web?.style = "-fx-base: $bg; -fx-background: $bg; -fx-text-base-color: $fg;"
        val font = when (p.family) { "Mono" -> "monospace"; "Sans" -> "sans-serif"; else -> "serif" }
        web?.engine?.executeScript("reader.configure(${p.fontSize},'$font','$bg','$fg','${p.layout.name}')")
    }
    override fun next() = Platform.runLater { if (loaded) web?.engine?.executeScript("reader.turn(1)") }
    override fun previous() = Platform.runLater { if (loaded) web?.engine?.executeScript("reader.turn(-1)") }
    override fun appearance(value: ReadingAppearance) {
        if (value != currentAppearance) {
            currentAppearance = value
            panel.background = java.awt.Color.decode(value.paperColor())
            Platform.runLater { if (loaded) configure() }
        }
    }
    private fun highlighted() = web?.engine?.takeIf { loaded }
        ?.executeScript("String(getSelection()).trim().slice(0,18000)")?.toString().orEmpty()
    override fun selectedText(callback: (String) -> Unit) = Platform.runLater {
        val text = highlighted()
        swing { callback(text) }
    }
    override fun selection(callback: (String, String) -> Unit) = Platform.runLater {
        if (closed.get()) return@runLater
        val selected = highlighted()
        val nearby = web?.engine?.takeIf { loaded }?.executeScript("reader.nearby()")?.toString().orEmpty()
        val section = chapterIndex
        val atStart = fraction == 0.0
        val atEnd = fraction >= .9999 || lastPage
        excerptScope.launch {
            val context = find.index.context(section, nearby, atStart, atEnd)
            swing { callback(selected, context) }
        }
    }
    override fun close() {
        closed.set(true)
        excerptScope.cancel()
        Platform.runLater { pendingTap?.stop(); worker.shutdownNow(); web?.engine?.load(null); panel.scene = null; web = null }
    }
    private var lastPage = false
    inner class Bridge {
        fun location(value: Double, page: Int, pages: Int, anchor: Int, y: Double, moved: Boolean) {
            if (!loaded || !value.isFinite()) return
            val target = initialFraction
            initialFraction = null
            if (target != null && currentAppearance.layout == ReaderLayout.SCROLL &&
                kotlin.math.abs(value - target) > .001) {
                // Reapply once against the measured scroll extent before publishing a
                // checkpoint. A real turn or seek cancels the pending restoration.
                val part = chapterIndex
                Platform.runLater {
                    if (loaded && !closed.get() && chapterIndex == part) {
                        web?.engine?.executeScript("reader.restore($target)")
                    }
                }
                return
            }
            // The first reported location comes after CSS layout and passage restoration.
            web?.opacity = 1.0
            sourceAnchor = anchor
            relativeHeight = y.coerceIn(0.0, 1.0)
            fraction = value.coerceIn(0.0, 1.0)
            val part = chapterIndex
            val observed = spineProgress(part, fraction, publication.chapters.size)
            val changed = moved || navigationPending
            val progress = exactSeek ?: if (changed) observed else point.progress
            navigationPending = false
            exactSeek = null
            val place = ReadingPlace(part, anchor, relativeHeight)
            point = ReadingPoint(progress, place)
            val spread = currentAppearance.columns(web?.width?.toInt() ?: 0) == 2 && page < pages
            val turns = PageTurns.reflow(part, publication.chapters.size, pages, fraction)
            lastPage = if (currentAppearance.layout == ReaderLayout.SCROLL)
                pages == 1 || fraction >= 1.0 else page + (if (spread) 1 else 0) >= pages
            val caption = if (spread) "Pages $page–${page + 1} of $pages" else "Page $page of $pages"
            val locator = place.encode(edition, progress)
            val anchorChanged = locator != recordedLocation
            recordedLocation = locator
            swing {
                if (part == chapterIndex) {
                    status("${publication.chapters[part].title} · $caption")
                    // Viewport reports drive the chrome. Only deliberate navigation writes a checkpoint.
                    actions.navigation(turns)
                    position(if (changed) progress else observed, locator)
                    if (changed) actions.checkpoint(progress, locator)
                    else if (anchorChanged) actions.anchor(progress, locator)
                }
            }
        }
        fun boundary(direction: Int) {
            if (direction == -1 || direction == 1) {
                val index = chapterIndex + direction
                Platform.runLater { navigate(index, if (direction > 0) 0.0 else 1.0) }
            }
        }
        fun chapterLink(absoluteUrl: String) {
            if (closed.get()) return
            val link = publication.resolveLink(absoluteUrl) ?: return
            val destination = link.chapter
            if (destination != null) Platform.runLater { navigate(destination, 0.0, link.fragment) }
            else worker.execute {
                val text = runCatching { link.noteText() }.getOrNull()?.takeIf { it.isNotBlank() }
                swing { actions.note(text ?: "This note couldn’t be opened.") }
            }
        }
        fun tap() {
            pendingTap?.playFromStart() ?: swing(toggle)
        }
    }
}

internal fun copyPassage(text: String) {
    if (text.isNotBlank()) java.awt.Toolkit.getDefaultToolkit().systemClipboard
        .setContents(java.awt.datatransfer.StringSelection(text), null)
}
