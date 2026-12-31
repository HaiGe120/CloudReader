package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.contract.SyncCodec
import io.github.haige120.cloudreader.core.contract.SyncManifest
import io.github.haige120.cloudreader.core.ports.RemoteObjectStore
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadingParitySyncTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get() = tmp.root.toPath()
    private val journal get() = root.resolve("recovery.jsonl")
    private val library get() = root.resolve("local")

    private class Store : RemoteObjectStore {
        val objects = mutableMapOf<String, ByteArray>()
        var beforeRead: () -> Unit = {}
        var beforeWrite: () -> Unit = {}
        var fail = false
        override suspend fun read(name: String): ByteArray? {
            if (name != "manifest.json") beforeRead()
            return objects[name]
        }
        override suspend fun write(name: String, bytes: ByteArray) {
            if (name == "manifest.json" && fail) throw IOException("simulated offline upload")
            if (name != "manifest.json") beforeWrite()
            objects[name] = bytes
        }
        override fun close() {}
        fun publish(value: SyncManifest) { objects["manifest.json"] = SyncCodec.manifestToBytes(value) }
        fun remote() = SyncCodec.manifestFromJson(objects.getValue("manifest.json")).books.single().book
    }

    private fun fixture(): Pair<FileLibraryRepository, BookRecord> {
        val repo = FileLibraryRepository(library)
        val source = Files.writeString(root.resolve("original.txt"), "Title: River\nAuthor: Snow\n" + "Reading ".repeat(100))
        val record = (repo.importBook(source) as ImportResult.Imported).book
        assertEquals("River", record.title)
        assertEquals("Snow", record.author)
        assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(record.sourcePath))
        return repo to requireNotNull(repo.savePosition(record.id, .20, "txt:100"))
    }

    private suspend fun FileLibraryRepository.sync(store: Store, name: String = "fixture") {
        val result = DesktopSync(this, journal).sync(listOf(name to { store }))
        assertTrue(result, result.startsWith("Synced"))
    }

    @Test fun newestProgressSurvivesOpenAndDelayedSavesAndRewindWins() = runBlocking {
        val (repo, original) = fixture()
        val generation = repo.positionGeneration(original.id)
        val remote = repo.manifest()
        val opened = repo.opened(original.id)!!
        assertEquals(original.modifiedAt, opened.modifiedAt, 0.0)
        val store = Store()
        store.publish(remote.copy(books = remote.books.map {
            it.copy(book = it.book.copy(progress = .72, modifiedAt = Math.nextUp(original.modifiedAt)))
        }))
        repo.sync(store)
        assertNull(repo.savePosition(original.id, .21, "txt:102", generation))
        val saved = repo.books().single()
        assertEquals(.72, saved.progress, 0.0)
        assertEquals(opened.lastOpenedAt, saved.lastOpenedAt)
        assertNull(saved.localLocation)
        repo.savePosition(original.id, .15, "txt:45", repo.positionGeneration(original.id))
        repo.sync(store)
        assertEquals(.15, store.remote().progress, 0.0)
        assertFalse(Files.exists(journal))
        repo.finish(original.id)
        assertEquals(1.0, repo.books().single().progress, 0.0)
        assertNull(repo.books().single().localLocation)
    }

    @Test fun renamedFavoriteKeepsRemoteProgressAfterFailedPublishRestartAndSecondDestination() = runBlocking {
        val (repo, book) = fixture()
        val initial = repo.manifest()
        val store = Store()
        store.publish(initial.copy(books = initial.books.map {
            it.copy(book = it.book.copy(progress = .72, modifiedAt = Math.nextUp(book.modifiedAt)))
        }))
        val other = Store()
        repo.rename(book.id, "My copy")
        repo.sync(other, "second")
        repo.setFavorite(book.id, true)
        store.fail = true
        val result = DesktopSync(repo, journal).sync(listOf("fixture" to { store }))
        assertTrue(result, result.contains("simulated offline upload"))
        assertEquals(.72, repo.books().single().progress, 0.0)
        val reopened = FileLibraryRepository(library)
        store.fail = false
        reopened.sync(other, "second")
        reopened.sync(store)
        for (provider in listOf(store, other)) {
            val remote = provider.remote()
            assertEquals("My copy", remote.title)
            assertEquals("Snow", remote.author)
            assertTrue(remote.isBookmarked)
            assertEquals(.72, remote.progress, 0.0)
            assertFalse(provider.objects.getValue("manifest.json").decodeToString().contains("positionRevision"))
        }
    }

    @Test fun transferRechecksLocalStateAndDoesNotOverwriteANewerPosition() = runBlocking {
        val (repo, book) = fixture()
        val store = Store()
        var changed = false
        store.beforeWrite = {
            if (!changed) {
                changed = true
                repo.savePosition(book.id, .15, "txt:15")
            }
        }
        repo.sync(store)
        assertTrue(changed)
        assertEquals(.15, store.remote().progress, 0.0)
        val incoming = "New remote edition".toByteArray()
        val remote = repo.manifest()
        store.publish(remote.copy(books = remote.books.map {
            it.copy(sha256 = digest(incoming), book = it.book.copy(progress = .72, modifiedAt = it.book.modifiedAt + 1))
        }))
        store.objects[SyncCodec.bookObjectName(book.portable())] = incoming
        store.beforeRead = { repo.opened(book.id) }
        repo.sync(store)
        val updated = repo.books().single()
        assertNotNull(updated.lastOpenedAt)
        assertEquals(.72, updated.progress, 0.0)
        assertNull(updated.localLocation)
        assertArrayEquals(incoming, Files.readAllBytes(updated.sourcePath))
    }

    @Test fun aHundredTurnsDoNotRehashOrCreateRecoveryButEqualTimeConflictIsDurable() = runBlocking {
        val (repo, book) = fixture()
        val store = Store()
        repo.sync(store)
        repeat(100) { i ->
            repo.savePosition(book.id, i / 100.0, "txt:$i")
            repo.sync(store)
        }
        assertEquals(1L, repo.files.digestReads)
        assertFalse(Files.exists(journal))
        val current = repo.manifest()
        val other = current.copy(books = current.books.map { it.copy(book = it.book.copy(progress = .1)) })
        store.publish(other)
        repo.sync(store)
        assertEquals(2, Files.readAllLines(journal).size)
        val saved = Files.readAllBytes(journal)
        val before = Files.readAttributes(journal, BasicFileAttributes::class.java)
        store.publish(if (repo.books().single().progress == .1) current else other)
        repo.sync(store)
        val after = Files.readAttributes(journal, BasicFileAttributes::class.java)
        assertArrayEquals(saved, Files.readAllBytes(journal))
        assertEquals(before.fileKey(), after.fileKey())
        assertEquals(before.lastModifiedTime(), after.lastModifiedTime())
    }
}
