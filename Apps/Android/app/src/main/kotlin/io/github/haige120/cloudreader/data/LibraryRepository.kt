package io.github.haige120.cloudreader.data

import android.content.Context
import io.github.haige120.cloudreader.PdfTextLayer
import io.github.haige120.cloudreader.core.application.BookMetadataEdits
import io.github.haige120.cloudreader.core.application.nextBookRevision
import io.github.haige120.cloudreader.core.reader.BookFiles
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import android.net.Uri
import android.provider.OpenableColumns
import io.github.haige120.cloudreader.domain.BookFormat
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.domain.BookTombstone
import io.github.haige120.cloudreader.domain.ChatRecord
import io.github.haige120.cloudreader.domain.ConversationJsonAdapter
import io.github.haige120.cloudreader.domain.ConversationTombstone
import io.github.haige120.cloudreader.domain.DemoBook
import io.github.haige120.cloudreader.domain.LibrarySnapshot
import io.github.haige120.cloudreader.domain.canonicalUUID
import io.github.haige120.cloudreader.domain.nowFoundationSeconds
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class LibraryRepository internal constructor(
    context: Context,
    private val dao: LibraryDao,
    booksDirectory: File?,
    private val fileOps: RepositoryFileOps,
) {
    constructor(context: Context, dao: LibraryDao, booksDirectory: File? = null) : this(
        context, dao, booksDirectory, RepositoryFileOps(),
    )

    private val appContext = context.applicationContext
    private val booksDir = (booksDirectory ?: File(appContext.filesDir, "CloudReader/Books")).apply { mkdirs() }

    internal val files = BookFiles { PdfTextLayer.metadata(appContext, it) }
    private val edits = BookMetadataEdits(File(booksDir, ".metadata-edits"), source = ::fileFor)
    private val moves = MutableSharedFlow<BookRecord>(extraBufferCapacity = 16)
    internal val positionChanges = moves.asSharedFlow()

    val books: Flow<List<BookRecord>> = dao.observeBooks().map { rows -> rows.map(BookRow::toDomain) }
    val conversations: Flow<List<ChatRecord>> = dao.observeConversations().map { rows ->
        rows.mapNotNull { row -> runCatching { ConversationJsonAdapter.decode(row.wireJson) }.getOrNull() }
    }

    suspend fun snapshot(): LibrarySnapshot = dao.snapshot().let { stored ->
        LibrarySnapshot(
            books = stored.books.map(BookRow::toDomain),
            bookDeletions = stored.bookDeletions.map(BookTombstoneRow::toDomain),
            conversations = stored.conversations.map { ConversationJsonAdapter.decode(it.wireJson) },
            conversationDeletions = stored.conversationDeletions.map(ConversationTombstoneRow::toDomain),
        )
    }

    fun fileFor(book: BookRecord): File? {
        if (!book.fileName.matches(Regex("[A-Za-z0-9._-]{1,160}")) || book.fileName.contains("..")) return null
        return File(booksDir, book.fileName).takeIf { it.canonicalFile.parentFile == booksDir.canonicalFile && it.isFile }
    }

    data class ImportBatch(val books: List<BookRecord>, val rejected: Int)

    suspend fun importUris(uris: List<Uri>): Pair<Int, Int> = importBooks(uris).let { it.books.size to it.rejected }

    suspend fun importBooks(uris: List<Uri>): ImportBatch = withContext(Dispatchers.IO) {
        val imported = mutableListOf<BookRecord>()
        var rejected = 0
        for (uri in uris) {
            var copiedFile: File? = null
            var committingID: String? = null
            try {
                val importContext = currentCoroutineContext()
                importContext.ensureActive()
                val displayName = appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: uri.lastPathSegment?.substringAfterLast('/')
                val format = BookFormat.fromExtension(displayName?.substringAfterLast('.', "") ?: "")
                if (format == null) { rejected++; continue }
                val id = UUID.randomUUID().toString().uppercase(Locale.ROOT)
                val fileName = "$id.${format.extension}"
                val target = File(booksDir, fileName).also { copiedFile = it }
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            importContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            importContext.ensureActive()
                            output.write(buffer, 0, read)
                        }
                    }
                }
                    ?: throw IllegalStateException("The selected file is unavailable.")
                importContext.ensureActive()
                val sourceName = displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Untitled"
                val title = sourceName.replace('_', ' ').replace('-', ' ')
                val now = nowFoundationSeconds()
                committingID = id
                val info = files.metadata(target, format.extension)
                val record = BookRecord(id, info.title ?: title, info.author, info.summary,
                    fileName = fileName, format = format.extension, addedAt = now, modifiedAt = now)
                dao.putBook(record.toRow())
                committingID = null
                imported += record
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    committingID?.let { dao.removeBook(it) }
                    copiedFile?.delete()
                }
                throw cancelled
            } catch (_: Exception) {
                copiedFile?.delete()
                rejected++
            }
        }
        ImportBatch(imported, rejected)
    }

    suspend fun seedDemoBook() = withContext(Dispatchers.IO) {
        if (dao.book(DemoBook.ID) != null || dao.bookDeletion(DemoBook.ID) != null) return@withContext
        val fileName = "demo-cloudreader-field-guide.txt"
        val out = File(booksDir, fileName)
        val createdHere = !out.exists()
        if (createdHere) appContext.assets.open("CloudReader_Field_Guide.txt").use { input -> out.outputStream().use(input::copyTo) }
        val seeded = dao.seedBookUnlessDeleted(
            BookRecord(DemoBook.ID, DemoBook.TITLE, DemoBook.AUTHOR, DemoBook.DESCRIPTION, fileName, "txt", DemoBook.ADDED_AT, modifiedAt = DemoBook.ADDED_AT).toRow(),
        )
        if (!seeded && createdHere) fileOps.delete(out)
    }

    suspend fun opened(book: BookRecord) {
        val now = nowFoundationSeconds()
        dao.updateOpened(book.id, now)
    }

    suspend fun progress(book: BookRecord, fraction: Double, localLocation: String? = book.localLocation) {
        val normalized = fraction.coerceIn(0.0, 1.0)
        dao.setProgressIfNeeded(book.id, normalized, localLocation, nowFoundationSeconds())
    }

    suspend fun rename(book: BookRecord, title: String): Boolean {
        val name = title.trim().takeIf(String::isNotBlank) ?: return false
        return dao.editBook(book.id) {
            edits.edit(it.toDomain(), title = name, now = nowFoundationSeconds()).toRow()
        } != null
    }

    suspend fun bookmark(book: BookRecord) {
        dao.editBook(book.id) {
            edits.edit(it.toDomain(), favorite = !it.isBookmarked, now = nowFoundationSeconds()).toRow()
        }
    }

    suspend fun finish(book: BookRecord) {
        dao.editBook(book.id) {
            if (it.progress == 1.0) it else it.copy(progress = 1.0, localLocation = null,
                modifiedAt = nextBookRevision(it.modifiedAt, nowFoundationSeconds()))
        }
    }

    internal suspend fun reconcileMetadata(expected: BookRecord, remote: BookRecord): BookRecord? {
        var moved = false
        val saved = dao.editBook(expected.id) {
            if (it.copy(lastOpenedAt = expected.lastOpenedAt) != expected.toRow()) return@editBook it
            val next = edits.reconcile(it.toDomain(), remote, nowFoundationSeconds())
            moved = next.progress != it.progress
            next.toRow()
        }?.toDomain()
        if (moved && saved != null) moves.emit(saved)
        return saved
    }

    internal suspend fun published(book: BookRecord, provider: String) {
        dao.editBook(book.id) { current ->
            if (current.modifiedAt == book.modifiedAt) edits.published(book, provider)
            current
        }
    }

    suspend fun remove(book: BookRecord) {
        val removed = dao.deleteBookWithTombstone(book.id, nowFoundationSeconds())
        val file = removed?.toDomain()?.let(::fileFor) ?: managedFileFor(book.fileName)
        edits.forget(book.id)
        file?.let(files::forget)
        if (file != null && file.exists() && !fileOps.delete(file)) {
            throw IOException("The book was removed from the library, but its file could not be deleted.")
        }
    }

    suspend fun saveChat(chat: ChatRecord) {
        val old = dao.allConversations().firstOrNull { it.id == chat.id }?.let { ConversationJsonAdapter.decode(it.wireJson) }
        val normalized = chat.copy(
            title = chat.messages.firstOrNull { it.role == "user" }?.text?.replace('\n', ' ')?.take(64) ?: chat.title,
            createdAt = old?.createdAt ?: chat.createdAt,
            modifiedAt = nowFoundationSeconds(),
        )
        dao.clearConversationDeletion(chat.id)
        dao.putConversation(ConversationRow(normalized.id, ConversationJsonAdapter.encode(normalized).toString(), normalized.modifiedAt))
    }

    suspend fun removeChat(chat: ChatRecord) {
        dao.removeConversation(chat.id)
        dao.putConversationDeletion(ConversationTombstone(chat.id, nowFoundationSeconds()).toRow())
    }

    suspend fun installSyncedBook(
        book: BookRecord,
        bytes: ByteArray,
        expectedCurrent: BookRecord? = null,
        allowEqualTimeReplacement: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val format = BookFormat.fromExtension(book.format) ?: throw IllegalArgumentException("Unsupported book format")
        val safeID = canonicalUUID(book.id)
        val expectedRow = dao.book(safeID)
        val current = expectedRow?.toDomain()
        if (current != null && current.modifiedAt > book.modifiedAt) return@withContext false
        if (current != null && current.modifiedAt == book.modifiedAt && !allowEqualTimeReplacement) return@withContext false
        if (expectedCurrent != null && current?.copy(lastOpenedAt = expectedCurrent.lastOpenedAt) != expectedCurrent) return@withContext false
        if (allowEqualTimeReplacement && (expectedCurrent == null || current?.modifiedAt != book.modifiedAt)) return@withContext false
        val tombstone = dao.bookDeletion(safeID)
        if (tombstone != null && tombstone.deletedAt >= book.modifiedAt) return@withContext false

        val sameContent = current?.localLocation != null && current.format == book.format &&
            current.progress == book.progress && fileFor(current)?.matchesContent(bytes) == true
        val name = "sync-$safeID-${UUID.randomUUID()}.${format.extension}"
        val stage = File(booksDir, ".$name.tmp")
        val target = File(booksDir, name)
        var databaseCommitted = false
        try {
            FileOutputStream(stage).use { output -> output.write(bytes); output.fd.sync() }
            if (!fileOps.rename(stage, target)) throw IOException("Could not commit the downloaded book file.")
            val updated = book.copy(id = safeID, fileName = name, localLocation = null).toRow()
            val committed = dao.installSyncedBookIfUnchanged(updated, expectedRow, allowEqualTimeReplacement, sameContent)
            if (!committed) {
                if (target.exists() && !fileOps.delete(target)) throw IOException("The stale downloaded file could not be cleaned up.")
                return@withContext false
            }
            databaseCommitted = true
            current?.let(::fileFor)?.let { old ->
                files.forget(old)
                if (old.exists()) fileOps.delete(old)
            }
            if (current != null) {
                dao.book(safeID)?.toDomain()?.let { moves.emit(it) }
            }
            true
        } catch (error: Throwable) {
            if (!databaseCommitted && target.exists() && !fileOps.delete(target)) {
                error.addSuppressed(IOException("The uncommitted downloaded file could not be removed."))
            }
            if (stage.exists() && !fileOps.delete(stage)) {
                error.addSuppressed(IOException("The staged downloaded file could not be removed."))
            }
            throw error
        }
    }

    /** Only after the local digest has matched. Recency does not invalidate an in-flight update. */
    suspend fun updateSyncedBookMetadata(book: BookRecord, expectedCurrent: BookRecord): Boolean = withContext(Dispatchers.IO) {
        val id = canonicalUUID(book.id)
        val expectedRow = dao.book(id) ?: return@withContext false
        if (expectedRow.toDomain().copy(lastOpenedAt = expectedCurrent.lastOpenedAt) != expectedCurrent ||
            expectedCurrent.modifiedAt > book.modifiedAt) return@withContext false
        val tombstone = dao.bookDeletion(id)
        if (tombstone != null && tombstone.deletedAt >= book.modifiedAt) return@withContext false
        val committed = dao.updateSyncedBookMetadataIfUnchanged(book.copy(
            id = id, fileName = expectedCurrent.fileName, localLocation = null,
        ).toRow(), expectedRow)
        if (committed && expectedRow.progress != book.progress) dao.book(id)?.toDomain()?.let { moves.emit(it) }
        committed
    }

    suspend fun applyDeletion(tombstone: BookTombstone) {
        val id = canonicalUUID(tombstone.bookID)
        val removed = dao.applyBookTombstone(tombstone.copy(bookID = id).toRow())
        val file = removed?.toDomain()?.let(::fileFor)
        if (removed != null) edits.forget(id)
        file?.let(files::forget)
        if (file != null && file.exists() && !fileOps.delete(file)) {
            throw IOException("The remote deletion was recorded, but the local book file could not be deleted.")
        }
    }

    private fun managedFileFor(name: String): File? {
        if (!name.matches(Regex("[A-Za-z0-9._-]{1,160}")) || name.contains("..")) return null
        return File(booksDir, name).takeIf { it.canonicalFile.parentFile == booksDir.canonicalFile }
    }
}

internal data class RepositoryFileOps(
    val rename: (File, File) -> Boolean = { source, target -> source.renameTo(target) },
    val delete: (File) -> Boolean = File::delete,
)


// Compare in bounded chunks without allocating a second full copy of a large book.
private fun File.matchesContent(incoming: ByteArray): Boolean {
    if (length() != incoming.size.toLong()) return false
    return inputStream().use { input ->
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        var offset = 0
        while (offset < incoming.size) {
            val count = input.read(chunk, 0, minOf(chunk.size, incoming.size - offset))
            if (count <= 0) return@use false
            for (i in 0 until count) if (chunk[i] != incoming[offset + i]) return@use false
            offset += count
        }
        input.read() == -1
    }
}
