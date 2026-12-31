package io.github.haige120.cloudreader

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.commitNow
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.core.reader.EpubFormatting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.css.RsProperties
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.util.DirectionalNavigationAdapter
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.Publication

/** Native reader wiring, with storage callbacks injected for isolated real-publication tests. */
@OptIn(ExperimentalReadiumApi::class)
internal class EpubReaderHost(
    private val activity: AppCompatActivity,
    private val chrome: NativeReaderChrome,
    private val containerId: Int,
    private val onSettingChanged: suspend (String, String) -> Unit,
    private val onLocatorChanged: suspend (Locator) -> Unit,
    private val onSelectedText: (String) -> Unit = {},
    private val appAppearance: String = "system",
    onHighlight: (String, android.graphics.Rect?) -> Unit = { text, anchor ->
        WordTranslation.selectionChanged(activity, text, anchor)
    },
) {
    var navigator: EpubNavigatorFragment? = null
        private set
    var appearance: EpubReaderAppearance = EpubReaderAppearance()
        private set
    internal var positions: EpubReadingPosition? = null
        private set
    private var locatorJob: Job? = null
    private var seekJob: Job? = null
    private var contentsDialog: Dialog? = null
    private var appearanceDialog: Dialog? = null
    private val settingsMutex = Mutex()
    private var closed = false
    private val selection = WebSelectionObserver(activity, { navigator?.publicationView }, onHighlight)

    fun attach(publication: Publication, initialLocator: Locator?, appearance: EpubReaderAppearance,
               positions: EpubReadingPosition? = null) {
        this.positions = positions
        check(navigator == null && !closed)
        this.appearance = appearance
        val factory = EpubNavigatorFactory(publication).createFragmentFactory(
            initialLocator = initialLocator,
            initialPreferences = appearance.toReadiumPreferences(systemDark(), wideScreen()),
            paginationListener = object : EpubNavigatorFragment.PaginationListener {
                override fun onPageLoaded() {
                    activity.runOnUiThread { chrome.finishOpening() }
                    normalizeChapter(publication)
                }
            },
            configuration = EpubNavigatorFragment.Configuration(
                selectionActionModeCallback = object : android.view.ActionMode.Callback {
                    override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                        // Readium substitutes our callback for WebView's system actions.
                        menu.add(0, android.R.id.copy, 0, android.R.string.copy)
                        WordTranslation.addAction(activity, menu)
                        menu.add(0, 9321, 100, "Ask AI")
                        selection.start(mode)
                        return true
                    }
                    override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = false
                    override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                        when (item.itemId) {
                            android.R.id.copy -> selection.selectedText(mode, 256_001) { text ->
                                if (text.length > 256_000) {
                                    Toast.makeText(activity, "Select a shorter passage to copy.", Toast.LENGTH_SHORT).show()
                                } else {
                                    activity.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(ClipData.newPlainText("Book passage", text))
                                }
                            }
                            WordTranslation.MENU_ID -> selection.selectedText(mode, 121) { WordTranslation.show(activity, it) }
                            9321 -> selection.selectedText(mode, 18_000, onSelectedText)
                            else -> return false
                        }
                        return true
                    }
                    override fun onDestroyActionMode(mode: android.view.ActionMode) = selection.stop(mode)
                },
                readiumCssRsProperties = RsProperties(
                    // Readium's default CSS waits until 60em before allowing two columns.
                    // Use our explicit adaptive preference on unfolded phones too; its
                    // scrolling styles still disable columns in scrolling mode.
                    overrides = mapOf(
                        "--RS__colCount" to "var(--USER__colCount, 1)",
                        "--RS__colWidth" to "auto",
                    ),
                ),
            ).apply {
                // NativeReaderChrome already reserves safe space for system bars and cutouts.
                shouldApplyInsetsPadding = false
            },
        )
        activity.supportFragmentManager.fragmentFactory = factory
        activity.supportFragmentManager.commitNow {
            replace(containerId, EpubNavigatorFragment::class.java, Bundle(), NAVIGATOR_TAG)
        }
        val reader = activity.supportFragmentManager.findFragmentByTag(NAVIGATOR_TAG) as EpubNavigatorFragment
        navigator = reader
        positions?.attach(reader, chrome, appearance.layout == "scroll")
        // Readium handles links and selections before dispatching unhandled publication taps.
        reader.addInputListener(object : InputListener {
            override fun onTap(event: TapEvent): Boolean {
                val surface = reader.publicationView
                if (this@EpubReaderHost.appearance.layout != "scroll" &&
                    !isReaderChromeCenterTap(event.point.x, surface.width)) {
                    positions?.userMovement()
                    return false
                }
                chrome.toggleControls()
                return true
            }
        })
        reader.addInputListener(DirectionalNavigationAdapter(reader))
        chrome.setSelectionAction(true) { onSelectedText("") }
        chrome.setAppearanceAction { showAppearance() }
        chrome.setContentsAction { showContents(publication, reader) }
        applyColors()
        // The progress strip stays outside the publication. Edge taps navigate paginated books.
        chrome.setControlsVisible(false)
        val readingOrder = publication.readingOrder
        val byHref = readingOrder.mapIndexed { index, link -> link.url().removeFragment().toString() to index }.toMap()
        val titles = publication.tableOfContents.associateBy { it.url().removeFragment().toString() }
        locatorJob = activity.lifecycleScope.launch {
            var lastChapter: String? = null
            reader.currentLocator.collect { locator ->
                if (closed) return@collect
                // A preloaded chapter may become visible without a new page-load callback.
                val chapter = locator.href.removeFragment().toString()
                if (chapter != lastChapter) {
                    lastChapter = chapter
                    byHref[chapter]?.let { index ->
                        val title = titles[chapter]?.title ?: readingOrder[index].title
                        chrome.setChapter(title?.takeIf(String::isNotBlank) ?: "Contents", index, readingOrder.size) {
                            seekJob?.cancel()
                            positions?.find?.dismiss()
                            positions?.userMovement()
                            reader.go(readingOrder[it], false)
                        }
                    }
                    normalizeChapter(publication)
                }
                if (positions != null) {
                    positions.onLocator(locator)
                    onLocatorChanged(locator)
                    return@collect
                }
                val progress = locator.locations.totalProgression ?: locator.locations.progression ?: 0.0
                chrome.setNavigation(progress, canPrevious = progress > 0, canNext = progress < 1,
                    onTurn = { if (it > 0) reader.goForward(true) else reader.goBackward(true) },
                    onSeek = { value ->
                        seekJob?.cancel()
                        seekJob = activity.lifecycleScope.launch {
                            val target = publication.locateProgression(value)
                            if (!closed && (target == null || !reader.go(target, false))) {
                                Toast.makeText(activity, "Could not open that position.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    })
                onLocatorChanged(locator)
            }
        }
    }

    private fun normalizeChapter(publication: Publication) {
        if (publication.metadata.layout == Layout.FIXED) return
        val reader = navigator ?: return
        activity.lifecycleScope.launch {
            if (!closed && reader.isAdded) {
                val first = publication.readingOrder.firstOrNull()?.url()?.removeFragment() ==
                    reader.currentLocator.value.href.removeFragment()
                reader.evaluateJavascript(normalizeScript(first))
            }
        }
    }

    private fun showContents(publication: Publication, reader: EpubNavigatorFragment) {
        if (closed || activity.isFinishing || activity.isDestroyed) return
        val entries = mutableListOf<Pair<Link, String>>()
        fun append(links: List<Link>, depth: Int) {
            for (link in links) {
                val title = link.title?.takeIf(String::isNotBlank) ?: "Chapter ${entries.size + 1}"
                entries += link to ("  ".repeat(depth) + title)
                if (depth < 16) append(link.children, depth + 1)
            }
        }
        append(publication.tableOfContents.ifEmpty { publication.readingOrder }, 0)
        val selected = entries.indexOfFirst { (link, _) ->
            link.url().removeFragment() == reader.currentLocator.value.href.removeFragment()
        }
        contentsDialog?.dismiss()
        contentsDialog = AlertDialog.Builder(activity)
            .setTitle("Table of contents")
            .setSingleChoiceItems(entries.map { it.second }.toTypedArray(), selected) { dialog, index ->
                seekJob?.cancel()
                positions?.find?.dismiss()
                positions?.userMovement()
                if (reader.go(entries[index].first, false)) dialog.dismiss()
                else Toast.makeText(activity, "Could not open that chapter.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun applyAppearance(appearance: EpubReaderAppearance) {
        if (closed) return
        this.appearance = appearance
        // Readium keeps its current locator while reflowing to the new preferences.
        navigator?.submitPreferences(appearance.toReadiumPreferences(systemDark(), wideScreen()))
        positions?.onReflow(appearance.layout == "scroll")
        applyColors()
    }

    private fun showAppearance() {
        if (closed || activity.isFinishing || activity.isDestroyed) return
        appearanceDialog?.dismiss()
        appearanceDialog = showEpubAppearanceDialog(activity, appearance, systemDark()) { key, value ->
            activity.lifecycleScope.launch {
                settingsMutex.withLock {
                    if (closed) return@withLock
                    try {
                        onSettingChanged(key, value)
                        applyAppearance(appearance.updated(key, value))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        appearanceDialog?.dismiss()
                        Toast.makeText(activity, "Could not save reading settings. Please try again.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    fun close() {
        closed = true
        positions?.close()
        positions = null
        selection.stop()
        seekJob?.cancel()
        contentsDialog?.dismiss()
        contentsDialog = null
        appearanceDialog?.dismiss()
        appearanceDialog = null
        locatorJob?.cancel()
        locatorJob = null
        navigator = null
    }

    private fun applyColors() {
        val colors = appearance.palette(systemDark())
        chrome.setReadingColors(colors.background, colors.foreground, colors.muted)
    }

    private fun systemDark(): Boolean = when (appAppearance) {
        "light" -> false
        "dark" -> true
        else -> activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }

    private fun wideScreen(): Boolean = activity.resources.configuration.screenWidthDp >= 700

    companion object {
        private const val NAVIGATOR_TAG = "epub-navigator"

        // Readium retains publisher stylesheets. Only remove justification, so
        // headings, credits, verse and other aligned passages keep their layout.
        private fun normalizeScript(first: Boolean) = """
            (() => {
                if (!document.body || !document.head || document.body.hasAttribute('data-cloudreader-applied')) return;
                const cover = $first && document.body.querySelectorAll('img,svg').length === 1 && !document.body.innerText.trim();
                // Apply in the live document, even when Readium replaces the head.
                const style = document.createElementNS('http://www.w3.org/1999/xhtml','style');
                style.textContent = `${EpubFormatting.typography}` + (cover ? `${EpubFormatting.coverRules}` : '');
                document.head.appendChild(style);
                document.body.setAttribute('data-cloudreader-applied', '');
                const prose = Array.from(document.querySelectorAll('p,li,blockquote,dd,div'))
                    .filter(el => getComputedStyle(el).textAlign === 'justify');
                prose.forEach(el => el.style.setProperty('text-align', 'start', 'important'));
                if (!cover) return;
                const svg = document.querySelector('body svg');
                if (!svg) return;
                if (!svg.hasAttribute('viewBox')) {
                    const width = parseFloat(svg.getAttribute('width')), height = parseFloat(svg.getAttribute('height'));
                    if (!(width > 0 && height > 0)) return;
                    svg.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
                }
                svg.setAttribute('preserveAspectRatio', 'xMidYMid meet');
            })()
        """.trimIndent()
    }
}
