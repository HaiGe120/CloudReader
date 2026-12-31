package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.reader.*
import io.github.haige120.cloudreader.ui.FindInBookState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.awt.*
import java.awt.event.*
import java.awt.image.BufferedImage
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal class PdfDesktopHost(book: BookRecord, status: (String) -> Unit, position: (Double,String) -> Unit,
    actions: ReaderActions = ReaderActions()) : FixedDesktopHost(book, status, position, actions, PdfPages(book))

internal class ComicDesktopHost(book: BookRecord, publication: PreparedPublication, status: (String) -> Unit,
    position: (Double,String) -> Unit, actions: ReaderActions = ReaderActions()) :
    FixedDesktopHost(book, status, position, actions, ComicPages(publication))

internal data class PdfGlyph(val text: String, val bounds: Rectangle, val offset: Int = 0)
internal data class PageRaster(val image: BufferedImage, val glyphs: List<PdfGlyph> = emptyList())

/** All document access, including close, stays on the reader's serial worker. */
internal interface FixedPages : AutoCloseable {
    fun open(): Int
    fun render(index: Int, width: Int, height: Int): PageRaster
    fun context(visible: IntRange): String = ""
    fun text(index: Int): String = ""
    override fun close() {}
}

private class PdfPages(private val book: BookRecord) : FixedPages {
    private var document: PDDocument? = null
    override fun open(): Int {
        val doc = Loader.loadPDF(book.sourcePath.toFile())
        document = doc
        return doc.numberOfPages
    }
    override fun render(index: Int, width: Int, height: Int): PageRaster {
        val doc = checkNotNull(document)
        val page = doc.getPage(index)
        val bounds = page.cropBox
        val rotated = page.rotation % 180 != 0
        val w = if (rotated) bounds.height else bounds.width
        val h = if (rotated) bounds.width else bounds.height
        require(w.isFinite() && h.isFinite() && w > 0 && h > 0) { "Invalid PDF page dimensions." }
        val scale = minOf(width / w, height / h, 3000f / maxOf(w, h))
        val image = PDFRenderer(doc).renderImage(index, scale)
        val glyphs = mutableListOf<PdfGlyph>()
        object : PDFTextStripper() {
            init { startPage = index + 1; endPage = index + 1; sortByPosition = true }
            override fun writeString(text: String, positions: MutableList<TextPosition>) {
                var offset = (output as java.io.StringWriter).buffer.length
                for (p in positions) {
                    glyphs += PdfGlyph(p.unicode, Rectangle((p.x * scale).roundToInt(), ((p.y - p.height) * scale).roundToInt(),
                        (p.width * scale).roundToInt().coerceAtLeast(1), (p.height * scale).roundToInt().coerceAtLeast(1)), offset)
                    offset += p.unicode.length
                }
                super.writeString(text, positions)
            }
        }.getText(doc)
        return PageRaster(image, glyphs)
    }
    override fun text(index: Int) = PDFTextStripper().apply {
        startPage = index + 1
        endPage = index + 1
        sortByPosition = true
    }.getText(checkNotNull(document))

    override fun context(visible: IntRange): String {
        val doc = document ?: return ""
        fun extract(first: Int, last: Int) = PDFTextStripper().apply {
            startPage = first + 1
            endPage = last + 1
        }.getText(doc).trim()
        return listOfNotNull(
            if (visible.first > 0) extract(visible.first - 1, visible.first - 1).takeLast(3000) else null,
            extract(visible.first, visible.last).take(11_900),
            if (visible.last < doc.numberOfPages - 1) extract(visible.last + 1, visible.last + 1).take(3000) else null,
        ).filter(String::isNotBlank).joinToString("\n\n")
    }
    override fun close() { document?.close() }
}

private class ComicPages(private val publication: PreparedPublication) : FixedPages {
    override fun open() = publication.images.size
    override fun render(index: Int, width: Int, height: Int): PageRaster {
        ImageIO.createImageInputStream(publication.images[index]).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: error("Unsupported comic image.")
            try {
                reader.input = input
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                require(w > 0 && h > 0 && w.toLong() * h <= 256_000_000L) { "Comic image exceeds the decode limit." }
                val sample = maxOf(1, ceil(maxOf(w, h) / 3072.0).toInt())
                val param = reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) }
                return PageRaster(reader.read(0, param))
            } finally { reader.dispose() }
        }
    }
}

/**
 * A continuous book is a virtual stack of viewport-sized rows. Keep only the central
 * page and its two neighbors decoded, regardless of how many pages the file has.
 * Paged reading uses the same canvas with one row and one or two columns.
 */
