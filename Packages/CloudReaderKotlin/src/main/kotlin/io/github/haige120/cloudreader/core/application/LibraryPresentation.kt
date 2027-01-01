package io.github.haige120.cloudreader.core.application

import io.github.haige120.cloudreader.core.model.BookRecord

enum class AppDestination(val label: String) { LIBRARY("Library"), ASSISTANT("Ask AI"), SETTINGS("Settings") }

enum class ShelfOrder(val label: String) {
    DEFAULT("Default"), TITLE("Title"), AUTHOR("Author"), RECENT("Last opened");

    companion object {
        fun fromPreference(value: String?) = entries.firstOrNull { it.name == value } ?: DEFAULT
    }
}

// Compare digit runs by magnitude, so Part 2 sorts before Part 10 in every locale.
private val naturalParts = Regex("[0-9]+|[^0-9]+")
private fun List<BookRecord>.byName(name: (BookRecord) -> String?): List<BookRecord> {
    val collator = java.text.Collator.getInstance().apply { strength = java.text.Collator.SECONDARY }
    val keys = associateWith { book -> name(book)?.let { naturalParts.findAll(it).map { match -> match.value }.toList() } }
    return sortedWith { left, right ->
        val a = keys[left]
        val b = keys[right]
        if (a == null || b == null) return@sortedWith compareValues(a == null, b == null)
        for (i in 0 until minOf(a.size, b.size)) {
            val x = a[i]
            val y = b[i]
            val result = if (x[0] in '0'..'9' && y[0] in '0'..'9') {
                val m = x.trimStart('0')
                val n = y.trimStart('0')
                if (m.length != n.length) m.length.compareTo(n.length) else m.compareTo(n)
            } else collator.compare(x, y)
            if (result != 0) return@sortedWith result
        }
        a.size.compareTo(b.size)
    }
}

enum class ShelfFilter(val label: String) {
    ALL("All"), FAVORITES("Favorites"), READING("Reading"), FINISHED("Finished");

    fun includes(book: BookRecord): Boolean = when (this) {
        ALL -> true
        FAVORITES -> book.isBookmarked
        READING -> book.progress < 1 && (book.progress > 0 || book.lastOpenedAt != null)
        FINISHED -> book.progress >= 1
    }
}

data class ShelfDetails(val author: String?, val map: io.github.haige120.cloudreader.core.reader.EpubProgressMap?)

private val combiningMarks = Regex("""\p{M}+""")
private fun String.folded() = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFKD)
    .replace(combiningMarks, "").lowercase()

/** The shelf can recover missing authors locally. Reader actions still receive the original records. */
data class LibraryPresentation(
    val books: List<BookRecord>,
    val query: String = "",
    val favoritesOnly: Boolean = false,
    val filter: ShelfFilter = if (favoritesOnly) ShelfFilter.FAVORITES else ShelfFilter.ALL,
    val details: Map<String, ShelfDetails> = emptyMap(),
    val order: ShelfOrder = ShelfOrder.DEFAULT,
) {
    private val terms = query.folded().split(Regex("""[\s\p{Z}]+""")).filter(String::isNotEmpty)
    val ordered = books.sortedWith(compareByDescending<BookRecord> { it.addedAt }.thenBy { it.id })
    val continuing = ordered.filter { it.lastOpenedAt != null && it.progress < 1.0 }.maxByOrNull { it.lastOpenedAt!! }
    fun author(book: BookRecord) = book.author?.takeIf(String::isNotBlank) ?: details[book.id]?.author?.takeIf(String::isNotBlank)
    fun percentage(book: BookRecord) = if (book.format == "epub" && book.progress > 0 && book.progress < 1)
        details[book.id]?.map?.display(book.progress) else book.progress

    val visible = ordered.filter { book ->
        if (!filter.includes(book)) return@filter false
        if (terms.isEmpty()) return@filter true
        val title = book.title.folded()
        val author = author(book).orEmpty().folded()
        terms.all { title.contains(it) || author.contains(it) }
    }.let { matches ->
        val defaults = if (filter == ShelfFilter.READING) matches.sortedByDescending(BookRecord::lastOpenedAt) else matches
        when (order) {
            ShelfOrder.DEFAULT -> defaults
            ShelfOrder.TITLE -> defaults.byName(BookRecord::title)
            ShelfOrder.AUTHOR -> defaults.byName(::author)
            ShelfOrder.RECENT -> defaults.sortedByDescending(BookRecord::lastOpenedAt)
        }
    }
}

/** Page turns follow the measured viewport. A portable fraction can lie inside a one-page chapter. */
data class PageTurns(val previous: Boolean = false, val next: Boolean = false) {
    companion object {
        fun reflow(section: Int, sections: Int, pageCount: Int, viewportProgress: Double) = PageTurns(
            previous = section > 0 || pageCount > 1 && viewportProgress > 0.0,
            next = section + 1 < sections || pageCount > 1 && viewportProgress < 1.0,
        )
    }
}

fun comicSpread(index: Int, pageCount: Int, appearance: ReadingAppearance, widthDp: Int): List<Int> {
    if (pageCount <= 0) return emptyList()
    val count = appearance.columns(widthDp)
    val start = index.coerceIn(0, pageCount - 1) / count * count
    return (start until minOf(start + count, pageCount)).toList()
}

/** Portable v1 PDF progress is the last visible one-based page divided by count. */
fun resumePdfPage(progress: Double, pageCount: Int): Int =
    if (pageCount <= 0) 0 else (kotlin.math.ceil(progress.safeFraction() * pageCount - 1e-9).toInt() - 1).coerceIn(0, pageCount - 1)

fun resumeComicPage(progress: Double, pageCount: Int): Int =
    kotlin.math.round(progress.safeFraction() * maxOf(pageCount - 1, 0)).toInt()

fun resumeReflowPosition(progress: Double, chapterCount: Int): Pair<Int, Double> {
    if (chapterCount <= 0) return 0 to 0.0
    val raw = progress.safeFraction() * chapterCount
    val nearest = kotlin.math.round(raw)
    val scaled = if (kotlin.math.abs(raw - nearest) <= Math.ulp(raw)) nearest else raw
    val chapter = scaled.toInt().coerceIn(0, chapterCount - 1)
    return chapter to (scaled - chapter).coerceIn(0.0, 1.0)
}
private fun Double.safeFraction() = if(isFinite()) coerceIn(0.0, 1.0) else 0.0

enum class ReaderLayout { SCROLL, PAGE, SPREAD }
data class ReadingAppearance(
    val fontSize: Int = 20,
    val family: String = "Serif",
    val theme: String = "System",
    val layout: ReaderLayout = ReaderLayout.PAGE,
    val customBackground: String = "#fffdf7",
    val customForeground: String = "#292621",
) {
    fun columns(widthDp: Int): Int = if (layout == ReaderLayout.SPREAD && widthDp >= 700) 2 else 1
    fun validated() = copy(fontSize = fontSize.coerceIn(14, 38), family = family.takeIf { it in listOf("Serif", "Sans", "Mono") } ?: "Serif",
        customBackground = customBackground.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#fffdf7",
        customForeground = customForeground.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: "#292621")
}
