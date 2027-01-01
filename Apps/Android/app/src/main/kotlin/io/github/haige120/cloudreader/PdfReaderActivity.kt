package io.github.haige120.cloudreader

import android.content.Intent
import io.github.haige120.cloudreader.ui.readingPercentage
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.graphics.RectF
import android.util.SparseArray
import androidx.core.os.BundleCompat
import androidx.core.view.doOnNextLayout
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import androidx.pdf.Highlight
import androidx.pdf.PdfRect
import io.github.haige120.cloudreader.core.reader.BookMatch
import io.github.haige120.cloudreader.core.reader.BookSearchIndex
import io.github.haige120.cloudreader.core.reader.ReadingPlace
import io.github.haige120.cloudreader.core.reader.ReadingPoint
import io.github.haige120.cloudreader.ui.FindInBookState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import androidx.pdf.PdfDocument
import androidx.pdf.PdfPoint
import androidx.pdf.ExperimentalPdfApi
import androidx.pdf.selection.model.TextSelection
import androidx.pdf.selection.ContextMenuComponent
import androidx.pdf.selection.SelectionMenuComponent
import androidx.pdf.selection.Selection
import androidx.pdf.view.PdfView
import androidx.pdf.viewer.fragment.PdfViewerFragment
import io.github.haige120.cloudreader.core.application.resumePdfPage
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.data.toDomain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class PdfReaderActivity : FragmentActivity() {
    private var selectedText: String = ""
    private lateinit var book: BookRecord
    private lateinit var chrome: NativeReaderChrome
    private lateinit var contentTaps: ReaderContentTapObserver
    private var visiblePage = 0
    private var totalPages = 0
    private var appearance = EpubReaderAppearance()
    private var appearanceDialog: NativeAppearancePanel? = null
    private var appTheme: String? = null
    private var documentView: PdfView? = null
    private var wordLookup: PdfWordLookup? = null
    private var touchOnOverlay = false
    private var readerSession: ReaderSession? = null
    private var committed = 0.0
    private var fingerScrolling = false
    private var invalidated = false
    private var search: PdfBookSearch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState?.takeUnless { it.getBoolean("pdf.invalidated") })
        chrome = NativeReaderChrome(this, R.id.pdf_viewer_container)
        chrome.setTitle("PDF")
        chrome.setControlsVisible(savedInstanceState?.getBoolean(STATE_CONTROLS_VISIBLE, false) ?: false)
        contentTaps = ReaderContentTapObserver(
            this,
            canStartTap = { event ->
                documentView != null && documentView?.currentSelection == null &&
                    chrome.containsContentPoint(event.rawX, event.rawY)
            },
            canFinishTap = { !isFinishing && !isDestroyed && documentView != null && documentView?.currentSelection == null },
            onTap = { chrome.toggleControls() },
            onHorizontalSwipe = { if (appearance.layout != "scroll" && documentView?.canScrollHorizontally(it) != true) turnPage(it) },
        )
        setContentView(chrome.root)

        val id = intent.getStringExtra(EXTRA_BOOK_ID) ?: run { finish(); return }
        followRemoteMoves(id) {
            invalidated = true
            search?.cancelScroll()
        }
        lifecycleScope.launch {
            val resolved = (application as CloudReaderApp).database.libraryDao().book(id)?.toDomain()
            if (resolved == null) { finish(); return@launch }
            val prefs = (application as CloudReaderApp).preferences
            appTheme = prefs.get("app.appearance")
            appearance = EpubReaderAppearance.fromSettings(EpubReaderAppearance.SETTING_KEYS.mapNotNull { key ->
                prefs.get(key)?.let { key to it }
            }.toMap() + (EpubReaderAppearance.LAYOUT_KEY to (prefs.get(PDF_LAYOUT_KEY) ?: "scroll")))
            applyAppearance()
            chrome.setAppearanceAction {
                appearanceDialog?.dismiss()
                appearanceDialog = NativeAppearancePanel(chrome, appearance, systemDark(), pdf = true) { next, changes ->
                    appearance = next
                    applyAppearance()
                    (application as CloudReaderApp).saveReadingPreferences(changes.mapKeys { (key, _) ->
                        if (key == EpubReaderAppearance.LAYOUT_KEY) PDF_LAYOUT_KEY else key
                    })
                }
            }
            chrome.bindFavorite(application as CloudReaderApp, resolved)
            book = resolved
            if (totalPages > 0 && !invalidated) chrome.readingReady(book.id)
            committed = book.progress
            readerSession = (application as CloudReaderApp).sessions.create(book)
            onSelection(null)
            chrome.setTitle(book.title)
            if (totalPages == 0) chrome.setProgress(readingPercentage(book.progress))
            val file = (application as CloudReaderApp).library.fileFor(book)
            if (file == null) { chrome.showError("The local PDF file is missing."); return@launch }
            (application as CloudReaderApp).library.opened(book)
            if (supportFragmentManager.findFragmentByTag(PDF_TAG) == null && !supportFragmentManager.isStateSaved) {
                supportFragmentManager.commit {
                    setReorderingAllowed(true)
                    add(R.id.pdf_viewer_container, CloudPdfFragment.newInstance(Uri.fromFile(file), book.id, book.progress), PDF_TAG)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearance()
    }

    override fun onStop() {
        wordLookup?.clear()
        readerSession?.let { session -> (application as CloudReaderApp).applicationScope.launch { session.flush() } }
        super.onStop()
    }

    override fun onDestroy() {
        appearanceDialog?.dismiss()
        super.onDestroy()
    }

    private fun systemDark() = when (appTheme) {
        "dark" -> true
        "light" -> false
        else -> resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    @OptIn(ExperimentalPdfApi::class)
    private fun applyAppearance() {
        fingerScrolling = false
        val palette = appearance.palette(systemDark())
        chrome.setReadingColors(palette.background, palette.foreground, palette.muted)
        documentView?.let { viewer ->
            viewer.setBackgroundColor(palette.background)
            val columns = if (appearance.layout == "facing" && resources.configuration.screenWidthDp >= 700) 2 else 1
            if (viewer.pagesPerRow != columns) {
                viewer.pagesPerRow = columns
            }
        }
    }

    @OptIn(ExperimentalPdfApi::class)
    private fun turnPage(direction: Int) {
        val viewer = documentView ?: return
        if (totalPages > 0) showPage(viewer, visiblePage + direction * viewer.pagesPerRow)
    }

    override fun onKeyShortcut(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (::chrome.isInitialized && chrome.handleFind(event)) return true
        return super.onKeyShortcut(keyCode, event)
    }

    private fun checkpoint(page: Int, progress: Double) {
        if (invalidated) return
        committed = progress
        readerSession?.checkpoint(progress, "pdf:$page")
    }

    @OptIn(ExperimentalPdfApi::class)
    private fun showPage(view: PdfView, page: Int, exact: Double? = null) {
        if (invalidated || view !== documentView) return
        val count = view.pdfDocument?.pageCount?.takeIf { it > 0 } ?: return
        val range = pdfPageRange(page, count, view.pagesPerRow)
        fingerScrolling = false
        search?.cancelScroll()
        view.scrollToPage(range.first)
        checkpoint(range.first, exact ?: range.progress)
    }

    @OptIn(ExperimentalPdfApi::class)
    internal fun bindSearch(document: PdfDocument) {
        val view = documentView ?: return
        discardSearch()
        val controller = PdfBookSearch(lifecycleScope, view, document,
            capture = { ReadingPoint(committed, ReadingPlace(visiblePage, 0)) },
            navigate = { page, exact -> showPage(view, page, exact) })
        search = controller
        chrome.setFind(controller.find)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::contentTaps.isInitialized) {
            // Let the translation card receive its own taps without toggling controls underneath.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                fingerScrolling = false
                touchOnOverlay = WordTranslation.containsCard(this, event.rawX, event.rawY)
            }
            if (touchOnOverlay) return super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_MOVE && chrome.containsContentPoint(event.rawX, event.rawY)) {
                fingerScrolling = true
                search?.cancelScroll()
            }
            wordLookup?.observe(event, event.actionMasked == MotionEvent.ACTION_DOWN && chrome.containsContentPoint(event.rawX, event.rawY))
            contentTaps.observe(event)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pdf.invalidated", invalidated)
        if (::chrome.isInitialized) outState.putBoolean(STATE_CONTROLS_VISIBLE, chrome.controlsVisible)
        super.onSaveInstanceState(outState)
    }

    internal fun onPdfViewCreated(pdfView: PdfView) {
        documentView = pdfView
        if (needsPdfWordLookup()) lifecycleScope.launch {
            if ((application as CloudReaderApp).preferences.getBool(WordTranslation.ENABLED) && documentView === pdfView) {
                wordLookup = PdfWordLookup(this@PdfReaderActivity, pdfView)
            }
        }
        applyAppearance()
    }

    private fun discardSearch() {
        val old = search ?: return
        search = null
        old.cancelScroll()
        (application as CloudReaderApp).applicationScope.launch { old.close() }
    }

    internal fun onPdfViewDestroyed() {
        wordLookup?.clear()
        wordLookup = null
        discardSearch()
        documentView = null
        chrome.stopReading()
        totalPages = 0
        onSelection(null)
    }

    @OptIn(ExperimentalPdfApi::class)
    internal fun onSelection(value: TextSelection?) {
        runOnUiThread {
            wordLookup?.clear()
            selectedText = value?.text?.toString().orEmpty().take(18_000)
            updateTranslation(value)
            chrome.setTranslateAction(selectedText.isNotBlank()) { WordTranslation.show(this, selectedText) }
            chrome.setSelectionAction(true) {
                val document = documentView?.pdfDocument
                val controller = search
                val selection = selectedText
                val page = visiblePage
                val lastPage = if (totalPages > 0) pdfPageRange(page, totalPages, documentView?.pagesPerRow ?: 1).last else page
                lifecycleScope.launch {
                    val nearby = if (document == null || controller == null) null else kotlinx.coroutines.withContext(Dispatchers.IO) {
                        runCatching { buildString {
                            for (index in maxOf(0, page - 1)..minOf(document.pageCount - 1, lastPage + 1)) {
                                val limit = if (page == lastPage) 6000 else 4500
                                append(controller.pageText(index).take(limit)).append('\n')
                            }
                        }.take(18_000) }.getOrNull()
                    }
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_BOOK_ID, intent.getStringExtra(EXTRA_BOOK_ID))
                        .putExtra(EXTRA_SELECTED_TEXT, selection).putExtra("nearby_text", nearby))
                    finish()
                }
            }
            // Keep the passage action reachable when a selection starts during immersive reading.
            if (selectedText.isNotBlank()) chrome.setControlsVisible(true)
        }
    }

    @OptIn(ExperimentalPdfApi::class)
    private fun updateTranslation(selection: TextSelection?) {
        val viewer = documentView
        if (viewer == null || selection == null || selectedText.length !in 1..120) {
            WordTranslation.selectionChanged(this, "")
            return
        }
        // PDF bounds are page coordinates. Convert again after zooming or moving the page.
        val anchor = selection.bounds.firstNotNullOfOrNull { area ->
            val start = viewer.pdfToViewPoint(PdfPoint(area.pageNum, area.left, area.top))
            val end = viewer.pdfToViewPoint(PdfPoint(area.pageNum, area.right, area.bottom))
            if (start == null || end == null) null
            else viewer.readerSelectionAnchor(RectF(start.x, start.y, end.x, end.y))
        }
        if (anchor != null || selection.bounds.isEmpty()) WordTranslation.selectionChanged(this, selectedText, anchor)
        else WordTranslation.selectionChanged(this, "")
    }

    @OptIn(ExperimentalPdfApi::class)
    internal fun onPage(range: PdfPageRange) {
        runOnUiThread {
            val viewer = documentView ?: return@runOnUiThread
            wordLookup?.viewportChanged()
            if (selectedText.isNotEmpty()) updateTranslation(viewer.currentSelection as? TextSelection)
            if (fingerScrolling && visiblePage != range.first) checkpoint(range.first, range.progress)
            visiblePage = range.first
            totalPages = range.count
            if (::book.isInitialized && !invalidated) chrome.readingReady(book.id)
            val description = if (range.first == range.last) "Page ${range.first + 1}" else "Pages ${range.first + 1} to ${range.last + 1}"
            chrome.setProgress(range.label, "$description of ${range.count}")
            chrome.setNavigation(range.progress, range.first > 0, range.last + 1 < range.count, ::turnPage) {
                search?.find?.dismiss()
                showPage(viewer, seekPdfPage(it, range.count, viewer.pagesPerRow))
            }
        }
    }

    internal fun extractContext(document: PdfDocument, bookID: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val output = StringBuilder()
            runCatching {
                for (index in 0 until document.pageCount) {
                    val page = document.getPageContent(index)
                    for (line in page?.textContents.orEmpty()) {
                        if (output.length >= PDF_CONTEXT_LIMIT) break
                        if (output.isNotEmpty()) output.append(' ')
                        output.append(line.text)
                        if (output.length > PDF_CONTEXT_LIMIT) output.setLength(PDF_CONTEXT_LIMIT)
                    }
                    output.append('\n')
                    if (output.length >= PDF_CONTEXT_LIMIT) break
                }
            }.onSuccess {
                val target = pdfContextFile(this@PdfReaderActivity, bookID)
                target.parentFile?.mkdirs()
                target.writeText(output.toString())
            }
        }
    }

    companion object {
        const val EXTRA_BOOK_ID = "book_id"
        const val EXTRA_SELECTED_TEXT = "selected_text"
        private const val PDF_TAG = "cloudreader_pdf"
        private const val PDF_LAYOUT_KEY = "reader.pdf.layout"
        private const val STATE_CONTROLS_VISIBLE = "reader_controls_visible"
        private const val PDF_CONTEXT_LIMIT = 18_000
        fun pdfContextFile(context: android.content.Context, bookID: String): File = File(File(context.noBackupFilesDir, "pdf-context"), "$bookID.txt")
    }
}

