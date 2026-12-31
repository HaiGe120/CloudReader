package io.github.haige120.cloudreader

import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.core.reader.BookEdition
import io.github.haige120.cloudreader.core.reader.EpubFormatting
import io.github.haige120.cloudreader.data.toDomain
import io.github.haige120.cloudreader.domain.BookRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.map
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

class EpubReaderActivity : AppCompatActivity() {
    companion object { const val EXTRA_BOOK_ID = "book_id" }

    private val app get() = application as CloudReaderApp
    private lateinit var chrome: NativeReaderChrome
    private var book: BookRecord? = null
    private var openedPublication: Publication? = null
    private var readerHost: EpubReaderHost? = null
    private var readerSession: ReaderSession? = null
    private var touchingPage = false
    private var invalidated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Reopen the publication before creating a fresh navigator. A restored fragment
        // cannot safely retain an in-memory publication after process death.
        super.onCreate(null)
        val bookId = intent.getStringExtra(EXTRA_BOOK_ID)
        val containerId = R.id.epub_viewer_container
        chrome = NativeReaderChrome(this, containerId, showRestoreControl = true)
        chrome.setTitle("EPUB")
        chrome.setControlsVisible(false)
        setContentView(chrome.root)

        if (bookId == null) { chrome.showError("Book not found."); return }
        followRemoteMoves(bookId) {
            invalidated = true
            readerHost?.positions?.close()
        }
        chrome.beginOpening()
        // Offer Back on slow opens without flashing a toolbar over the initial page.
        val reveal = lifecycleScope.launch {
            kotlinx.coroutines.delay(3_000)
            if (readerHost == null) chrome.setControlsVisible(true)
        }
        lifecycleScope.launch {
            runCatching {
                val result = app.database.libraryDao().book(bookId)?.toDomain() ?: error("Book not found.")
                book = result
                readerSession = app.sessions.create(result)
                chrome.setTitle(result.title)
                chrome.bindFavorite(app, result)
                app.library.opened(result)
                val settings = EpubReaderAppearance.SETTING_KEYS.mapNotNull { key ->
                    app.preferences.get(key)?.let { key to it }
                }.toMap()
                val appearance = EpubReaderAppearance.fromSettings(settings)
                val appTheme = app.preferences.get("app.appearance") ?: "system"
                val dark = when (appTheme) {
                    "light" -> false
                    "dark" -> true
                    else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                }
                val palette = appearance.palette(dark)
                chrome.setReadingColors(palette.background, palette.foreground, palette.muted)
                openPublication(result, containerId, appearance, appTheme)
            }.also { reveal.cancel() }.onFailure {
                if (it is CancellationException) throw it
                chrome.showError(it.localizedMessage ?: "This EPUB could not be opened.")
            }
        }
    }

    @OptIn(ExperimentalReadiumApi::class)
    private suspend fun openPublication(
        book: BookRecord, containerId: Int, appearance: EpubReaderAppearance, appTheme: String,
    ) = withContext(Dispatchers.IO) {
        val file = app.library.fileFor(book) ?: error("The local book file is missing.")
        val httpClient = DefaultHttpClient()
        val assetRetriever = AssetRetriever(contentResolver, httpClient)
        val opener = PublicationOpener(
            DefaultPublicationParser(this@EpubReaderActivity, httpClient, assetRetriever, null),
            onCreatePublication = { applyReaderFormatting() },
        )
        val assetResult = assetRetriever.retrieve(file)
        val asset = assetResult.getOrNull() ?: error("Could not open this EPUB: ${assetResult.failureOrNull()}")
        val publicationResult = opener.open(asset, allowUserInteraction = false)
        val publication = publicationResult.getOrNull() ?: error("Could not read this EPUB: ${publicationResult.failureOrNull()}")
        val edition = BookEdition.read(file).token
        val map = runCatching { app.library.files.epub(file) }.getOrNull()
        withContext(Dispatchers.Main) {
            openedPublication = publication
            val positions = EpubReadingPosition(lifecycleScope, publication, file, edition, map, book.progress, book.localLocation) { value, location ->
                if (!invalidated) readerSession?.checkpoint(value, location)
            }
            readerHost = EpubReaderHost(
                this@EpubReaderActivity, chrome, containerId,
                onSettingChanged = { key, value -> app.preferences.set(key, value) },
                appAppearance = appTheme,
                onLocatorChanged = {},
                onSelectedText = { selected ->
                    lifecycleScope.launch {
                        val navigator = readerHost?.navigator
                        val locator = navigator?.currentSelection()?.locator ?: navigator?.currentLocator?.value
                        val excerpt = navigator?.evaluateJavascript(EPUB_CONTEXT_SCRIPT)
                        val nearby = runCatching { org.json.JSONArray("[$excerpt]").getString(0) }
                            .getOrNull()?.takeIf { it.isNotBlank() && it != "null" }
                            ?: listOfNotNull(locator?.text?.before, locator?.text?.highlight, locator?.text?.after).joinToString(" ")

                        setResult(RESULT_OK, android.content.Intent().putExtra("nearby_text", nearby.take(18_000))
                        .putExtra(PdfReaderActivity.EXTRA_BOOK_ID, book.id)
                        .putExtra(PdfReaderActivity.EXTRA_SELECTED_TEXT, selected.take(18_000)))
                        finish()
                    }
                },
            ).also { it.attach(publication, positions.initialLocator, appearance, positions) }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (::chrome.isInitialized && chrome.handleFind(event)) return true
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.keyCode in listOf(
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent.KEYCODE_PAGE_UP,
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN
            )) readerHost?.positions?.userMovement()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (::chrome.isInitialized) {
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                touchingPage = chrome.containsContentPoint(event.rawX, event.rawY)
            }
            if (touchingPage && (event.actionMasked == android.view.MotionEvent.ACTION_MOVE ||
                    event.actionMasked == android.view.MotionEvent.ACTION_UP)) {
                readerHost?.positions?.userMovement()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        readerHost?.let { it.applyAppearance(it.appearance) }
    }

    override fun onStop() {
        readerSession?.let { session -> app.applicationScope.launch { session.flush() } }
        super.onStop()
    }

    override fun onDestroy() {
        readerHost?.close()
        readerHost = null
        super.onDestroy()
        openedPublication?.close()
        openedPublication = null
    }
}

