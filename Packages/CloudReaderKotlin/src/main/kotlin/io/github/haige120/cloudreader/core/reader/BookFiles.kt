package io.github.haige120.cloudreader.core.reader

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest

/** Source identity. The desktop adapter supplies the native file ID missing from Windows NIO. */
data class BookEdition(
    val key: Any?, val size: Long, val modified: FileTime, val created: FileTime, val changed: FileTime?,
) {
    // Device-only, no book path or quoted text. Use this to validate a saved reader anchor.
    val token: String get() = MessageDigest.getInstance("SHA-256").digest(toString().toByteArray()).hex()

    companion object {
        fun read(file: File): BookEdition {
            val path = file.toPath()
            val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            require(attrs.isRegularFile) { "The book is not a regular file." }
            val changed = if ("unix" in path.fileSystem.supportedFileAttributeViews()) {
                Files.getAttribute(path, "unix:ctime", NOFOLLOW_LINKS) as? FileTime
            } else null
            return BookEdition(attrs.fileKey(), attrs.size(), attrs.lastModifiedTime(), attrs.creationTime(), changed)
        }
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** Per-library, bounded cache. Only small derived values survive a read. */
class BookFiles(
    private val readEdition: (File) -> BookEdition = { BookEdition.read(it) },
    private val pdfMetadata: (File) -> BookMetadata = { BookMetadata() },
) {
    private data class Entry<T>(val edition: BookEdition, val value: T)
    private inner class Cache<T> {
        private val values = LinkedHashMap<File, Entry<T>>(16, .75f, true)
        @Synchronized fun get(file: File, load: () -> T): T {
            val edition = readEdition(file)
            values[file]?.takeIf { it.edition == edition }?.let { return it.value }
            val result = load()
            check(edition == readEdition(file)) { "A book changed while being read. Try again." }
            values[file] = Entry(edition, result)
            if (values.size > 256) values.remove(values.keys.first())
            return result
        }
        @Synchronized fun forget(file: File) { values.remove(file) }
    }

    private val hashes = Cache<String>()
    private val maps = Cache<EpubProgressMap>()
    private val metadata = Cache<BookMetadata>()
    var digestReads: Long = 0
        private set

    fun digest(file: File): String = hashes.get(file) {
        val sha = MessageDigest.getInstance("SHA-256")
        digestReads++
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val n = input.read(buffer)
                if (n < 0) break
                sha.update(buffer, 0, n)
            }
        }
        sha.digest().hex()
    }

    fun epub(file: File): EpubProgressMap = maps.get(file) { EpubProgressMap.read(file) }

    fun metadata(file: File, format: String): BookMetadata = metadata.get(file) {
        BookMetadata.read(file, format, pdfMetadata)
    }

    fun shelf(file: File, book: io.github.haige120.cloudreader.core.model.BookRecord): io.github.haige120.cloudreader.core.application.ShelfDetails {
        val author = book.author?.takeIf(String::isNotBlank) ?: runCatching { metadata(file, book.format).author }.getOrNull()
        val map = if (book.format == "epub" && book.progress > 0 && book.progress < 1)
            runCatching { epub(file) }.getOrNull() else null
        return io.github.haige120.cloudreader.core.application.ShelfDetails(author, map)
    }

    fun forget(file: File) {
        hashes.forget(file)
        maps.forget(file)
        metadata.forget(file)
    }
}
