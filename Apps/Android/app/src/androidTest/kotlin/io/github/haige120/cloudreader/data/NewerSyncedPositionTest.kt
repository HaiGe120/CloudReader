package io.github.haige120.cloudreader.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.textOffsetForProgress
import io.github.haige120.cloudreader.validTextOffset
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NewerSyncedPositionTest {
    private val text = "abcdefghij".repeat(100).toByteArray()
    private val local = BookRecord(
        id = "C4D7A012-5B5F-4A42-9D39-83A1421A9657", title = "Book",
        fileName = "local.txt", format = "txt", addedAt = 1.0, modifiedAt = 2.0,
        progress = 0.20, localLocation = "txt:200:utf16",
    )

    @Test fun newerProgressReopensAtEightHundredInsteadOfOldOffsetTwoHundred() = withBook {
        val remote = local.copy(progress = 0.80, modifiedAt = 3.0, localLocation = null)
        assertTrue(installSyncedBook(remote, text))
        val saved = snapshot().books.single()
        val length = requireNotNull(fileFor(saved)).readText().length
        assertEquals(0.80, saved.progress, 0.0)
        val offset = validTextOffset(saved.localLocation, length) ?: textOffsetForProgress(saved.progress, length)
        assertEquals(800, offset)
        assertNull(saved.localLocation)
    }

    @Test fun movingBackInAnEpubDropsTheOldReadiumLocator() {
        val epub = local.copy(
            fileName = "local.epub", format = "epub", progress = 0.80,
            localLocation = """readium:{"href":"chapter.xhtml","type":"application/xhtml+xml","locations":{"totalProgression":0.8}}""",
        )
        withBook(epub) {
            val remote = epub.copy(progress = 0.20, modifiedAt = 3.0, localLocation = null)
            assertTrue(installSyncedBook(remote, text))
            val saved = snapshot().books.single()
            assertEquals(0.20, saved.progress, 0.0)
            assertNull(saved.localLocation)
        }
    }

    @Test fun equalTimeMetadataWinnerWithChangedPositionKeepsTheFileAndDropsTheOffset() = withBook {
        val remote = local.copy(fileName = "remote.txt", progress = 0.0, localLocation = null)
        assertTrue(updateSyncedBookMetadata(remote, local))
        val saved = snapshot().books.single()
        assertEquals(local.fileName, saved.fileName)
        assertEquals(0.0, saved.progress, 0.0)
        assertNull(saved.localLocation)
        assertArrayEquals(text, requireNotNull(fileFor(saved)).readBytes())
    }

    @Test fun metadataAndNewerRevisionWithUnchangedTextAndPositionKeepTheExactOffset() = withBook {
        val renamed = local.copy(title = "Renamed", localLocation = null)
        assertTrue(updateSyncedBookMetadata(renamed, local))
        assertEquals(local.localLocation, snapshot().books.single().localLocation)

        val favorite = renamed.copy(isBookmarked = true, modifiedAt = 3.0)
        assertTrue(installSyncedBook(favorite, text))
        val saved = snapshot().books.single()
        assertTrue(saved.isBookmarked)
        assertEquals(local.localLocation, saved.localLocation)
    }

    @Test fun replacingBytesAtUnchangedProgressInvalidatesTheOffsetEvenAtEqualLength() = withBook {
        val replacement = text.copyOf().apply { this[0] = 'z'.code.toByte() }
        val remote = local.copy(modifiedAt = 3.0, localLocation = null)
        assertTrue(installSyncedBook(remote, replacement))
        val saved = snapshot().books.single()
        assertEquals(local.progress, saved.progress, 0.0)
        assertNull(saved.localLocation)
        assertArrayEquals(replacement, requireNotNull(fileFor(saved)).readBytes())
    }

    private fun withBook(book: BookRecord = local, test: suspend LibraryRepository.() -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val books = File(context.cacheDir, "synced-position-${System.nanoTime()}").apply { check(mkdirs()) }
        val db = Room.inMemoryDatabaseBuilder(context, CloudReaderDatabase::class.java).build()
        try {
            File(books, book.fileName).writeBytes(text)
            db.libraryDao().putBook(book.toRow())
            LibraryRepository(context, db.libraryDao(), books).test()
        } finally {
            db.close()
            books.deleteRecursively()
        }
    }
}
