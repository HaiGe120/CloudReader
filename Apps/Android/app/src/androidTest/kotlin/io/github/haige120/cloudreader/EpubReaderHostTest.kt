package io.github.haige120.cloudreader

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.CoordinatesProvider
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.action.ViewActions.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.hamcrest.Matchers.not
import org.json.JSONObject
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.core.reader.BookEdition
import io.github.haige120.cloudreader.core.reader.EpubProgressMap
import io.github.haige120.cloudreader.core.reader.ReadingPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import java.io.File
import java.util.Collections
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real Readium/WebView fixtures; never opens the application database, preferences or library. */
@OptIn(ExperimentalReadiumApi::class)
@RunWith(AndroidJUnit4::class)
class EpubReaderHostTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun selectQuiet(reader: FixtureReader) {
        reader.await("The publication must finish applying its reading style") {
            reader.javascript("document.body.hasAttribute('data-cloudreader-applied')") == "true"
        }
        val position = JSONObject(requireNotNull(reader.javascript("""
            (() => {
                const range = document.createRange();
                const title = document.querySelector('h1').firstChild;
                range.setStart(title, 2);
                range.setEnd(title, 7);
                const rect = range.getBoundingClientRect();
                return {x: rect.left + rect.width/2, y: rect.top + rect.height/2, width: innerWidth};
            })()
        """.trimIndent())))
        val coordinates = CoordinatesProvider {
            val web = reader.visibleWebView()
            val origin = IntArray(2).also(web::getLocationOnScreen)
            val scale = web.width / position.getDouble("width")
            floatArrayOf((origin[0] + position.getDouble("x") * scale).toFloat(),
                (origin[1] + position.getDouble("y") * scale).toFloat())
        }
        onView(withId(R.id.epub_viewer_container)).perform(GeneralClickAction(Tap.LONG, coordinates, Press.FINGER))
        reader.await("A real Readium long press must expose the selected word and its screen bounds") {
            val (text, anchor) = reader.highlight
            text.trim() == "quiet" && anchor != null && !anchor.isEmpty
        }
    }

    @Test fun nativeAskAiReceivesOnlyTheSelectedWordsAndAnInspectableExcerpt() = withReader { reader ->
        selectQuiet(reader)
        val page = JSONObject(requireNotNull(reader.javascript(EPUB_CONTEXT_SCRIPT)))
        assertTrue(page.getString("nearby").contains("Passage 1. A quiet page"))
        assertFalse(page.getString("nearby").contains("Passage 120."))
        onView(withText("Ask AI")).inRoot(androidx.test.espresso.matcher.RootMatchers.isPlatformPopup()).perform(click())
        reader.await("The native menu must pass the selected word to the draft") { reader.asked != null }
        assertEquals("quiet", reader.asked)
    }

    @Test fun longPressPublishesTheVisibleWordWithoutInvokingAMenuItem() = withReader { reader ->
        selectQuiet(reader)
        reader.javascript("getSelection().removeAllRanges(); true")
        reader.await("Deselecting must clear the automatic translation") { reader.highlight == ("" to null) }
    }

    @Test fun chapterLinksStayDistinctFromMarkersAndNativeContentsRemainAvailable() = withReader { reader ->
        reader.await("Chapter styles and Readium pagination must finish applying") {
            reader.javascript("getComputedStyle(document.getElementById('marker').parentElement).textAlign === 'start'") == "true"
        }
        val result = reader.javascript("""
            (() => {
                const marker = document.getElementById('marker');
                const link = document.getElementById('note-link');
                return {
                    empty: marker.textContent.length === 0,
                    alignment: getComputedStyle(marker.parentElement).textAlign,
                    marker: getComputedStyle(marker).textDecorationLine,
                    link: getComputedStyle(link).textDecorationLine,
                    emphasis: getComputedStyle(document.querySelector('strong span')).fontWeight,
                    note: getComputedStyle(document.querySelector('sup')).lineHeight
                };
            })()
        """.trimIndent())
        val style = JSONObject(requireNotNull(result))
        assertTrue(style.getBoolean("empty"))
        assertEquals("start", style.getString("alignment"))
        assertEquals(style.toString(), "none", style.getString("marker"))
        assertEquals("underline", style.getString("link"))
        assertEquals(style.toString(), "600", style.getString("emphasis"))
        assertEquals("0px", style.getString("note"))
        reader.tapPublication(0.5f)
        reader.await("Center tap must expose contents") { reader.controlsVisible() }
        onView(withContentDescription("Table of contents")).perform(click())
        onView(withText("Reading fixture")).inRoot(isDialog()).check(matches(isDisplayed())).perform(click())
        onView(withContentDescription("Reading progress")).check(matches(isDisplayed()))
    }

    @Test fun centerTapRestoresFullyHiddenControlsAndEdgeTapsStillTurnPages() = withReader("single") { reader ->
        onView(withText("Show controls")).check(doesNotExist())
        onView(withContentDescription("Show reading controls")).check(doesNotExist())
        onView(withContentDescription("Back to library")).check(matches(not(isDisplayed())))
        reader.assertHidden()

        reader.tapPublication(0.5f)
        reader.await("A center tap must show the toolbar") { reader.controlsVisible() }
        onView(withContentDescription("Reading appearance")).check(matches(isDisplayed()))
        onView(withContentDescription("Back to library")).check(matches(isDisplayed()))
        reader.tapPublication(0.5f)
        reader.await("A second center tap must hide the toolbar") { !reader.controlsVisible() }
        reader.assertHidden()

        val before = reader.locator().locations.progression ?: 0.0
        reader.tapPublication(0.90f)
        reader.await("An edge tap must advance Readium while the toolbar stays hidden") {
            (reader.locator().locations.progression ?: 0.0) > before + 0.001
        }
        reader.assertHidden()
        val advanced = reader.locator()
        reader.tapPublication(0.5f)
        reader.await("Controls must remain recoverable after a page turn") { reader.controlsVisible() }
        reader.await("Showing the toolbar must retain the reading passage") {
            samePassage(advanced, reader.locator())
        }
        assertTrue("The real publication, rather than an empty shell, must remain visible", reader.css().getInt("paragraphs") >= 80)
    }

    @Test fun appearancePanelChangesRealPublicationTypographyColorsAndAllPageModes() = withReader("single") { reader ->
        reader.tapPublication(0.5f)
        reader.await("Center tap must expose appearance") { reader.controlsVisible() }
        onView(withContentDescription("Reading appearance")).perform(click())
        compose.onNodeWithContentDescription("Dark").performClick()
        compose.onNodeWithContentDescription("Font").performClick()
        compose.onNodeWithText("Mono").performClick()
        compose.onNodeWithContentDescription("Increase text size").performClick()
        compose.onNodeWithContentDescription("Done").performClick()

        reader.await("All appearance changes must be saved through the supplied store boundary") {
            reader.changes["reader.theme"] == "dark" && reader.changes["reader.font"] == "mono" &&
                reader.changes["reader.fontSize"] == "21"
        }
        reader.await("The publication must use the selected theme and font") {
            val css = reader.css()
            css.optString("background") == "rgb(19, 20, 22)" &&
                css.optString("foreground") == "rgb(224, 222, 214)" &&
                css.optString("font").contains("monospace", ignoreCase = true)
        }
        reader.onMain {
            assertEquals(FontFamily.MONOSPACE, reader.navigator().settings.value.fontFamily)
            assertEquals(21.0 / 16.0, reader.navigator().settings.value.fontSize, 0.0001)
        }
        var nativeTextZoom = 100
        reader.onMain { nativeTextZoom = reader.visibleWebView().settings.textZoom }
        // Readium supports CSS font sizing and native WebView zoom. Check their actual
        // combined effect rather than assuming which supported configuration is active.
        assertEquals("Text size must reach the actual WebView", 21.0, reader.css().getDouble("fontSize") * nativeTextZoom / 100.0, 0.15)

        reader.changeLayout("Scrolling", "scroll")
        reader.await("Scrolling must change the real document's overflow mode") {
            val css = reader.css()
            css.optString("view") == "readium-scroll-on" && css.optDouble("scrollHeight") > css.optDouble("height")
        }
        reader.onMain { assertTrue(reader.navigator().settings.value.scroll) }

        // Advance the actual scrolling document before reflowing it to pages.
        reader.javascript("window.scrollBy(0, window.innerHeight * 3); true")
        reader.await("Native scrolling must publish a nonzero locator") { (reader.locator().locations.progression ?: 0.0) > 0.001 }
        val scrollingPassage = reader.locator()
        reader.changeLayout("One page", "single")
        reader.await("One page must restore paginated overflow and one column") {
            val css = reader.css()
            css.optString("view") == "readium-paged-on" && css.optString("requestedColumns") == "1"
        }
        reader.onMain {
            assertFalse(reader.navigator().settings.value.scroll)
            assertEquals(ColumnCount.ONE, reader.navigator().settings.value.columnCount)
        }
        reader.await("Changing from scrolling to pages must retain the source passage") { samePassage(scrollingPassage, reader.locator()) }

        val singlePassage = reader.locator()
        reader.changeLayout("Two pages", "facing")
        var expectedColumns = "1"
        reader.onMain {
            val widthDp = reader.navigator().publicationView.width / reader.activity.resources.displayMetrics.density
            expectedColumns = if (widthDp >= 700f) "2" else "1"
        }
        reader.await("Two pages must apply Readium's column policy") {
            val css = reader.css()
            css.optString("view") == "readium-paged-on" && css.optString("requestedColumns") == expectedColumns &&
                css.optString("actualColumns") == expectedColumns
        }
        reader.onMain {
            val widthDp = reader.navigator().publicationView.width / reader.activity.resources.displayMetrics.density
            val expected = if (widthDp >= 700f) ColumnCount.TWO else ColumnCount.ONE
            assertEquals("Two pages must adapt to the actual viewport width", expected, reader.navigator().settings.value.columnCount)
        }
        reader.await("Changing columns must retain the source passage") { samePassage(singlePassage, reader.locator()) }
        reader.assertNoRestoreOverlay()
    }

    private fun samePassage(before: Locator, after: Locator): Boolean =
        before.href == after.href && kotlin.math.abs((before.locations.progression ?: 0.0) - (after.locations.progression ?: 0.0)) < 0.08

    @Test fun repeatedMatchSurvivesReflowAndBackWhileSeekCancelsSearch() = withReader("single") { reader ->
        val position = requireNotNull(reader.host.positions)
        val results = runBlocking { position.find.index.search("quiet page should") }
        val hit = results.matches[57]
        assertTrue("Opening may not write a rounded position", reader.writes.isEmpty())
        reader.onMain { position.find.select(57, results) }
        fun visible() = reader.javascript("""
            (() => {
                const r = window.cloudPassage?.range(${hit.place.offset}, ${hit.length});
                if (!r || r.toString().toLowerCase() !== 'quiet page should') return false;
                const b = r.getClientRects()[0];
                return b && b.top < innerHeight && b.bottom > 0 && b.left < innerWidth && b.right > 0;
            })()
        """.trimIndent()) == "true"
        reader.await("Occurrence 58 must be visible and checkpointed") { reader.writes.isNotEmpty() && visible() }
        fun checkPaint() = reader.await("Every selected line must have a visible highlight") {
            reader.javascript("""
                (() => {
                  const range = window.cloudPassage?.range(${hit.place.offset}, ${hit.length});
                  if (!range) return false;
                  const found = window.CSS?.highlights?.get('cloudreader-match');
                  if (found) return Array.from(found).some(match => match.toString() === range.toString());
                  const rects = Array.from(range.getClientRects());
                  const boxes = document.querySelectorAll('[data-cloudreader-highlight]');
                  return rects.length > 0 && rects.length === boxes.length && rects.every((r, index) => {
                    const box = boxes[index], paint = getComputedStyle(box), b = box.getBoundingClientRect();
                    return paint.visibility === 'visible' && paint.opacity !== '0' &&
                      paint.backgroundColor !== 'rgba(0, 0, 0, 0)' && paint.backgroundColor !== 'transparent' &&
                      ['left','top','width','height'].every(k => Math.abs(r[k] - b[k]) < 2);
                  });
                })()
            """.trimIndent()) == "true"
        }
        checkPaint()
        val (value, location) = reader.writes.last()
        assertEquals(hit.place, ReadingPlace.decode(location, reader.edition, value))
        assertTrue(value > .3)
        reader.onMain { reader.host.applyAppearance(reader.host.appearance.copy(layout = "scroll", fontSize = 30)) }
        reader.await("The selected passage must survive scrolling mode") {
            reader.javascript("scrollY>0 && document.scrollingElement.scrollHeight>innerHeight") == "true" && visible()
        }
        checkPaint()
        assertEquals(1, reader.writes.size)
        reader.onMain { position.find.select(70); position.find.back() }
        reader.await("Back must supersede a pending jump and restore the opening") {
            reader.writes.size >= 2 && reader.writes.last().first == 0.0 && reader.javascript("scrollY<2") == "true"
        }
        reader.onMain { position.find.select(58, results); position.seek(.71) }
        reader.await("An explicit seek has priority over a search result") {
            reader.writes.last().first == .71 && reader.javascript("scrollY>innerHeight") == "true"
        }
        reader.onMain { assertFalse(position.find.active) }
    }

    private fun withReader(layout: String = "scroll", block: (FixtureReader) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.cacheDir, "epub-host-ui-${java.util.UUID.randomUUID()}").apply { mkdirs() }
        val file = createPublication(directory)
        val publication = runBlocking(Dispatchers.IO) {
            val http = DefaultHttpClient()
            val retriever = AssetRetriever(context.contentResolver, http)
            val asset = retriever.retrieve(file).getOrNull() ?: error("Fixture EPUB could not be retrieved")
            PublicationOpener(DefaultPublicationParser(context, http, retriever, null), onCreatePublication = { applyReaderFormatting() })
                .open(asset, allowUserInteraction = false).getOrNull() ?: error("Fixture EPUB could not be parsed")
        }
        val intent = Intent(context, EpubReaderActivity::class.java)
        try {
            ActivityScenario.launch<EpubReaderActivity>(intent).use { scenario ->
                lateinit var reader: FixtureReader
                scenario.onActivity { activity ->
                    val chrome = NativeReaderChrome(activity, R.id.epub_viewer_container, showRestoreControl = false)
                    chrome.setTitle("Isolated EPUB fixture")
                    activity.setContentView(chrome.root)
                    reader = FixtureReader(activity, scenario, chrome)
                    reader.host = EpubReaderHost(
                        activity, chrome, R.id.epub_viewer_container,
                        onSettingsChanged = { reader.changes.putAll(it) },
                        onSelectedText = { reader.asked = it },
                        onHighlight = { text, anchor -> reader.highlight = text to anchor },
                    )
                    reader.edition = BookEdition.read(file).token
                    val positions = EpubReadingPosition(activity.lifecycleScope, publication, file, reader.edition,
                        EpubProgressMap.read(file), 0.0, null) { value, location -> reader.writes.add(value to location) }
                    reader.host.attach(publication, EpubReaderAppearance(theme = "light", layout = layout), positions)
                }
                try {
                    reader.await("The real EPUB document must finish loading", 20_000) { reader.css().optInt("paragraphs") >= 80 }
                    block(reader)
                } finally {
                    scenario.onActivity { reader.host.close() }
                }
            }
        } finally {
            publication.close()
            directory.deleteRecursively()
        }
    }

    private inner class FixtureReader(
        val activity: EpubReaderActivity,
        private val scenario: ActivityScenario<EpubReaderActivity>,
        private val chrome: NativeReaderChrome,
    ) {
        lateinit var host: EpubReaderHost
        lateinit var edition: String
        val writes: MutableList<Pair<Double, String>> = Collections.synchronizedList(mutableListOf())
        @Volatile var asked: String? = null
        @Volatile var highlight: Pair<String, Rect?> = "" to null
        val changes: MutableMap<String, String> = Collections.synchronizedMap(mutableMapOf())

        fun onMain(action: () -> Unit) { scenario.onActivity { action() } }
        fun navigator(): EpubNavigatorFragment = requireNotNull(host.navigator)
        fun controlsVisible(): Boolean { var result = false; onMain { result = chrome.controlsVisible }; return result }
        fun locator(): Locator { lateinit var locator: Locator; onMain { locator = navigator().currentLocator.value }; return locator }

        fun tapPublication(horizontalFraction: Float) {
            val coordinates = CoordinatesProvider { view ->
                val bounds = Rect()
                check(view.getGlobalVisibleRect(bounds)) { "EPUB publication is not visible" }
                floatArrayOf(bounds.left + bounds.width() * horizontalFraction, bounds.exactCenterY())
            }
            onView(withId(R.id.epub_viewer_container)).perform(GeneralClickAction(Tap.SINGLE, coordinates, Press.FINGER))
        }

        fun changeLayout(label: String, value: String) {
            onView(withContentDescription("Reading appearance")).perform(click())
            compose.onNodeWithContentDescription("More appearance options").performClick()
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithContentDescription("Done").performScrollTo().performClick()
            await("The selected layout must be saved") { changes[EpubReaderAppearance.LAYOUT_KEY] == value }
        }

        fun assertHidden() {
            assertFalse("No toolbar should cover the publication", controlsVisible())
            onView(withContentDescription("Reading appearance")).check(matches(not(isDisplayed())))
            assertNoRestoreOverlay()
        }

        fun assertNoRestoreOverlay() {
            onView(withText("Show controls")).check(doesNotExist())
            onView(withContentDescription("Show reading controls")).check(doesNotExist())
        }

        fun javascript(script: String): String? = runBlocking {
            withTimeout(5_000) { withContext(Dispatchers.Main) { host.navigator?.evaluateJavascript(script) } }
        }

        fun css(): JSONObject {
            val raw = javascript("""
                (() => {
                  const html = document.documentElement;
                  const p = document.querySelector('p');
                  if (!p) return null;
                  const root = getComputedStyle(html), prose = getComputedStyle(p);
                  return { paragraphs: document.querySelectorAll('p').length, fontSize: parseFloat(prose.fontSize),
                    background: root.backgroundColor, foreground: prose.color, font: prose.fontFamily,
                    view: root.getPropertyValue('--USER__view').trim(),
                    requestedColumns: root.getPropertyValue('--USER__colCount').trim(),
                    actualColumns: root.columnCount, height: innerHeight,
                    scrollHeight: html.scrollHeight };
                })()
            """.trimIndent())
            return if (raw == null || raw == "null") JSONObject() else JSONObject(raw)
        }

        fun visibleWebView(): WebView {
            fun find(view: View): WebView? {
                if (view is WebView && view.isShown) return view
                if (view is ViewGroup) for (index in 0 until view.childCount) find(view.getChildAt(index))?.let { return it }
                return null
            }
            return requireNotNull(find(navigator().publicationView)) { "Readium must contain a visible WebView" }
        }

        fun await(message: String, timeout: Long = 10_000, predicate: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + timeout
            var error: Throwable? = null
            while (SystemClock.uptimeMillis() < deadline) {
                try { if (predicate()) return } catch (failure: Exception) { error = failure }
                SystemClock.sleep(100)
            }
            throw AssertionError(message, error)
        }
    }

    private fun createPublication(directory: File): File {
        val file = File(directory, "reader-controls.epub")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, contents: String, stored: Boolean = false) {
                val bytes = contents.toByteArray(Charsets.UTF_8)
                zip.putNextEntry(ZipEntry(name).apply {
                    if (stored) { method = ZipEntry.STORED; size = bytes.size.toLong(); crc = CRC32().apply { update(bytes) }.value }
                })
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("mimetype", "application/epub+zip", stored = true)
            entry("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="EPUB/package.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            entry("EPUB/package.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="fixture-id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="fixture-id">urn:uuid:7a22a540-71f2-4637-b96a-3a9103cf48dc</dc:identifier><dc:title>Isolated EPUB fixture</dc:title><dc:language>en</dc:language><meta property="dcterms:modified">2026-10-24T00:00:00Z</meta></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="chapter"/></spine></package>""")
            entry("EPUB/nav.xhtml", """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol><li><a href="chapter.xhtml">Reading fixture</a></li></ol></nav></body></html>""")
            val paragraphs = (1..120).joinToString("\n") { index ->
                """<p id="passage-$index">Passage $index. A quiet page should leave room for reading. This original fixture provides enough words for native pagination, a long scrolling document, color and typography checks, and a stable position while changing the reading layout.</p>"""
            }
            entry("EPUB/chapter.xhtml", """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>Reading fixture</title><style>p { font-family: cursive; font-size: 37px; color: #aa1111; } em { font-style: italic; } a { text-decoration: underline; } strong span { font-weight: 400; }</style></head><body><h1>A quiet page</h1><p style="text-align: justify"><a id="marker"/>Normal text with <strong><span>emphasis</span></strong> and a <a id="note-link" href="#passage-80">note<sup>1</sup></a>.</p>$paragraphs</body></html>""")
        }
        return file
    }
}