internal open class FixedDesktopHost(
    private val book: BookRecord,
    private val status: (String) -> Unit,
    private val position: (Double, String) -> Unit,
    private val actions: ReaderActions,
    private val pages: FixedPages,
) : DesktopReaderHost {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "CloudReader ${book.format}").apply { isDaemon = true } }
    private val documentQueue = worker.asCoroutineDispatcher()
    private var appearance = ReadingAppearance()
    private var committed = book.progress
    private var saveNext = false
    private var exactReturn: Double? = null
    private var match: BookMatch? = null
    final override var find: FindInBookState? by mutableStateOf(null)
        private set
    private var zoom = 1.0
    private var count = 0
    private var page = 0
    private var columns = 1
    private var rowHeight = 1
    private var columnWidth = 1
    private var scrolling = false
    private var layingOut = false
    private var closed = false
    private var error: String? = "Opening ${book.format}…"
    private var reported: IntRange? = null
    private val rasters = mutableMapOf<Int, Result<PageRaster>>()
    @Volatile private var wanted = emptySet<Int>()
    private val requested = mutableSetOf<Int>()
    @Volatile private var generation = 0
    private val canvas = PageCanvas()
    private val scroll = JScrollPane(canvas).apply {
        border = null
        verticalScrollBar.unitIncrement = 36
        horizontalScrollBar.unitIncrement = 36
    }
    override val component: JComponent get() = scroll
    private val pdf = book.format == BookFormat.PDF
    private val locatorPrefix = if (pdf) "pdf:" else "comic:"

    init {
        scroll.viewport.addChangeListener {
            if (pdf && !closed) actions.highlight?.invoke(null)
            if (scrolling && count > 0 && !layingOut && !closed) {
                val middle = scroll.viewport.viewPosition.y + scroll.viewport.height / 2
                val nearest = (middle / rowHeight).coerceIn(0, count - 1)
                if (nearest != page) { page = nearest; saveNext = true; updatePages() }
            }
        }
        scroll.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) = arrange()
        })
        scroll.addMouseWheelListener { event ->
            if (event.isControlDown) {
                zoomBy(if (event.wheelRotation < 0) 1.15 else 1 / 1.15)
                event.consume()
            } else if (event.isShiftDown) {
                if (event.wheelRotation > 0) next() else previous()
                event.consume()
            }
        }
        worker.execute {
            val result = runCatching { pages.open().also { require(it > 0) { "This book has no pages." } } }
            SwingUtilities.invokeLater {
                if (!closed) result.onSuccess {
                    count = it
                    if (pdf) {
                        val index = BookSearchIndex(count, { i -> "Page " + (i + 1) }) { i ->
                            withContext(documentQueue) { pages.text(i) }
                        }
                        find = FindInBookState(index, { ReadingPoint(committed, ReadingPlace(page, 0)) },
                            visit = { hit -> match = hit; jump(hit.place.section) },
                            restore = { origin ->
                                exactReturn = origin.progress
                                jump(origin.place?.section ?: fromProgress(origin.progress))
                            },
                            clear = { match = null; canvas.repaint() })
                    }
                    error = null
                    val saved = book.localLocation?.takeIf { it.startsWith(locatorPrefix) }?.removePrefix(locatorPrefix)
                        ?.toIntOrNull()?.takeIf { it in 0 until count }
                    page = saved ?: fromProgress(book.progress)
                    arrange()
                }.onFailure {
                    val message = it.message ?: "Couldn’t open this book."
                    error = message
                    status(message)
                    actions.failed(message)
                    canvas.repaint()
                }
            }
        }
    }
    private fun visible() = page..minOf(page + columns - 1, count - 1)
    private fun fromProgress(value: Double) = if (pdf) resumePdfPage(value, count) else resumeComicPage(value, count)
    private fun arrange() {
        if (closed || count == 0 || scroll.width == 0 || scroll.height == 0) return
        layingOut = true
        try {
            columns = appearance.columns(scroll.width)
            scrolling = appearance.layout == ReaderLayout.SCROLL
            page = page / columns * columns
            val width = scroll.width - if (scrolling || zoom > 1.0) scroll.verticalScrollBar.preferredSize.width else 0
            val height = scroll.height - if (zoom > 1.0) scroll.horizontalScrollBar.preferredSize.height else 0
            // Zooming out shrinks the page within its own row. A shorter row would
            // put the viewport center on the next page and change the saved location.
            columnWidth = (width * maxOf(1.0, zoom) / columns).toInt().coerceAtLeast(1)
            rowHeight = (height * maxOf(1.0, zoom)).toInt().coerceIn(1, Int.MAX_VALUE / count)
            generation++
            rasters.clear()
            requested.clear()
            canvas.clearSelection()
            canvas.preferredSize = Dimension(columnWidth * columns, if (scrolling) rowHeight * count else rowHeight)
            scroll.viewport.viewSize = canvas.preferredSize
            resetViewport()
            updatePages()
        } finally { layingOut = false }
    }
    private fun resetViewport() {
        // In one-page mode a newly opened page always starts at its top.
        scroll.viewport.viewPosition = Point(0, if (scrolling) page * rowHeight else 0)
    }
    private fun targetSize(extent: Int) = ((extent - 12) * minOf(1.0, zoom)).toInt().coerceAtLeast(1)
    private fun updatePages() {
        val visible = visible()
        val indices = if (scrolling) listOf(page, page - 1, page + 1).filter { it in 0 until count } else visible.toList()
        wanted = indices.toSet()
        rasters.keys.retainAll(wanted)
        for (index in indices) {
            if (index in rasters || !requested.add(index)) continue
            val width = targetSize(columnWidth)
            val height = targetSize(rowHeight)
            val request = generation
            worker.execute {
                if (request != generation) return@execute
                // A scrollbar drag may skip hundreds of expensive pages.
                val result = if (index in wanted) runCatching { pages.render(index, width, height) } else null
                SwingUtilities.invokeLater {
                    if (!closed && request == generation) {
                        requested.remove(index)
                        if (index in wanted) {
                            if (result == null) updatePages()
                            else {
                                rasters[index] = result
                                reportReady()
                                canvas.repaint()
                            }
                        }
                    }
                }
            }
        }
        reportReady()
        canvas.repaint()
    }
    private fun reportReady() {
        val visible = visible()
        if (visible == reported || !visible.all { rasters[it]?.isSuccess == true }) return
        reported = visible
        val caption = if (visible.first == visible.last) "Page ${page + 1} of $count" else "Pages ${page + 1}–${visible.last + 1} of $count"
        canvas.accessibleContext.accessibleName = caption
        status(caption)
        actions.navigation(PageTurns(visible.first > 0, visible.last + 1 < count))
        val progress = if (pdf) (visible.last + 1.0) / count else page.toDouble() / maxOf(1, count - 1)
        val location = "$locatorPrefix$page"
        position(progress, location)
        if (saveNext) {
            saveNext = false
            committed = exactReturn ?: progress
            exactReturn = null
            actions.checkpoint(committed, location)
        }
    }
    private fun jump(index: Int) {
        if (closed || count == 0) return
        val target = index.coerceIn(0, count - 1) / columns * columns
        if (page != target || exactReturn != null) {
            reported = null
            saveNext = true
        }
        page = target
        canvas.clearSelection()
        resetViewport()
        updatePages()
    }
    override fun next() = jump(page + columns)
    override fun previous() = jump(page - columns)
    override fun seek(progress: Double) {
        find?.dismiss()
        jump(fromProgress(progress))
    }
    override fun zoomBy(factor: Double) {
        zoom = if (factor == 0.0) 1.0 else (zoom * factor).coerceIn(.5, 4.0)
        arrange()
    }
    override fun appearance(value: ReadingAppearance) {
        if (appearance != value) {
            appearance = value.validated()
            canvas.background = Color.decode(appearance.paperColor())
            scroll.viewport.background = canvas.background
            arrange()
        }
    }
    override fun selectedText(callback: (String) -> Unit) = callback(canvas.selectedText.take(18_000))
    override fun selection(callback: (String, String) -> Unit) {
        if (closed) return
        val selected = canvas.selectedText.take(18_000)
        val visible = visible()
        worker.execute {
            val nearby = runCatching { pages.context(visible) }.getOrDefault("")
            SwingUtilities.invokeLater { if (!closed) callback(selected, nearby) }
        }
    }
    override fun close() {
        if (closed) return
        closed = true
        generation++
        worker.execute { pages.close() }
        worker.shutdown()
    }

    private inner class PageCanvas : JPanel() {
        private var start: Point? = null
        private var selected = emptyList<PdfGlyph>()
        var selectedText = ""
            private set
        init {
            isFocusable = true
            background = Color.WHITE
            fun shortcut(name: String, key: Int, modifiers: Int = 0, action: () -> Unit) {
                getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, modifiers), name)
                actionMap.put(name, object : AbstractAction(name) {
                    override fun actionPerformed(event: ActionEvent) = action()
                })
            }
            shortcut("Previous page", KeyEvent.VK_LEFT, action = ::previous)
            shortcut("Next page", KeyEvent.VK_RIGHT, action = ::next)
            shortcut("Page up", KeyEvent.VK_PAGE_UP, action = ::previous)
            shortcut("Page down", KeyEvent.VK_PAGE_DOWN, action = ::next)
            shortcut("First page", KeyEvent.VK_HOME) { jump(0) }
            shortcut("Last page", KeyEvent.VK_END) { jump(count - 1) }
            shortcut("Toggle controls", KeyEvent.VK_ESCAPE, action = actions.toggle)
            if (book.format == BookFormat.PDF) {
                cursor = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
                toolTipText = "Drag to select text, then right-click to copy, ask AI or translate."
                shortcut("Copy", KeyEvent.VK_C, InputEvent.CTRL_DOWN_MASK) { copyPassage(selectedText) }
                componentPopupMenu = JPopupMenu().apply {
                    add("Copy").addActionListener { copyPassage(selectedText) }
                    add("Ask AI").addActionListener { selection(actions.ask) }
                    add("Translate").addActionListener { actions.translate(selectedText) }
                }
            }
            val mouse = object : MouseAdapter() {
                override fun mousePressed(event: MouseEvent) {
                    if (!SwingUtilities.isLeftMouseButton(event) || event.isPopupTrigger) return
                    requestFocusInWindow()
                    clearSelection()
                    start = event.point
                }
                override fun mouseClicked(event: MouseEvent) {
                    if (SwingUtilities.isLeftMouseButton(event) && !event.isPopupTrigger) actions.toggle()
                }
                override fun mouseReleased(event: MouseEvent) {
                    if (!pdf || !SwingUtilities.isLeftMouseButton(event) || event.isPopupTrigger) return
                    start = null
                    val callback = actions.highlight ?: return
                    if (selected.isEmpty()) return
                    val anchor = selected.map { it.bounds }.reduce(Rectangle::union)
                    callback(DesktopHighlight(selectedText, SwingUtilities.convertRectangle(this@PageCanvas, anchor, scroll)))
                }
                override fun mouseDragged(event: MouseEvent) {
                    if (!pdf) return
                    val begin = start ?: return
                    val area = Rectangle(minOf(begin.x,event.x), minOf(begin.y,event.y),
                        maxOf(1,abs(event.x - begin.x)), maxOf(1,abs(event.y - begin.y)))
                    selected = rasters.toSortedMap().flatMap { (index, result) ->
                        val raster = result.getOrNull() ?: return@flatMap emptyList()
                        val origin = boundsFor(index, raster.image)
                        raster.glyphs.mapNotNull { glyph ->
                            val bounds = Rectangle(glyph.bounds).apply { translate(origin.x, origin.y) }
                            if (area.intersects(bounds)) PdfGlyph(glyph.text, bounds) else null
                        }
                    }
                    selectedText = buildString {
                        var last: Rectangle? = null
                        for (glyph in selected) {
                            last?.let { if (abs(glyph.bounds.y - it.y) > maxOf(it.height, glyph.bounds.height)) append('\n') }
                            append(glyph.text)
                            last = glyph.bounds
                        }
                    }
                    repaint()
                }
            }
            addMouseListener(mouse)
            addMouseMotionListener(mouse)
        }
        fun clearSelection() {
            start = null
            selected = emptyList()
            selectedText = ""
            actions.highlight?.invoke(null)
            repaint()
        }
        private fun boundsFor(index: Int, image: BufferedImage): Rectangle {
            val scale = if (pdf) 1.0 else minOf(targetSize(columnWidth).toDouble() / image.width, targetSize(rowHeight).toDouble() / image.height)
            val w = (image.width * scale).roundToInt().coerceAtLeast(1)
            val h = (image.height * scale).roundToInt().coerceAtLeast(1)
            val x = (width - columns * columnWidth) / 2 + (index % columns) * columnWidth + (columnWidth - w) / 2
            val y = (if (scrolling) index * rowHeight else (height - rowHeight) / 2) + (rowHeight - h) / 2
            return Rectangle(x, y, w, h)
        }
        override fun paintComponent(graphics: Graphics) {
            super.paintComponent(graphics)
            val g = graphics.create() as Graphics2D
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g.color = if (background.green < 128) Color.WHITE else Color.DARK_GRAY
                error?.let { g.drawString(it, 20, 30) }
                for ((index, result) in rasters) {
                    result.onSuccess {
                        val area = boundsFor(index, it.image)
                        g.drawImage(it.image, area.x, area.y, area.width, area.height, null)
                        val hit = match
                        if (hit != null && index == hit.place.section) {
                            g.color = Color(255, 190, 30, 125)
                            for (glyph in it.glyphs) {
                                if (glyph.offset < hit.place.offset + hit.length &&
                                    glyph.offset + glyph.text.length > hit.place.offset) {
                                    val r = glyph.bounds
                                    g.fillRect(area.x + r.x, area.y + r.y, r.width, r.height)
                                }
                            }
                        }
                    }.onFailure {
                        g.drawString(it.message ?: "Couldn’t display this page.", 20, 30 + if (scrolling) rowHeight * index else 0)
                    }
                }
                g.color = Color(75, 125, 220, 90)
                selected.forEach { g.fill(it.bounds) }
            } finally { g.dispose() }
        }
    }
}
