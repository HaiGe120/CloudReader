package io.github.haige120.cloudreader

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.github.haige120.cloudreader.core.agent.AgentFailure
import io.github.haige120.cloudreader.data.BookRow
import io.github.haige120.cloudreader.data.CloudReaderDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AgentCheckpointTest {
    private val book = BookRow("11111111-1111-1111-1111-111111111111", "Sample",
        fileName = "local.txt", format = "txt", addedAt = 1.0, progress = .2,
        localLocation = "txt:200:utf16", modifiedAt = 9e9, isBookmarked = true)

    @Test fun pendingCheckpointConflictsAndOldOnStopCannotUndoACorrectedMove() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, CloudReaderDatabase::class.java).build()
        try {
            val dao = database.libraryDao()
            dao.putBook(book)
            val sessions = ReaderSessions(this, dao)
            val reader = sessions.create(book.id)
            reader.checkpoint(.3, "txt:300:utf16")
            try {
                sessions.move(book.id, .8, book.modifiedAt.toString())
                fail("Older agent request must conflict with a pending scroll")
            } catch (e: AgentFailure) { assertEquals("conflict", e.code) }
            val latest = requireNotNull(dao.book(book.id))
            assertEquals(.3, latest.progress, 0.0)
            assertTrue(latest.modifiedAt > book.modifiedAt)
            val moved = sessions.move(book.id, .8, latest.modifiedAt.toString())
            assertTrue(moved.modifiedAt > latest.modifiedAt)
            assertTrue(moved.isBookmarked)
            assertNull(moved.localLocation)
            reader.checkpoint(.32, "txt:320:utf16")
            reader.flush()
            assertEquals(.8, requireNotNull(dao.book(book.id)).progress, 0.0)
            val reopened = sessions.create(book.id)
            reopened.checkpoint(.81, "txt:810:utf16")
            reopened.flush()
            assertEquals("txt:810:utf16", requireNotNull(dao.book(book.id)).localLocation)
        } finally { database.close() }
    }
}
