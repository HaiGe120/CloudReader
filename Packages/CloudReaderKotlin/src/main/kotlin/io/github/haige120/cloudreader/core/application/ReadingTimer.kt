package io.github.haige120.cloudreader.core.application

/**
 * One active reader per application. The owner calls this on its UI thread.
 * Only completed milliseconds are stored, never a start date or book contents.
 */
class ReadingTimer(
    private val load: (String) -> Long,
    private val save: (String, Long) -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val publish: (Session, Boolean?) -> Unit = { _, _ -> },
) {
    private var current: Session? = null

    fun elapsed(book: String): Long {
        val key = book.uppercase()
        return current?.takeIf { it.book == key }?.elapsed() ?: load(key).coerceAtLeast(0L)
    }

    /** A replacement reader for the same book still needs its own lifecycle. */
    inner class Session(bookId: String) {
        val book = bookId.uppercase()
        private var total = 0L
        private var started: Long? = null
        private var closed = false

        fun elapsed(): Long {
            val start = started ?: return total
            return total + (now() - start).coerceIn(0L, Long.MAX_VALUE - total)
        }

        fun resume() {
            if (closed || started != null) return
            if (current !== this) {
                current?.pause()
                total = load(book).coerceAtLeast(0L)
                current = this
            }
            started = now()
            publish(this, true)
        }

        fun checkpoint() {
            if (current === this && started != null) save(book, elapsed())
        }

        fun pause() {
            if (current !== this || started == null) return
            total = elapsed()
            started = null
            save(book, total)
            publish(this, false)
        }

        fun close() {
            closed = true
            if (current !== this) return
            total = elapsed()
            if (started != null) save(book, total)
            started = null
            current = null
            publish(this, null)
        }
    }

    companion object {
        const val CHECKPOINT_MS = 15_000L
        fun formatted(milliseconds: Long): String {
            val seconds = milliseconds.coerceAtLeast(0L) / 1000
            val minutes = seconds / 60
            val tail = (seconds % 60).toString().padStart(2, '0')
            if (minutes < 60) return "$minutes:$tail"
            return "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$tail"
        }
    }
}
