package io.github.haige120.cloudreader

import android.net.Uri
import android.os.SystemClock
import io.github.haige120.cloudreader.core.application.resumeReflowPosition
import io.github.haige120.cloudreader.core.reader.BookSearchIndex
import io.github.haige120.cloudreader.core.reader.EpubProgressMap
import io.github.haige120.cloudreader.core.reader.PassageScript
import io.github.haige120.cloudreader.core.reader.ReadingPlace
import io.github.haige120.cloudreader.core.reader.ReadingPoint
import io.github.haige120.cloudreader.core.reader.spineProgress
import io.github.haige120.cloudreader.ui.FindInBookState
import io.github.haige120.cloudreader.ui.readingPercentage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/**
 * Readium's totalProgression is based on byte positions. The CloudReader v1 coordinate
 * gives each linear chapter equal width. Only percentages shown to users are text weighted.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class EpubReadingPosition(
    private val scope: CoroutineScope,
    private val publication: Publication,
    file: File,
    private val edition: String,
    weights: EpubProgressMap?,
    progress: Double,
    location: String?,
    private val checkpoint: (Double, String) -> Unit,
) {
    private val links = publication.readingOrder
    private val byHref = links.associateBy { it.url().removeFragment().toString() }
    private val byPath = links.associateBy { Uri.decode(it.url().path).trimStart('/') }
    private val map = weights?.takeIf { it.paths.isNotEmpty() && it.paths.all(byPath::containsKey) }
    private val paths = map?.paths ?: links.map { Uri.decode(it.url().path).trimStart('/') }
    private val spine = paths.map { byPath.getValue(it) }
    private val sections = spine.mapIndexed { index, link -> link.url().removeFragment().toString() to index }.toMap()
    private val titles = publication.tableOfContents.associateBy { it.url().removeFragment().toString() }
    private val reflowable = publication.metadata.layout != Layout.FIXED
    private val initial = resumeReflowPosition(progress, spine.size)
    private val saved = ReadingPlace.decode(location, edition, progress)?.takeIf { it.section in spine.indices }
    private var point = ReadingPoint(progress, saved)
    private var reader: EpubNavigatorFragment? = null
    private var chrome: NativeReaderChrome? = null
    private var task: Job? = null
    private var lastLocation = location
    private var activeLength = 0
    private var scrolling = true
    private var movingUntil = 0L
    private var lastLocator: Locator? = null
    private var restoring = false
    private var jumpGeneration = 0L

    private val legacy = location?.takeIf { it.startsWith("readium:") }?.let {
        runCatching { Locator.fromJSON(JSONObject(it.removePrefix("readium:"))) }.getOrNull()
    }?.takeIf { byHref.containsKey(it.href.removeFragment().toString()) }

    val initialLocator: Locator? = legacy ?: locator(saved?.section ?: initial.first, initial.second)

    val find = FindInBookState(BookSearchIndex.epub(file, paths) { i ->
        val link = spine[i]
        titles[link.url().removeFragment().toString()]?.title ?: link.title ?: "Chapter ${i + 1}"
    }, capture = { point },
        visit = { hit -> jump(hit.place.section, 0.0, hit.place, hit.length, null, true) },
        restore = { origin -> restore(origin, save = true) },
        clear = {
            activeLength = 0
            scope.launch { reader?.evaluateJavascript("window.cloudPassage?.clear()") }
        })

    suspend fun context(locator: Locator?, visible: String, atStart: Boolean, atEnd: Boolean): String {
        val section = sections[locator?.href?.removeFragment()?.toString()] ?: return visible
        return find.index.context(section, visible, atStart, atEnd)
    }

    private fun locator(section: Int, fraction: Double): Locator? {
        val link = spine.getOrNull(section) ?: return null
        val value = publication.locatorFromLink(link) ?: return null
        return value.copy(locations = value.locations.copy(progression = fraction.coerceIn(0.0, 1.0)))
    }

    fun attach(navigator: EpubNavigatorFragment, controls: NativeReaderChrome, scroll: Boolean) {
        reader = navigator
        chrome = controls
        scrolling = scroll
        if (reflowable) controls.setFind(find)
        updateNavigation()
        // Older Android editions stored Readium's byte-weighted coordinate and full locator.
        // Keep the original page until real navigation replaces it with a v1 spine position.
        if (legacy == null && (saved != null || initial.second > 0.0)) restore(point, save = false)
    }

    fun close() {
        task?.cancel()
        reader = null
        chrome = null
    }

    fun onReflow(scroll: Boolean) {
        scrolling = scroll
        // Readium preserves its own viewport when there is no more precise anchor. In
        // particular, a first layout must not snap a just-scrolled chapter back to zero.
        if (!restoring && reflowable && (point.place != null || legacy == null && point.progress > 0)) {
            restore(point, save = false, length = activeLength)
        }
    }

    fun seek(value: Double) {
        find.dismiss()
        val portable = map?.portable(value) ?: value
        restore(ReadingPoint(portable, null), save = true)
    }

    private fun restore(target: ReadingPoint, save: Boolean, length: Int = 0) {
        val (section, part) = resumeReflowPosition(target.progress, spine.size)
        jump(target.place?.section ?: section, part, target.place, length, target.progress, save)
    }

    private fun updateNavigation() {
        val navigator = reader ?: return
        val value = map?.display(point.progress) ?: point.progress
        chrome?.setProgress(readingPercentage(value))
        chrome?.setNavigation(value, point.progress > 0, point.progress < 1, onTurn = {
            userMovement()
            if (it > 0) navigator.goForward(true) else navigator.goBackward(true)
        }, onSeek = ::seek)
    }

    /** Don't turn layout reports, preload events or onStop into new synchronized progress. */
    fun userMovement() {
        if (restoring) {
            task?.cancel()
            restoring = false
        }
        movingUntil = SystemClock.uptimeMillis() + 2_500
    }

    fun onLocator(locator: Locator) {
        val previous = lastLocator
        lastLocator = locator
        if (restoring || previous == null) return
        if (previous.href == locator.href && previous.locations.progression == locator.locations.progression) return
        val moved = SystemClock.uptimeMillis() <= movingUntil
        // A viewport change from accessibility, keyboard or native scrolling can arrive
        // without a touch. Retain its source offset for reflow without bumping the revision.
        if (!moved && (activeLength > 0 || point.place != null || point.progress > 0)) return
        val section = sections[locator.href.removeFragment().toString()] ?: return
        task?.cancel()
        task = scope.launch {
            val viewport = if (reflowable) viewport(section) else null
            if (moved) {
                val part = viewport?.fraction ?: locator.locations.progression ?: 0.0
                activeLength = 0
                commit(ReadingPoint(spineProgress(section, part, spine.size), viewport?.place), true)
            } else if (viewport != null) {
                point = point.copy(place = viewport.place)
            }
        }
    }

    private fun commit(target: ReadingPoint, save: Boolean) {
        if (reader == null) return
        point = target
        updateNavigation()
        val location = target.place?.encode(edition, target.progress)
        if (save || (location != null && location != lastLocation)) {
            lastLocation = location
            checkpoint(target.progress, location.orEmpty())
        }
    }

    /** Each explicit jump supersedes the previous one, even when the next chapter is still loading. */
    private fun jump(section: Int, fraction: Double, place: ReadingPlace?, length: Int, exact: Double?, save: Boolean) {
        val navigator = reader ?: return
        val target = locator(section, fraction) ?: return
        val generation = ++jumpGeneration
        task?.cancel()
        restoring = true
        movingUntil = 0L
        activeLength = length
        task = scope.launch {
            try {
                val href = target.href.removeFragment()
                if (navigator.currentLocator.value.href.removeFragment() != href) {
                    if (!navigator.go(target, false)) return@launch
                }
                if (!reflowable) {
                    commit(ReadingPoint(exact ?: spineProgress(section, fraction, spine.size), null), save)
                    return@launch
                }
                // Readium preloads adjacent pages. Wait for the requested document, then confirm
                // the same passage after its asynchronous font and column settings settle.
                var rendered: Viewport? = null
                repeat(32) {
                    delay(if (rendered == null) 65 else 180)
                    if (navigator.currentLocator.value.href.removeFragment() != href) return@repeat
                    val current = viewport(section, fraction, place, activeLength) ?: return@repeat
                    if (rendered != null) {
                        val progress = exact ?: spineProgress(section, current.fraction, spine.size)
                        commit(ReadingPoint(progress, current.place), save)
                        return@launch
                    }
                    rendered = current
                }
                // Some fixed or image-only resources have no DOM text.
                if (navigator.currentLocator.value.href.removeFragment() == href && exact != null) {
                    commit(ReadingPoint(exact, place), save)
                }
            } finally {
                if (generation == jumpGeneration) restoring = false
            }
        }
    }

    private data class Viewport(val fraction: Double, val place: ReadingPlace?)

    private suspend fun viewport(section: Int, fraction: Double? = null, target: ReadingPlace? = null, length: Int = 0): Viewport? {
        val navigator = reader ?: return null
        // Only numbers and booleans are supplied as script arguments. Compare paths in Kotlin.
        val script = """
            (() => {
              if (!document.body || !document.head || !innerWidth || !innerHeight || document.readyState === 'loading') return null;
              ${PassageScript.install}
              const map=window.cloudPassage, root=document.scrollingElement, vertical=$scrolling;
              const extent=Math.max(0, vertical ? root.scrollHeight-innerHeight : root.scrollWidth-innerWidth);
              const part=$fraction, offset=${target?.offset}, y=${target?.y ?: 0.0}, length=$length;
              const r=offset===null ? null : map.range(offset,length);
              let pos=vertical ? scrollY : Math.abs(scrollX);
              if (part!==null) {
                if (r) {
                  const rect=r.getClientRects()[0] || r.getBoundingClientRect();
                  pos=vertical ? scrollY+rect.top-y*innerHeight : Math.abs(scrollX+rect.left);
                  if (length>0) map.mark(r);
                } else pos=part*extent;
                if (vertical) root.scrollTop=Math.max(0,Math.min(pos,extent));
                else {
                  const page=r ? Math.floor((pos+1)/innerWidth) : Math.round(pos/innerWidth);
                  const left=Math.max(0,Math.min(page*innerWidth,extent));
                  if (window.readium) window.readium.scrollToPosition(left/Math.max(1,root.scrollWidth));
                  else root.scrollLeft=left;
                }
                map.refresh();
              }
              pos=vertical ? scrollY : Math.abs(scrollX);
              const place=r ? {offset,y} : pos<1 ? null : map.capture();
              return {path:decodeURIComponent(location.pathname), part:extent ? Math.min(1,pos/extent) : 0, place};
            })()
        """.trimIndent()
        return try {
            val result = JSONObject(navigator.evaluateJavascript(script) ?: return null)
            if (!result.getString("path").trimStart('/').let { it == paths[section] || it.endsWith("/" + paths[section]) }) return null
            val p = result.optJSONObject("place")
            Viewport(result.getDouble("part").coerceIn(0.0, 1.0), p?.let {
                ReadingPlace(section, it.getInt("offset"), it.getDouble("y").coerceIn(0.0, 1.0))
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
    }
}
