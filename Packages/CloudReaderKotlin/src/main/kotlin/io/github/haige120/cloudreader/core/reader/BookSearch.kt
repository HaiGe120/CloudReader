package io.github.haige120.cloudreader.core.reader

import java.io.File
import java.text.BreakIterator
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/** UTF-16 coordinates and relative viewport height. No passage text in the local locator. */
data class ReadingPlace(val section: Int, val offset: Int, val y: Double = 0.0) {
    init { require(section >= 0 && offset >= 0 && y in 0.0..1.0) }

    fun encode(edition: String, progress: Double) = "place1:$edition:$progress:$section:$y:$offset"

    companion object {
        fun decode(location: String?, edition: String?, progress: Double): ReadingPlace? {
            if (edition == null || location == null || !location.startsWith("place1:")) return null
            val fields = location.split(':')
            if (fields.size != 6 || fields[1] != edition || fields[2].toDoubleOrNull() != progress) return null
            return runCatching { ReadingPlace(fields[3].toInt(), fields[5].toInt(), fields[4].toDouble()) }.getOrNull()
        }
    }
}

data class ReadingPoint(val progress: Double, val place: ReadingPlace?)
data class BookMatch(val place: ReadingPlace, val length: Int, val sectionTitle: String,
    val before: String, val match: String, val after: String)
data class SearchResults(val matches: List<BookMatch> = emptyList(), val hasMore: Boolean = false,
    val hasText: Boolean = false, val skippedSections: Int = 0)

/** A per-reader, cancellable index. It reads only the requested sections and retains at most 12 MiB of text. */
class BookSearchIndex(
    private val count: Int,
    private val title: (Int) -> String,
    private val load: suspend (Int) -> String,
) {
    private val cache = LinkedHashMap<Int, String>(16, .75f, true)
    private val mutex = Mutex()
    private var units = 0
    private suspend fun text(index: Int): String = mutex.withLock {
        cache[index]?.let { return it }
        val body = load(index)
        currentCoroutineContext().ensureActive()
        if (body.length <= MAX_UNITS) {
            while (body.length + units > MAX_UNITS) units -= cache.remove(cache.keys.first())!!.length
            cache[index] = body
            units += body.length
        }
        body
    }

    /** Read only adjacent chapter edges when the visible viewport actually reaches a boundary. */
    suspend fun context(section: Int, nearby: String, atStart: Boolean, atEnd: Boolean, pageLength: Int = 3000): String {
        suspend fun edge(index: Int, last: Boolean): String? {
            if (index !in 0 until count) return null
            return try {
                val excerpt = chapterEdge(text(index), last, pageLength.coerceIn(600, 4000))
                if (excerpt.isBlank()) null else if (last) "Previous chapter ending (excerpt)\n$excerpt"
                    else "Next chapter opening (excerpt)\n$excerpt"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
        }
        val previous = if (atStart) edge(section - 1, true) else null
        val next = if (atEnd) edge(section + 1, false) else null
        return listOfNotNull(nearby.take(9300).dropLastWhile(Char::isHighSurrogate), previous, next)
            .filter(String::isNotBlank).joinToString("\n\n").take(18_000).dropLastWhile(Char::isHighSurrogate)
    }

    suspend fun search(input: String, limit: Int = 100): SearchResults {
        if (input.isBlank() || limit <= 0) return SearchResults()
        val pattern = spaces.split(input.trim()).joinToString("""[\s\p{Z}]++""") { Regex.escape(it) }
        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
        val found = mutableListOf<BookMatch>()
        var skipped = 0
        var hasText = false
        for (i in 0 until count) {
            currentCoroutineContext().ensureActive()
            val body = try { text(i) } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { skipped++; continue }
            if (body.isBlank()) continue
            hasText = true
            val boundaries = BreakIterator.getCharacterInstance().apply { setText(body) }
            fun start(at: Int) = if (boundaries.isBoundary(at)) at else boundaries.preceding(at)
            fun end(at: Int) = if (boundaries.isBoundary(at)) at else boundaries.following(at)
            fun snippet(from: Int, to: Int) = body.substring(from, to).replace(spaces, " ")
            for (hit in regex.findAll(body)) {
                currentCoroutineContext().ensureActive()
                val a = start(hit.range.first)
                val b = end(hit.range.last + 1)
                val place = ReadingPlace(i, a, .27)
                if (found.lastOrNull()?.place == place) continue
                if (found.size == limit) return SearchResults(found, true, true, skipped)
                val left = start(maxOf(0, a - 68))
                val right = end(minOf(body.length, b + 92))
                found += BookMatch(place, b - a, title(i),
                    (if (left == 0) "" else "…") + snippet(left, a), snippet(a, b),
                    snippet(b, right) + if (right == body.length) "" else "…")
            }
            currentCoroutineContext().ensureActive()
        }
        return SearchResults(found, false, hasText, skipped)
    }

    companion object {
        /** Include up to 512 more UTF-16 units from a paragraph split across the final page. */
        internal fun chapterEdge(text: String, last: Boolean, limit: Int): String {
            val body = text.trim()
            if (!last) return body.take(limit).dropLastWhile(Char::isHighSurrogate)
            val start = (body.length - limit).coerceAtLeast(0)
            val paragraph = body.lastIndexOf('\n', start - 1) + 1
            return body.substring(maxOf(paragraph, start - 512)).dropWhile(Char::isLowSurrogate)
        }

        private const val MAX_UNITS = 6 * 1024 * 1024
        private val spaces = Regex("""[\s\p{Z}]+""")
        fun text(text: String) = BookSearchIndex(1, { "Text" }) { text }
        fun prepared(book: PreparedPublication) = BookSearchIndex(book.chapters.size, { book.chapters[it].title }) {
            bodyText(book.chapters[it].file.readText())
        }

        /** Android Readium uses the same in-memory formatting pass as its navigator. */
        fun epub(file: File, paths: List<String>, title: (Int) -> String) = BookSearchIndex(paths.size, title) { i ->
            ZipFile(file).use { zip ->
                val bytes = zip.boundedBytes(paths[i], 16 * 1024 * 1024)
                bodyText(EpubFormatting.readiumChapter(bytes, i == 0).toString(Charsets.UTF_8))
            }
        }

        // Keep in lockstep with PassageScript. Preserve text-node whitespace and inline spans.
        internal fun bodyText(html: String): String {
            val body = Jsoup.parse(html).body()
            body.select("script,style,title,noscript,template,rt,svg,textarea,[hidden],[aria-hidden=true]").remove()
            return buildString {
                var previous: Element? = null
                body.forEachNode { node ->
                    if (node is TextNode) {
                        val block = node.parent()?.closest(BLOCKS)
                        val value = node.wholeText
                        if (value.isEmpty() || value.isBlank() && (isEmpty() || block == null || block !== previous)) return@forEachNode
                        if (isNotEmpty() && (block !== previous || node.previousSibling()?.nodeName() == "br")) append('\n')
                        append(value)
                        previous = block
                    }
                }
            }
        }
        internal const val BLOCKS = "p,li,div,dt,dd,h1,h2,h3,h4,h5,h6,blockquote,pre,td,th,section,figcaption,article"
    }
}
