package io.github.haige120.cloudreader.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import io.github.haige120.cloudreader.core.application.nextBookRevision
import io.github.haige120.cloudreader.core.application.latestOpen
import io.github.haige120.cloudreader.domain.ChatMessage
import io.github.haige120.cloudreader.domain.ConversationJsonAdapter
import io.github.haige120.cloudreader.domain.nowFoundationSeconds

// A device anchor describes one position in one edition. Never import a peer's locator.
private fun BookRow.anchorFor(incoming: BookRow): String? =
    localLocation?.takeIf { format == incoming.format && progress == incoming.progress }

@Dao
interface LibraryDao {
    @Query("SELECT * FROM books ORDER BY addedAt DESC") fun observeBooks(): Flow<List<BookRow>>
    @Query("SELECT * FROM books") suspend fun allBooks(): List<BookRow>
    @Query("SELECT * FROM books WHERE id = :id LIMIT 1") suspend fun book(id: String): BookRow?
    @Query("SELECT * FROM book_deletions WHERE bookID = :id LIMIT 1") suspend fun bookDeletion(id: String): BookTombstoneRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putBook(book: BookRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putBooks(books: List<BookRow>)
    @Query("DELETE FROM books WHERE id = :id") suspend fun removeBook(id: String)
    @Transaction
    suspend fun updateOpened(id: String, openedAt: Double) {
        val current = book(id) ?: return
        putBook(current.copy(lastOpenedAt = openedAt))
    }
    @Query("UPDATE books SET progress = :progress, localLocation = :localLocation, modifiedAt = :modifiedAt WHERE id = :id")
    suspend fun updateProgressFields(id: String, progress: Double, localLocation: String?, modifiedAt: Double): Int
    @Query("SELECT * FROM book_deletions") suspend fun bookDeletions(): List<BookTombstoneRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putBookDeletion(item: BookTombstoneRow)
    @Query("DELETE FROM book_deletions WHERE bookID = :id") suspend fun clearBookDeletion(id: String)

    /** A metadata edit, including its provenance, is based on the current durable row. */
    @Transaction
    suspend fun editBook(id: String, update: (BookRow) -> BookRow): BookRow? {
        val current = book(id) ?: return null
        val changed = update(current)
        if (changed != current) putBook(changed)
        return changed
    }

    @Transaction
    suspend fun setProgressIfNeeded(
        id: String, progress: Double, localLocation: String?, modifiedAt: Double,
        expectedProgress: Double? = null, expectedFile: String? = null,
    ): Boolean {
        val current = book(id) ?: return false
        if (expectedProgress != null && (expectedProgress != current.progress || expectedFile != current.fileName)) return false
        if (progress == current.progress && localLocation == current.localLocation) return true
        val revision = if (progress == current.progress) current.modifiedAt else nextBookRevision(current.modifiedAt, modifiedAt)
        return updateProgressFields(id, progress, localLocation, revision) > 0
    }

    @Transaction
    suspend fun moveIfCurrent(id: String, fraction: Double, revision: String, now: Double): BookRow? {
        require(fraction in 0.0..1.0)
        val current = book(id) ?: return null
        if (current.modifiedAt.toString() != revision) return null
        val next = nextBookRevision(current.modifiedAt, now)
        if (updateProgressFields(id, fraction, null, next) != 1) return null
        return current.copy(progress = fraction, localLocation = null, modifiedAt = next)
    }

    @Transaction
    suspend fun seedBookUnlessDeleted(row: BookRow): Boolean {
        if (bookDeletion(row.id) != null) return false
        if (book(row.id) == null) putBook(row)
        return true
    }

    @Transaction
    suspend fun deleteBookWithTombstone(id: String, deletedAt: Double): BookRow? {
        val previous = bookDeletion(id)
        val tombstone = when {
            previous == null -> BookTombstoneRow(id, deletedAt)
            previous.deletedAt >= deletedAt -> previous
            else -> previous.copy(deletedAt = deletedAt)
        }
        if (previous == null || previous.deletedAt < deletedAt) putBookDeletion(tombstone)
        val current = book(id)
        removeBook(id)
        return current
    }

    @Transaction
    suspend fun applyBookTombstone(tombstone: BookTombstoneRow): BookRow? {
        val previous = bookDeletion(tombstone.bookID)
        val winning = previous?.takeIf { it.deletedAt >= tombstone.deletedAt } ?: tombstone
        if (previous == null || previous.deletedAt < tombstone.deletedAt) putBookDeletion(winning)
        val current = book(tombstone.bookID)
        if (current != null && current.modifiedAt <= winning.deletedAt) {
            removeBook(tombstone.bookID)
            return current
        }
        return null
    }

    /** Commit only against the row whose file was compared before staging the download. */
    @Transaction
    suspend fun installSyncedBookIfUnchanged(
        row: BookRow, expectedCurrent: BookRow?, allowEqualTime: Boolean, sameContent: Boolean,
    ): Boolean {
        val latest = book(row.id)
        if (latest?.copy(lastOpenedAt = expectedCurrent?.lastOpenedAt) != expectedCurrent) return false
        if (expectedCurrent != null && (row.modifiedAt < expectedCurrent.modifiedAt ||
            row.modifiedAt == expectedCurrent.modifiedAt && !allowEqualTime)) return false
        val tombstone = bookDeletion(row.id)
        if (tombstone != null && tombstone.deletedAt >= row.modifiedAt) return false
        putBook(row.copy(localLocation = if (sameContent) expectedCurrent?.anchorFor(row) else null,
            lastOpenedAt = latestOpen(row.lastOpenedAt, latest?.lastOpenedAt)))
        clearBookDeletion(row.id)
        return true
    }

    @Transaction
    suspend fun updateSyncedBookMetadataIfUnchanged(row: BookRow, expectedCurrent: BookRow): Boolean {
        val latest = book(row.id) ?: return false
        if (latest.copy(lastOpenedAt = expectedCurrent.lastOpenedAt) != expectedCurrent ||
            row.modifiedAt < expectedCurrent.modifiedAt || row.format != expectedCurrent.format) return false
        val tombstone = bookDeletion(row.id)
        if (tombstone != null && tombstone.deletedAt >= row.modifiedAt) return false
        putBook(row.copy(fileName = latest.fileName, localLocation = latest.anchorFor(row),
            lastOpenedAt = latestOpen(latest.lastOpenedAt, row.lastOpenedAt)))
        clearBookDeletion(row.id)
        return true
    }

    @Query("SELECT * FROM conversations ORDER BY modifiedAt DESC") fun observeConversations(): Flow<List<ConversationRow>>
    @Query("SELECT * FROM conversations") suspend fun allConversations(): List<ConversationRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putConversation(conversation: ConversationRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putConversations(conversations: List<ConversationRow>)
    @Query("DELETE FROM conversations WHERE id = :id") suspend fun removeConversation(id: String)
    @Query("SELECT * FROM conversation_deletions") suspend fun conversationDeletions(): List<ConversationTombstoneRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putConversationDeletion(item: ConversationTombstoneRow)
    @Query("DELETE FROM conversation_deletions WHERE conversationID = :id") suspend fun clearConversationDeletion(id: String)

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun conversation(id: String): ConversationRow?

    // A sync may edit or delete the conversation while its provider is responding.
    @Transaction
    suspend fun appendReply(id: String, reply: ChatMessage) {
        val row = conversation(id) ?: return
        val current = ConversationJsonAdapter.decode(row.wireJson)
        if (current.messages.any { it.id == reply.id }) return
        val updated = current.copy(messages = current.messages + reply, modifiedAt = nowFoundationSeconds())
        putConversation(ConversationRow(id, ConversationJsonAdapter.encode(updated).toString(), updated.modifiedAt))
    }

    @Transaction
    suspend fun snapshot(): StoredLibrarySnapshot = StoredLibrarySnapshot(
        books = allBooks(),
        bookDeletions = bookDeletions(),
        conversations = allConversations(),
        conversationDeletions = conversationDeletions(),
    )
}

data class StoredLibrarySnapshot(
    val books: List<BookRow>,
    val bookDeletions: List<BookTombstoneRow>,
    val conversations: List<ConversationRow>,
    val conversationDeletions: List<ConversationTombstoneRow>,
)

@Database(
    entities = [BookRow::class, BookTombstoneRow::class, ConversationRow::class, ConversationTombstoneRow::class],
    version = 1,
    exportSchema = true,
)
abstract class CloudReaderDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    companion object {
        @Volatile private var instance: CloudReaderDatabase? = null
        fun get(context: Context): CloudReaderDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context, CloudReaderDatabase::class.java, "cloudreader.db")
                .build().also { instance = it }
        }
    }
}
