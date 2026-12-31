package io.github.haige120.cloudreader.core.application

import io.github.haige120.cloudreader.core.model.BookRecord

enum class AppDestination(val label: String) { LIBRARY("Library"), ASSISTANT("Ask AI"), SETTINGS("Settings") }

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
) {
    private val terms = query.folded().split(Regex("""[\s\p{Z}]+""")).filter(String::isNotEmpty)
    val ordered = books.sortedWith(compareByDescending<BookRecord> { it.addedAt }.thenBy { it.id })
    val continuing = ordered.filter { it.lastOpenedAt != null }.maxByOrNull { it.lastOpenedAt!! }
    fun author(book: BookRecord) = book.author?.takeIf(String::isNotBlank) ?: details[book.id]?.author
    fun percentage(book: BookRecord) = if (book.format == "epub" && book.progress > 0 && book.progress < 1)
        details[book.id]?.map?.display(book.progress) else book.progress

    val visible = ordered.filter { book ->
        if (!filter.includes(book)) return@filter false
        if (terms.isEmpty()) return@filter true
        val title = book.title.folded()
        val author = author(book).orEmpty().folded()
        terms.all { title.contains(it) || author.contains(it) }
    }.let { if (filter == ShelfFilter.READING) it.sortedByDescending(BookRecord::lastOpenedAt) else it }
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
