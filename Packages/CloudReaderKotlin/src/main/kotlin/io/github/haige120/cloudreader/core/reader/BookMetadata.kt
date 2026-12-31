package io.github.haige120.cloudreader.core.reader

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** Optional metadata. Unreadable fields must never stop an otherwise valid import. */
data class BookMetadata(val title: String? = null, val author: String? = null, val summary: String? = null) {
    companion object {
        private val spaces = Regex("""[\s\p{Z}]+""")
        private fun clean(raw: String?, limit: Int = 250) = raw?.take(limit * 8)?.replace(spaces, " ")?.trim()
            ?.takeUnless { it.isBlank() || it.lowercase() in setOf("untitled", "unknown", "unknown author") }
            ?.take(limit)?.dropLastWhile(Char::isHighSurrogate)

        fun read(file: File, format: String, pdf: (File) -> BookMetadata = ::readPdfInfo): BookMetadata = try {
            when (format.lowercase()) {
                "epub" -> ZipFile(file).use { zip ->
                    require(zip.size() <= 25_000)
                    fields(zip.epubPackage().second, "metadata")
                }
                "fb2" -> fields(xmlDocument(prefix(file, 2 * 1024 * 1024)), "title-info")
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
        private fun fields(doc: Element, name: String): BookMetadata {
            val fields = doc.getAllElements().first { it.key == name }.children()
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

        // Android's PdfRenderer has no document-info API. Inspect only bounded header/trailer
        // regions, using the trailer's explicit Info reference or an uncompressed XMP packet.
        fun readPdfInfo(file: File): BookMetadata = RandomAccessFile(file, "r").use { input ->
            fun part(start: Long): String {
                input.seek(start)
                return ByteArray(minOf(512L * 1024, input.length() - start).toInt()).also(input::readFully)
                    .toString(Charsets.ISO_8859_1)
            }
            val first = part(0)
            if (!first.startsWith("%PDF-")) return@use BookMetadata()
            val last = if (input.length() <= first.length) first else part((input.length() - 512L * 1024).coerceAtLeast(0))
            if (last.contains("/Encrypt")) return@use BookMetadata()
            val ref = Regex("""/Info\s+(\d{1,10})\s+(\d{1,5})\s+R\b""").findAll(last).lastOrNull()
            val info = ref?.destructured?.let { (number, generation) ->
                val objectStart = Regex("""\b$number\s+$generation\s+obj\b""")
                listOf(last, first).firstNotNullOfOrNull { region ->
                    objectStart.find(region)?.let { match ->
                        region.substring(match.range.last + 1).take(16_384).substringBefore("endobj")
                    }
                }
            }.orEmpty()
            fun field(key: String): String? {
                val raw = Regex("""/$key\s*(\((?:\\.|[^()\\]|\([^()]*\))*+\)|<[0-9A-Fa-f\s]+>)""").find(info)
                    ?.groupValues?.get(1) ?: return null
                val contents = raw.drop(1).dropLast(1)
                val bytes = if (raw.startsWith('<')) contents.filterNot(Char::isWhitespace).chunked(2)
                    .map { it.padEnd(2, '0').toInt(16).toByte() }.toByteArray()
                else Regex("""\\([0-7]{1,3}|.)""").replace(contents) {
                    val escaped = it.groupValues[1]
                    escaped.toIntOrNull(8)?.toChar()?.toString() ?: when (escaped) {
                        "n", "r", "t" -> " "
                        else -> escaped
                    }
                }.toByteArray(Charsets.ISO_8859_1)
                val charset = if (bytes.size >= 2 && bytes[0].toInt() == -2 && bytes[1].toInt() == -1)
                    Charsets.UTF_16 else Charsets.ISO_8859_1
                return bytes.toString(charset)
            }
            val packet = first.substringAfter("<x:xmpmeta", "").substringBefore("</x:xmpmeta>")
            val xmp = if (packet.isBlank()) null else Jsoup.parse(("<x:xmpmeta$packet</x:xmpmeta>")
                .toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_8), "", Parser.xmlParser())
            fun dc(key: String) = xmp?.getElementsByTag("dc:$key")?.firstOrNull()?.text()
            BookMetadata(field("Title") ?: dc("title"), field("Author") ?: dc("creator"), field("Subject") ?: dc("description"))
        }
    }
}