class CloudPdfFragment : PdfViewerFragment() {
    private val bookID get() = requireArguments().getString(ARG_BOOK_ID).orEmpty()
    private val initialProgress get() = requireArguments().getDouble(ARG_PROGRESS, 0.0)

    companion object {
        private const val ARG_BOOK_ID = "book_id"
        private const val ARG_PROGRESS = "progress"
        private const val ARG_DOCUMENT_URI = "documentUri"
        fun newInstance(uri: Uri, bookID: String, progress: Double) = CloudPdfFragment().apply {
            arguments = Bundle().apply { putParcelable(ARG_DOCUMENT_URI, uri); putString(ARG_BOOK_ID, bookID); putDouble(ARG_PROGRESS, progress) }
        }
    }

    private var pageCount = 0
    private var latestRange: PdfPageRange? = null
    private var restoredPage: Int? = null
    private var activePdfView: PdfView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoredPage = savedInstanceState?.getInt("pdf.page", -1)?.takeIf { it >= 0 }
        // The AndroidX setter starts loading through a fragment ViewModel. It is only safe
        // after attachment; keep the URI in arguments until this lifecycle callback.
        if (documentUri == null) {
            documentUri = BundleCompat.getParcelable(requireArguments(), ARG_DOCUMENT_URI, Uri::class.java)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        (latestRange?.first ?: restoredPage)?.let { outState.putInt("pdf.page", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onGetLayoutInflater(savedInstanceState: Bundle?): LayoutInflater {
        val inflater = super.onGetLayoutInflater(savedInstanceState)
        // AndroidX PDF's error/search/toolbox views require Material 3 attributes such as
        // colorOnSurface and textAppearanceBodyMedium. Scope them to this native host.
        val themedContext = ContextThemeWrapper(inflater.context, R.style.Theme_CloudReader_PdfViewer)
        return inflater.cloneInContext(themedContext)
    }

    override fun onDestroyView() {
        activePdfView = null
        (activity as? PdfReaderActivity)?.onPdfViewDestroyed()
        super.onDestroyView()
    }

    @OptIn(ExperimentalPdfApi::class)
    override fun onPdfViewCreated(pdfView: PdfView) {
        super.onPdfViewCreated(pdfView)
        activePdfView = pdfView
        (activity as? PdfReaderActivity)?.onPdfViewCreated(pdfView)
        // The contextual menu stays reachable even if the reader toolbar is hidden.
        pdfView.addSelectionMenuItemPreparer(object : PdfView.SelectionMenuItemPreparer {
            override fun onPrepareSelectionMenuItems(components: MutableList<ContextMenuComponent>) {
                if (pdfView.currentSelection !is TextSelection || components.any { it.key == WordTranslation.MENU_ID }) return
                components.add(SelectionMenuComponent(WordTranslation.MENU_ID, "Translate word", "Translate selected word") {
                    val text = (pdfView.currentSelection as? TextSelection)?.text?.toString()
                    close()
                    if (activePdfView === pdfView && text != null) WordTranslation.show(pdfView.context, text)
                })
            }
        })
        pdfView.addOnSelectionChangedListener(object : PdfView.OnSelectionChangedListener {
            override fun onSelectionChanged(newSelection: Selection?) {
                if (activePdfView === pdfView) (activity as? PdfReaderActivity)?.onSelection(newSelection as? TextSelection)
            }
        })
        pdfView.addOnViewportChangedListener(object : PdfView.OnViewportChangedListener {
            override fun onViewportChanged(firstVisiblePage: Int, visiblePagesCount: Int, pageLocations: SparseArray<RectF>, zoomLevel: Float) {
                val count = pageCount
                if (count > 0 && visiblePagesCount > 0 && firstVisiblePage in 0 until count && activePdfView === pdfView) {
                    // Ignore a sliver of the preceding page when saving a position or taking AI context.
                    var page = firstVisiblePage
                    var bestHeight = 0f
                    for (i in 0 until pageLocations.size()) {
                        val index = pageLocations.keyAt(i)
                        if (index !in firstVisiblePage until minOf(count, firstVisiblePage + visiblePagesCount)) continue
                        val rect = pageLocations.valueAt(i)
                        val height = minOf(pdfView.height.toFloat(), rect.bottom) - maxOf(0f, rect.top)
                        if (height > bestHeight) {
                            page = index
                            bestHeight = height
                        }
                    }
                    val range = pdfPageRange(page, count, pdfView.pagesPerRow)
                    (activity as? PdfReaderActivity)?.onPage(range)
                    latestRange = range
                }
            }
        })
    }

    @OptIn(ExperimentalPdfApi::class)
    override fun onLoadDocumentSuccess(document: PdfDocument) {
        super.onLoadDocumentSuccess(document)
        pageCount = document.pageCount
        if (pageCount <= 0) return
        val initialPage = restoredPage ?: latestRange?.first ?: resumePdfPage(initialProgress, pageCount)
        restoredPage = null
        // Use the view supplied by the public callback; the fragment's getter is restricted.
        activePdfView?.let { viewer ->
            // AndroidX calls this before assigning the document and making PdfView visible.
            // A queued message can precede layout and request zero-size bitmaps.
            viewer.doOnNextLayout {
                if (activePdfView === viewer && viewer.width > 0 && viewer.height > 0 && viewer.pdfDocument === document) {
                    viewer.scrollToPage(pdfPageRange(initialPage, pageCount, viewer.pagesPerRow).first)
                    (activity as? PdfReaderActivity)?.bindSearch(document)
                }
            }
        }
        (activity as? PdfReaderActivity)?.extractContext(document, bookID)
    }
}

/** The native view owns PDF coordinates, including rotation and facing-page transforms. */
@OptIn(ExperimentalPdfApi::class)
internal class PdfBookSearch(
    scope: kotlinx.coroutines.CoroutineScope,
    view: PdfView,
    private val document: PdfDocument,
    capture: () -> ReadingPoint,
    navigate: (Int, Double?) -> Unit,
) {
    private val fallback = if (needsPdfWordLookup() && document.uri.scheme == "file")
        document.uri.path?.let { PdfTextLayer(view.context.applicationContext, File(it)) }
    else null
    val find: FindInBookState
    private var searchJob: Job? = null

    init {
        val index = BookSearchIndex(document.pageCount, { "Page ${it + 1}" }, ::pageText)
        var origin: PdfPoint? = null
        find = FindInBookState(index, capture = {
            origin = view.viewToPdfPoint(view.width / 2f, view.height / 2f)
            capture()
        }, visit = { hit ->
            val page = hit.place.section
            navigate(page, null)
            view.setHighlights(emptyList())
            searchJob?.cancel()
            searchJob = scope.launch {
                val boxes = withContext(Dispatchers.IO) { matchBounds(hit) }
                if (view.pdfDocument !== document || boxes.isEmpty()) return@launch
                // PdfView multiplies its paint into the page. A translucent color darkens the paper.
                view.setHighlights(boxes.map { Highlight(PdfRect(page, it), 0xffffdb65.toInt()) })
                val first = boxes.first()
                view.scrollToPosition(PdfPoint(page, first.centerX(), first.centerY()))
            }
        }, restore = { point ->
            navigate(point.place?.section ?: 0, point.progress)
            origin?.let { view.scrollToPosition(it) }
        }, clear = {
            searchJob?.cancel()
            if (view.pdfDocument === document) view.setHighlights(emptyList())
        })
    }

    fun cancelScroll() { searchJob?.cancel() }

    @OptIn(ExperimentalPdfApi::class)
    suspend fun pageText(page: Int): String = fallback?.text(page)
        ?: document.getPageContent(page)?.textContents.orEmpty().joinToString("\n") { it.text }

    fun close() { fallback?.close() }

    internal suspend fun matchBounds(hit: BookMatch): List<RectF> {
        val page = hit.place.section
        try {
            if (fallback != null) return fallback.bounds(hit)
            // A provider may insert line breaks into the extracted text. Prefer a whole-phrase
            // highlight, then locate the first word if its literal search cannot span lines.
            for (phrase in listOf(hit.match, hit.match.substringBefore(' ')).distinct()) {
                val matches = document.searchDocument(phrase, page..page)[page].orEmpty()
                val best = matches.minByOrNull { kotlin.math.abs(it.textStartIndex - hit.place.offset) }
                if (best != null) return best.bounds
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Some text layers provide page content without glyph bounds. The page is still readable.
        }
        return emptyList()
    }
}
