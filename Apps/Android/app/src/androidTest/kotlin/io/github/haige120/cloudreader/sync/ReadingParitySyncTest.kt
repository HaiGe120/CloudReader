package io.github.haige120.cloudreader.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.haige120.cloudreader.CloudReaderApp
import io.github.haige120.cloudreader.ReaderSessions
import io.github.haige120.cloudreader.data.CloudReaderDatabase
import io.github.haige120.cloudreader.data.LibraryRepository
import io.github.haige120.cloudreader.data.toRow
import io.github.haige120.cloudreader.domain.BookRecord
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** A new Room store, managed directory and in-memory provider per test. Never calls a live provider. */
@RunWith(AndroidJUnit4::class)
class ReadingParitySyncTest {
    private val original = BookRecord("5510B890-DB26-47F2-81D6-C07FADCB2581", "Book",
        fileName = "local.txt", format = "txt", addedAt = 1.0, progress = .2, modifiedAt = 2.0,
        localLocation = "txt:200:utf16")
    private val text = "abcdefghij".repeat(100).toByteArray()
    private class Store : RemoteBookStore {
        val objects = mutableMapOf<String, ByteArray>()
        var readContent: suspend () -> Unit = {}
        var uploadContent: suspend () -> Unit = {}
        var fail = false
        override suspend fun read(name: String): ByteArray? {
            if (name != "manifest.json") readContent()
            return objects[name]
        }
        override suspend fun write(name: String, bytes: ByteArray) {
            if (name == "manifest.json" && fail) throw IOException("Simulated offline upload")
            if (name != "manifest.json") uploadContent()
            objects[name] = bytes
        }
        fun publish(book: BookRecord, bytes: ByteArray) {
            objects[SyncCodec.bookObjectName(book)] = bytes
            val manifest = SyncManifest(books = listOf(SyncedBook(book, SyncEngine.sha256(bytes))))
            objects["manifest.json"] = SyncCodec.manifestToJson(manifest).toString().toByteArray()
        }
        fun remote() = SyncCodec.manifestFromJson(objects.getValue("manifest.json")).books.single().book
    }
    private inner class Fixture(val app: CloudReaderApp, val db: CloudReaderDatabase, val root: File) {
        val dao = db.libraryDao()
        val managed = File(root, "Books")
        var library = LibraryRepository(app, dao, managed)
        val store = Store()
        val journal = File(root, "sync-recovery-v1.json")
        suspend fun book() = library.snapshot().books.single()
        suspend fun sync(provider: Store = store, name: String = "fixture") {
            SyncEngine(app, dao, library, app.preferences, app.vault).syncOnce(provider, name, root)
        }
    }

