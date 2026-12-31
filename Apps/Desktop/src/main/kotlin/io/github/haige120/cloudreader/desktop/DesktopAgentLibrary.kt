package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.agent.AgentBook
import io.github.haige120.cloudreader.core.agent.AgentFailure
import io.github.haige120.cloudreader.core.agent.AgentLibrary
import io.github.haige120.cloudreader.core.model.canonicalUUID
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The adapter can select an existing book. Agents never supply file names or native locators. */
internal class DesktopAgentLibrary(
    private val repository: FileLibraryRepository,
    private val selected: () -> BookRecord?,
    private val display: (BookRecord) -> Unit,
    private val canControl: () -> Boolean,
    private val changed: () -> Unit,
) : AgentLibrary {
    private fun BookRecord.summary(): AgentBook {
        val display = if (format == BookFormat.EPUB) {
            runCatching { repository.files.epub(sourcePath.toFile()).display(progress) }.getOrDefault(progress)
        } else progress
        return AgentBook(canonicalUUID(id.value), title, display, modifiedAt, lastOpenedAt)
    }

    override suspend fun books() = withContext(Dispatchers.IO) { repository.books().map { it.summary() } }

    override fun activeBookId() = selected()?.let { canonicalUUID(it.id.value) }

    private fun readable(bookId: String): BookRecord {
        val book = repository.books().firstOrNull { it.id.value.equals(bookId, ignoreCase = true) }
            ?: throw AgentFailure("not_found")
        when (book.format) {
            BookFormat.TXT, BookFormat.PDF, BookFormat.EPUB, BookFormat.FB2, BookFormat.CBZ -> Unit
            else -> throw AgentFailure("unsupported")
        }
        if (!Files.isRegularFile(book.sourcePath, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(book.sourcePath)) {
            throw AgentFailure("unavailable")
        }
        return book
    }

    override suspend fun open(bookId: String): AgentBook {
        if (!canControl()) throw AgentFailure("unavailable")
        val book = withContext(Dispatchers.IO) {
            synchronized(repository) {
                val current = readable(bookId)
                ensureActive()
                repository.opened(current.id) ?: throw AgentFailure("not_found")
            }
        }
        display(book)
        changed()
        return withContext(Dispatchers.IO) { book.summary() }
    }

    override suspend fun move(bookId: String, fraction: Double, expectedRevision: String): AgentBook {
        if (fraction !in 0.0..1.0) throw AgentFailure("invalid_request")
        if (!canControl()) throw AgentFailure("unavailable")
        val book = withContext(Dispatchers.IO) {
            synchronized(repository) {
                val current = readable(bookId)
                ensureActive()
                if (current.modifiedAt.toString() != expectedRevision) throw AgentFailure("conflict")
                val portable = if (current.format == BookFormat.EPUB) {
                    runCatching { repository.files.epub(current.sourcePath.toFile()).portable(fraction) }
                        .getOrElse { throw AgentFailure("unavailable") }
                } else fraction
                ensureActive()
                repository.moveIfCurrent(current.id, portable, expectedRevision) ?: throw AgentFailure("conflict")
            }
        }
        // Rebuild only the matching reader. Moving another book leaves the foreground one alone.
        if (activeBookId().equals(bookId, ignoreCase = true)) display(book)
        changed()
        return withContext(Dispatchers.IO) { book.summary() }
    }
}
