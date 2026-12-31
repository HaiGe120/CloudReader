package io.github.haige120.cloudreader

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.domain.BookRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reload from Room when sync replaces the file or position, dropping transient search and scroll state. */
internal fun FragmentActivity.followRemoteMoves(id: String, invalidate: () -> Unit = {}) {
    lifecycleScope.launch {
        (application as CloudReaderApp).library.positionChanges.first { it.id == id }
        if (!isFinishing && !isDestroyed) {
            invalidate()
            recreate()
        }
    }
}

/** Readers follow the durable library favorite even after another screen or sync changes it. */
internal fun CloudReaderApp.readerFavorite(book: BookRecord) = library.books
    .map { books -> books.firstOrNull { it.id == book.id }?.isBookmarked ?: book.isBookmarked }
    .distinctUntilChanged()

internal data class PdfPageRange(val first: Int, val last: Int, val count: Int) {
    val progress: Double get() = (last + 1.0) / count
    val label: String get() = if (first == last) "${first + 1} / $count" else "${first + 1}–${last + 1} / $count"
}

internal fun pdfPageRange(page: Int, count: Int, columns: Int): PdfPageRange {
    require(count > 0 && columns in 1..2)
    val first = page.coerceIn(0, count - 1) / columns * columns
    return PdfPageRange(first, minOf(count - 1, first + columns - 1), count)
}

/** Seek addresses the start of a page. Saved progress describes its one-based end. */
internal fun seekPdfPage(value: Double, count: Int, columns: Int): Int =
    pdfPageRange((value.coerceIn(0.0, 1.0) * count).toInt(), count, columns).first

/** UTF-16 offsets use the same indexing convention as Android TextView and Kotlin String. */
internal fun validTextOffset(localLocation: String?, textLength: Int): Int? {
    if (textLength < 0 || localLocation == null) return null
    val match = Regex("^txt:(\\d+):utf16$").matchEntire(localLocation) ?: return null
    val offset = match.groupValues[1].toIntOrNull() ?: return null
    return offset.takeIf { it in 0..textLength }
}

internal fun textOffsetForProgress(progress: Double, textLength: Int): Int =
    (progress.coerceIn(0.0, 1.0) * textLength.coerceAtLeast(0)).toInt()

/** Writes only reader progress fields, resolving the current library row by [bookId]. */
internal fun interface ReaderProgressWriter {
    suspend fun write(bookId: String, progress: Double, localLocation: String)
}

/** Owns one book's pending location and debounce/flush behavior independently of its UI host. */
internal class ReaderSession(
    private val bookId: String,
    private val scope: CoroutineScope,
    private val writer: ReaderProgressWriter,
    private val debounceMillis: Long = 450,
) {
    private data class Checkpoint(val progress: Double, val localLocation: String)

    private val stateLock = Any()
    private val writeLock = Mutex()
    private var pending: Checkpoint? = null
    private var debounceJob: Job? = null
    private var generation = 0L

    fun checkpoint(progress: Double, localLocation: String) {
        synchronized(stateLock) {
            pending = Checkpoint(progress.coerceIn(0.0, 1.0), localLocation)
            val currentGeneration = ++generation
            debounceJob?.cancel()
            debounceJob = scope.launch {
                delay(debounceMillis)
                val shouldFlush = synchronized(stateLock) {
                    if (generation != currentGeneration) false
                    else {
                        debounceJob = null
                        true
                    }
                }
                if (shouldFlush) flush(cancelDebounce = false)
            }
        }
    }

    suspend fun flush(cancelDebounce: Boolean = true) {
        if (cancelDebounce) {
            synchronized(stateLock) {
                debounceJob?.cancel()
                debounceJob = null
            }
        }
        writeLock.withLock {
            val checkpoint = synchronized(stateLock) {
                pending.also { pending = null }
            }
            if (checkpoint != null) {
                try {
                    writer.write(bookId, checkpoint.progress, checkpoint.localLocation)
                } catch (failure: Throwable) {
                    synchronized(stateLock) {
                        if (pending == null) pending = checkpoint
                    }
                    throw failure
                }
            }
        }
    }
}

internal data class ReflowPosition(val chapter: Int, val fraction: Double, val sourceAnchor: Int?)

internal fun reflowPosition(location: String?, chapterCount: Int): ReflowPosition? {
    val parts = location?.split(':') ?: return null
    if (parts.size !in 3..4 || parts[0] != "reflow") return null
    val chapter = parts[1].toIntOrNull()?.takeIf { it in 0 until chapterCount } ?: return null
    val fraction = parts[2].toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return null
    val anchor = if (parts.size == 3) null else parts[3].toIntOrNull()?.takeIf { it >= 0 } ?: return null
    return ReflowPosition(chapter, fraction, anchor)
}