/** Only decorate in-memory XHTML resources. The archive and persisted locators stay intact. */
@OptIn(ExperimentalReadiumApi::class)
internal fun Publication.Builder.applyReaderFormatting() {
    if (manifest.metadata.layout == Layout.FIXED) return
    val first = manifest.readingOrder.firstOrNull()?.url()?.path
    container = TransformingContainer(container) { url, resource ->
        if (url.path.orEmpty().substringAfterLast('.').lowercase() !in setOf("xhtml", "html", "htm")) resource
        else resource.map { bytes -> Try.success(EpubFormatting.readiumChapter(bytes, first = url.path == first)) }
    }
}

// Walk text nodes around the visible viewport and retain a bounded excerpt across paragraph breaks.
private val EPUB_CONTEXT_SCRIPT = """
    (() => {
        const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        let before = '', nearby = '', found = false;
        while (walker.nextNode()) {
            const node = walker.currentNode;
            if (!node.textContent.trim()) continue;
            const range = document.createRange();
            range.selectNodeContents(node);
            if (!found) {
                found = Array.from(range.getClientRects()).some(r =>
                    r.right > 0 && r.left < innerWidth && r.bottom > 0 && r.top < innerHeight);
            }
            if (!found) before = (before + ' ' + node.textContent.slice(-3000)).slice(-3000);
            else {
                nearby += ' ' + node.textContent.slice(0, 6000 - nearby.length);
                if (nearby.length >= 6000) break;
            }
        }
        return found ? (before + nearby).trim() : '';
    })()
""".trimIndent()
