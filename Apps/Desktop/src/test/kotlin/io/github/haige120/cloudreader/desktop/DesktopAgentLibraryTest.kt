package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.agent.AgentFailure
import io.github.haige120.cloudreader.core.contract.SyncCodec
import io.github.haige120.cloudreader.core.ports.RemoteObjectStore
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DesktopAgentLibraryTest {
    private class Fixture(val root: Path) {
        val data: Path = root.resolve("library")
        val repo = FileLibraryRepository(data)
        var selected: BookRecord? = null
        var edits = 0
        var available = true
        val adapter = DesktopAgentLibrary(repo, { selected }, { selected = it }, { available }, { edits++ })

        fun add(name: String): BookRecord {
            val path = Files.writeString(root.resolve(name), "abcdefghij".repeat(100))
            return (repo.importBook(path) as ImportResult.Imported).book
        }

        fun reload() = FileLibraryRepository(data).books()
    }

    private fun isolated(test: suspend Fixture.() -> Unit) {
        val root = Files.createTempDirectory("desktop-agent-test")
        try { runBlocking { Fixture(root).test() } }
        finally { root.toFile().deleteRecursively() }
    }

    private suspend fun errorCode(expected: String, operation: suspend () -> Unit) {
        try {
            operation()
            fail("Expected $expected")
        } catch (failure: AgentFailure) {
            assertEquals(expected, failure.code)
        }
    }

    @Test fun minimizedOrClosedWindowRejectsControlUntilRestored() = isolated {
        val book = add("Book.txt")
        available = false
        val original = adapter.books().single()
        errorCode("unavailable") { adapter.open(original.bookId) }
        errorCode("unavailable") { adapter.move(original.bookId, .5, original.revision) }
        assertNull(selected)
        assertEquals(book, reload().single())
        assertEquals(0, edits)
        available = true
        adapter.open(original.bookId)
        assertEquals(original.bookId, adapter.activeBookId())
    }

    @Test fun activeMoveReplacesNativeReaderAndRejectsLateCallbacks() = isolated {
        val book = add("Reading.txt")
        repo.savePosition(book.id, .2, "txt:200")
        repo.setFavorite(book.id, true)
        val summary = adapter.books().single()
        assertEquals("Reading", summary.title)
        assertEquals(book.id.value.uppercase(), summary.bookId)
        assertNull(summary.lastOpenedAt)
        assertNull(adapter.activeBookId())
        val opened = adapter.open(summary.bookId)
        assertEquals(summary.bookId, adapter.activeBookId())
        assertNotNull(opened.lastOpenedAt)
        assertEquals(200, selected!!.textOffset)
        val oldGeneration = repo.positionGeneration(book.id)
        val moved = adapter.move(opened.bookId, .8, opened.revision)
        assertTrue(moved.modifiedAt > opened.modifiedAt)
        assertNull(repo.savePosition(book.id, .21, "txt:210", oldGeneration))
        val persisted = reload().single()
        assertEquals(.8, persisted.progress, 0.0)
        assertNull(persisted.localLocation)
        assertEquals(0, persisted.textOffset)
        assertTrue(persisted.isFavorite)
        assertEquals(persisted, selected)
        assertEquals(2, edits)
        assertNotNull(repo.savePosition(book.id, .82, "txt:820", repo.positionGeneration(book.id)))
        assertEquals(.82, reload().single().progress, 0.0)
    }

    @Test fun moveDuringContentUploadSurvivesLocalInstallAndManifestPublication() = isolated {
        val book = add("Upload.txt")
        repo.savePosition(book.id, .9, "txt:900")
        val before = adapter.books().single()
        val published = mutableListOf<Double>()
        val folder = FolderObjectStore(root.resolve("shared"))
        val store = object : RemoteObjectStore by folder {
            override suspend fun write(name: String, bytes: ByteArray) {
                if (name == "manifest.json") {
                    published += SyncCodec.manifestFromJson(bytes).books.single().book.progress
                } else if (edits == 0) {
                    adapter.move(before.bookId, .2, before.revision)
                }
                folder.write(name, bytes)
            }
        }
        val status = DesktopSync(repo, root.resolve("recovery")).sync(listOf("Folder" to { store }))
        assertTrue(status, status.startsWith("Synced"))
        assertEquals(1, edits)
        assertEquals(listOf(.2, .2), published)
        val persisted = reload().single()
        assertEquals(.2, persisted.progress, 0.0)
        assertNull(persisted.localLocation)
    }

    @Test fun movingAnotherBookDoesNotNavigateOrMarkItOpened() = isolated {
        val first = add("First.txt")
        val second = add("Other.epub")
        writeEpub(second.sourcePath, listOf("A", "B", "C", "D"))
        repo.savePosition(second.id, .8, "reflow:2:0.5:100")
        val opened = adapter.open(first.id.value)
        val other = adapter.books().single { it.title == "Other" }
        val moved = adapter.move(other.bookId, .2, other.revision)
        assertEquals(opened.bookId, adapter.activeBookId())
        assertNull(moved.lastOpenedAt)
        val saved = reload().single { it.id == second.id }
        assertEquals(.2, saved.progress, 0.0)
        assertNull(saved.localLocation)
        assertEquals(second.sourcePath, saved.sourcePath)
    }

    private fun writeEpub(path: Path, chapters: List<String>) {
        java.util.zip.ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            fun entry(name: String, text: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            entry("META-INF/container.xml", "<container><rootfile full-path='OPS/b.opf'/></container>")
            val items = chapters.indices.joinToString("") { "<item id='c$it' href='$it.xhtml'/>" }
            val spine = chapters.indices.joinToString("") { "<itemref idref='c$it'/>" }
            entry("OPS/b.opf", "<package><manifest>$items</manifest><spine>$spine</spine></package>")
            chapters.forEachIndexed { i, text -> entry("OPS/$i.xhtml", "<html><body>$text</body></html>") }
        }
    }

    @Test fun epubUsesTextWeightEvenBeforeOpeningAndRejectsUnavailableMaps() = isolated {
        val book = add("Novel.epub")
        repo.savePosition(book.id, .5, "reflow:2:0:0")
        val invalid = adapter.books().single()
        assertEquals(.5, invalid.progress, 0.0)
        errorCode("unavailable") { adapter.move(invalid.bookId, .7, invalid.revision) }
        writeEpub(book.sourcePath, listOf("<img/>", "AB", "CD", "EF"))
        val listed = adapter.books().single()
        assertEquals(1.0 / 3, listed.progress, 1e-12)
        val opened = adapter.open(listed.bookId)
        assertEquals(listed.revision, opened.revision)
        val moved = adapter.move(listed.bookId, .5, opened.revision)
        assertEquals(.5, moved.progress, 1e-12)
        assertEquals(.625, reload().single().progress, 1e-12)
        errorCode("conflict") { adapter.move(listed.bookId, .2, opened.revision) }
        writeEpub(book.sourcePath, listOf("A", "A", "A", "A"))
        assertEquals(.625, adapter.books().single().progress, 1e-12)
    }

    @Test fun staleOrInvalidMovesPreserveLastCommittedReadingPosition() = isolated {
        val book = add("Book.txt")
        val old = adapter.books().single()
        repo.savePosition(book.id, .5, "txt:500")
        val current = adapter.books().single()
        errorCode("conflict") { adapter.move(old.bookId, .1, old.revision) }
        for (bad in listOf(-.2, Double.POSITIVE_INFINITY, Double.NaN, 1.001)) {
            errorCode("invalid_request") { adapter.move(current.bookId, bad, current.revision) }
        }
        assertEquals("txt:500", reload().single().localLocation)
        assertEquals(0, edits)
        val end = adapter.move(current.bookId, 1.0, current.revision)
        errorCode("conflict") { adapter.move(current.bookId, 0.0, current.revision) }
        assertEquals(1.0, reload().single().progress, 0.0)
        adapter.move(current.bookId, 0.0, end.revision)
        assertEquals(0.0, reload().single().progress, 0.0)
    }

    @Test fun unsupportedMissingAndDeletedBooksAreUnavailableForControl() = isolated {
        val unsupported = add("Archive.mobi")
        val missing = add("Missing.txt")
        Files.delete(missing.sourcePath)
        val removed = add("Deleted.txt")
        repo.remove(removed.id)
        for ((book, code) in listOf(unsupported to "unsupported", missing to "unavailable", removed to "not_found")) {
            errorCode(code) { adapter.open(book.id.value) }
            errorCode(code) { adapter.move(book.id.value, .8, book.modifiedAt.toString()) }
        }
        assertNull(selected)
        assertEquals(0, edits)
        assertTrue(reload().all { it.lastOpenedAt == null })
    }
}
