package io.github.haige120.cloudreader.core.reader

import io.github.haige120.cloudreader.core.application.resumeReflowPosition
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.net.URI
import java.util.zip.CRC32
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/** v1 stores equal-width spine coordinates. Text weighting is for presentation and user seeks only. */
class EpubProgressMap(lengths: List<Int>, val paths: List<String> = emptyList()) {
    val size = lengths.size
    private val offsets = DoubleArray(size + 1)
    init {
        require(size > 0 && (paths.isEmpty() || paths.size == size))
        for (i in lengths.indices) offsets[i + 1] = offsets[i] + lengths[i].coerceAtLeast(0)
        val total = offsets.last()
        for (i in offsets.indices) offsets[i] = if (total == 0.0) i.toDouble() / size else offsets[i] / total
    }

    fun display(portable: Double): Double {
        val (section, fraction) = resumeReflowPosition(portable, size)
        return offsets[section] + (offsets[section + 1] - offsets[section]) * fraction
    }

    fun portable(display: Double): Double {
        if (!display.isFinite()) return 0.0
        val value = display.coerceIn(0.0, 1.0)
        val end = offsets.indexOfFirst { it > value }
        if (end < 1) return 1.0
        val part = (value - offsets[end - 1]) / (offsets[end] - offsets[end - 1])
        return spineProgress(end - 1, part, size)
    }

    companion object {
        /** No media extraction. The same linear spine is used for chapter navigation and search. */
        fun read(file: File): EpubProgressMap = ZipFile(file).use { zip ->
            require(zip.size() in 1..25_000)
            val opf = zip.epubPackage()
            val paths = epubSpine(opf.first, opf.second)
            val measured = mutableMapOf<String, Int>()
            val lengths = paths.map { path ->
                measured.getOrPut(path) {
                    val size = requireNotNull(zip.getEntry(path)).size
                    require(size in 0..128L * 1024 * 1024)
                    if (size > MAX_XML) size.toInt() else bodyLength(zip.boundedBytes(path))
                }
            }
            EpubProgressMap(lengths, paths)
        }

        private fun bodyLength(bytes: ByteArray): Int {
            // Ignore external resources and reject internal entity declarations.
            if (bytes.toString(Charsets.ISO_8859_1).contains("<!ENTITY", ignoreCase = true)) return bytes.size
            var inBody = false
            var ignored = 0
            var count = 0
            val handler = object : DefaultHandler() {
                override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(ByteArrayInputStream(ByteArray(0)))
                override fun startElement(uri: String?, name: String, qName: String?, attributes: Attributes?) {
                    if (ignored > 0) { ignored++; return }
                    when (name.lowercase()) {
                        "body" -> inBody = true
                        "head", "style", "script", "svg", "template" -> ignored++
                    }
                }
                override fun endElement(uri: String?, name: String, qName: String?) {
                    if (ignored > 0) ignored-- else if (name.equals("body", true)) inBody = false
                }
                override fun characters(chars: CharArray, start: Int, length: Int) {
                    if (!inBody || ignored > 0) return
                    for (i in start until start + length) {
                        val c = chars[i]
                        if (!c.isWhitespace() && c != '\u0085' && !c.isLowSurrogate()) count++
                    }
                }
            }
            return try {
                val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
                parser.parse(bytes.inputStream(), handler)
                count
            } catch (_: Exception) { bytes.size }
        }
    }
}

fun spineProgress(chapter: Int, fraction: Double, count: Int): Double {
    if (count < 1) return 0.0
    val upper = if (chapter == count - 1) 1.0 else 1.0 - 1e-8
    val clamped = if (fraction.isFinite()) fraction.coerceIn(0.0, upper) else 0.0
    return (chapter.coerceIn(0, count - 1) + clamped) / count
}

internal const val MAX_XML = 4 * 1024 * 1024

internal fun ZipFile.boundedBytes(path: String, limit: Int = MAX_XML): ByteArray {
    val entry = requireNotNull(getEntry(path)) { "Missing publication resource." }
    require(!entry.isDirectory && entry.size in 0..limit.toLong())
    val bytes = ByteArray(entry.size.toInt())
    DataInputStream(getInputStream(entry)).use { stream ->
        stream.readFully(bytes)
        require(stream.read() == -1)
    }
    require(CRC32().apply { update(bytes) }.value == entry.crc)
    return bytes
}

internal fun ZipFile.epubPackage(): Pair<String, Document> {
    val container = xmlDocument(boundedBytes("META-INF/container.xml"))
    val path = epubPath("", container.getAllElements().first { it.tagName().substringAfter(':') == "rootfile" }.attr("full-path"))
    return path to xmlDocument(boundedBytes(path))
}

internal fun xmlDocument(bytes: ByteArray): Document =
    Jsoup.parse(bytes.inputStream(), null, "", Parser.xmlParser()).also { doc ->
        require(doc.childNodes().none { it.nodeName() == "#doctype" })
    }

private fun epubPath(base: String, href: String): String {
    val ref = URI(href.replace(" ", "%20"))
    require(!ref.isAbsolute && ref.rawAuthority == null && !ref.path.isNullOrBlank() && !ref.path.startsWith('/'))
    val path = URI(null, null, "/$base", null).resolve(ref).normalize().path.removePrefix("/")
    require(path.isNotBlank() && ".." !in path.split('/') && '\\' !in path && ':' !in path && '\u0000' !in path)
    return path
}

internal fun epubSpine(packagePath: String, doc: Document): List<String> {
    val elements = doc.getAllElements()
    val manifest = elements.filter { it.tagName().substringAfter(':') == "item" }.associateBy { it.attr("id") }
    return elements.filter { it.tagName().substringAfter(':') == "itemref" && it.attr("linear") != "no" }
        .map { ref ->
            val item = manifest[ref.attr("idref")] ?: error("The EPUB spine references a missing resource.")
            epubPath(packagePath, item.attr("href"))
        }.also { require(it.isNotEmpty()) { "This EPUB has no readable chapters." } }
}
