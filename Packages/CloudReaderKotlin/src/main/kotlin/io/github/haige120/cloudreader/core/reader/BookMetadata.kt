package io.github.haige120.cloudreader.core.reader

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** Optional metadata. Unreadable fields must never stop an otherwise valid import. */
data class BookMetadata(val title: String? = null, val author: String? = null, val summary: String? = null) {
    companion object {
        private val spaces = Regex("""[\s\p{Z}]+""")
        private fun clean(raw: String?, limit: Int = 250) = raw?.take(limit * 8)?.replace(spaces, " ")?.trim()
            ?.takeUnless { it.isBlank() || it.lowercase() in setOf("untitled", "unknown", "unknown author") }
            ?.take(limit)?.dropLastWhile(Char::isHighSurrogate)

        fun read(file: File, format: String, pdf: (File) -> BookMetadata = { BookMetadata() }): BookMetadata = try {
            when (format.lowercase()) {
                "epub" -> ZipFile(file).use { zip ->
                    require(zip.size() <= 25_000)
                    fields(zip.epubPackage().second, "metadata")
                }
                "fb2" -> fb2(xmlDocument(prefix(file, 2 * 1024 * 1024)))
                "cbz" -> ZipFile(file).use { zip ->
                    require(zip.size() <= 25_000)
                    val name = zip.entries().asSequence().first {
                        it.name.substringAfterLast('/').equals("ComicInfo.xml", true)
                    }.name
                    fields(xmlDocument(zip.boundedBytes(name)), "comicinfo")
                }
                "txt" -> {
                    val bytes = prefix(file, 8192)
                    val encoding = if (bytes.size >= 2 && (bytes[0].toInt() == -1 && bytes[1].toInt() == -2 ||
                            bytes[0].toInt() == -2 && bytes[1].toInt() == -1)) Charsets.UTF_16 else Charsets.UTF_8
                    val lines = bytes.toString(encoding).removePrefix("\uFEFF").lineSequence().take(24).toList()
                    fun value(key: String) = lines.firstNotNullOfOrNull {
                        if (it.substringBefore(':').trim().equals(key, true)) clean(it.substringAfter(':', "")) else null
                    }
                    BookMetadata(value("title"), value("author"))
                }
                "pdf" -> pdf(file).let { BookMetadata(clean(it.title), clean(it.author), clean(it.summary, 360)) }
                else -> BookMetadata()
            }
        } catch (_: Exception) { BookMetadata() }

        private fun prefix(file: File, limit: Int) = RandomAccessFile(file, "r").use { input ->
            ByteArray(minOf(input.length(), limit.toLong()).toInt()).also(input::readFully)
        }

        private val Element.key get() = tagName().substringAfter(':').lowercase()
        internal fun fb2(doc: Element) = fields(doc, "title-info")

        private fun fields(doc: Element, name: String): BookMetadata {
            val fields = doc.getAllElements().firstOrNull { it.key == name }?.children() ?: return BookMetadata()
            val names = fields.mapNotNull { element ->
                when (element.key) {
                    "creator" -> {
                        val role = element.attributes().firstOrNull { it.key.substringAfter(':') == "role" }?.value
                        if (role == null || role == "aut") clean(element.text()) else null
                    }
                    "writer" -> clean(element.text())
                    "author" -> {
                        val parts = element.children().associate { it.key to clean(it.text()) }
                        clean(listOfNotNull(parts["first-name"], parts["middle-name"], parts["last-name"]).joinToString(" "))
                            ?: parts["nickname"]
                    }
                    else -> null
                }
            }.distinct().take(16)
            val description = fields.firstOrNull { it.key in setOf("annotation", "summary", "description") }
            return BookMetadata(
                fields.firstNotNullOfOrNull { if (it.key == "title" || it.key == "book-title") clean(it.text()) else null },
                clean(names.joinToString(", ")),
                clean(description?.text()?.take(4096)?.let { Jsoup.parseBodyFragment(it).text() }, 360),
            )
        }
    }
}