    private fun isolated(block: suspend Fixture.() -> Unit) = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CloudReaderApp
        val root = File(app.cacheDir, "sync-parity-${UUID.randomUUID()}").also { check(it.mkdirs()) }
        val db = Room.inMemoryDatabaseBuilder(app, CloudReaderDatabase::class.java).build()
        try {
            val f = Fixture(app, db, root)
            File(f.managed, original.fileName).writeBytes(text)
            f.dao.putBook(original.toRow())
            f.block()
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    @Test fun openAndLateStopCannotUndoRemoteMoveButAnExplicitRewindWins() = isolated {
        val sessions = ReaderSessions(app.applicationScope, dao)
        val oldReader = sessions.create(original)
        library.opened(original)
        assertEquals(2.0, book().modifiedAt, 0.0)
        val recent = book().lastOpenedAt
        store.publish(original.copy(progress = .72, modifiedAt = 3.0), text)
        sync()
        oldReader.checkpoint(.21, "txt:210:utf16")
        oldReader.flush()
        assertEquals(.72, book().progress, 0.0)
        assertEquals(recent, book().lastOpenedAt)
        assertEquals(original.fileName, book().fileName)
        assertNull(book().localLocation)
        val newReader = sessions.create(book())
        newReader.checkpoint(.15, "txt:150:utf16")
        newReader.flush()
        sync()
        assertEquals(.15, store.remote().progress, 0.0)
        assertFalse(journal.exists())
        library.finish(book())
        assertNull(book().localLocation)
        assertEquals(1.0, book().progress, 0.0)
    }

    @Test fun renameAloneLeavesAnUnrelatedRemoteFavoriteIntact() = exerciseMetadataEdit(rename = true, favorite = false)
    @Test fun favoriteAloneKeepsTheRemoteTitle() = exerciseMetadataEdit(rename = false, favorite = true)
    @Test fun bothMetadataEditsKeepTheNewerRewindAcrossDestinations() = exerciseMetadataEdit(rename = true, favorite = true)

    private fun exerciseMetadataEdit(rename: Boolean, favorite: Boolean) = isolated {
        library.opened(original)
        if (rename) library.rename(original, "Edited")
        if (favorite) library.bookmark(original)
        library = LibraryRepository(app, dao, managed)
        val remote = original.copy(title = "Remote", isBookmarked = !favorite, progress = .72, modifiedAt = 3.0)
        store.publish(remote, text)
        store.fail = true
        try { sync(); fail("Expected a failed manifest write") } catch (_: IOException) {}
        assertEquals(.72, book().progress, 0.0)
        store.fail = false
        sync()
        val result = store.remote()
        assertEquals(if (rename) "Edited" else "Remote", result.title)
        assertTrue(result.isBookmarked)
        assertEquals(.72, result.progress, 0.0)
        assertNotNull(book().lastOpenedAt)

        val other = Store()
        other.publish(remote.copy(progress = .15, modifiedAt = 4.0), text)
        sync(other, "second")
        assertEquals(.15, book().progress, 0.0)
        library = LibraryRepository(app, dao, managed)
        sync()
        assertEquals(.15, store.remote().progress, 0.0)
        assertEquals(result.title, book().title)
        assertTrue(book().isBookmarked)
        library.progress(book(), .13, "txt:130:utf16")
        library.bookmark(book())
        sync()
        assertEquals(.13, store.remote().progress, 0.0)
        assertFalse(store.remote().isBookmarked)
    }

    @Test fun retryAndRestartKeepBothMetadataEditsAndIgnoreOlderProviderEcho() = isolated {
        val other = Store()
        library.rename(original, "My copy")
        sync(other, "second")
        library.bookmark(book())
        store.publish(original.copy(progress = .72, modifiedAt = 3.0), text)
        store.fail = true
        try { sync(); fail("The simulated upload must fail") } catch (_: IOException) {}
        library = LibraryRepository(app, dao, managed)
        store.fail = false
        sync(other, "second")
        sync()
        assertTrue(book().isBookmarked)
        assertEquals("My copy", book().title)
        assertEquals(.72, store.remote().progress, 0.0)
        assertEquals(.72, other.remote().progress, 0.0)
        assertNull(book().localLocation)
        assertFalse(store.objects.getValue("manifest.json").decodeToString().contains("positionRevision"))
    }

    @Test fun openDuringDownloadAndRewindDuringUploadBothKeepTheLatestLocalState() = isolated {
        val incoming = text.copyOf().apply { this[0] = 42 }
        store.publish(original.copy(progress = .72, modifiedAt = 3.0), incoming)
        store.readContent = { library.opened(book()) }
        sync()
        assertNotNull(book().lastOpenedAt)
        assertEquals(.72, book().progress, 0.0)
        assertArrayEquals(incoming, library.fileFor(book())!!.readBytes())
        val other = Store()
        other.uploadContent = { library.progress(book(), .15, "txt:150:utf16") }
        sync(other)
        assertEquals(.15, other.remote().progress, 0.0)
    }

    @Test fun sameSizeAndTimestampReplacementCannotInheritTheOldEditHistory() = isolated {
        library.rename(original, "Edited")
        sync()
        val file = requireNotNull(library.fileFor(original))
        val replacement = text.copyOf().also { it[0] = 42 }
        val stage = File(root, "replacement.txt").apply { writeBytes(replacement) }
        assertTrue(stage.setLastModified(file.lastModified()))
        assertTrue(stage.renameTo(file))
        sync()
        assertEquals(2L, library.files.digestReads)
        assertArrayEquals(replacement, store.objects.getValue(SyncCodec.bookObjectName(original)))
        val peer = Store()
        peer.publish(original.copy(progress = .72, modifiedAt = 3.0), replacement)
        sync(peer, "second")
        assertEquals(.20, book().progress, 0.0)
    }

    @Test fun oneHundredRoutineTurnsHashOnceAndEqualTimeDivergenceIsRecordedOnlyOnce() = isolated {
        sync()
        repeat(100) { i ->
            library.progress(book(), i / 100.0, "txt:${i * 10}:utf16")
            sync()
        }
        assertEquals(1L, library.files.digestReads)
        assertFalse(journal.exists())
        val current = book()
        val conflict = current.copy(progress = .10)
        store.publish(conflict, text)
        sync()
        val bytes = journal.readBytes()
        assertEquals(2, Json.parseToJsonElement(bytes.decodeToString()).jsonArray.size)
        store.publish(if (book().progress == .1) current else conflict, text)
        sync()
        assertArrayEquals(bytes, journal.readBytes())
    }
}
