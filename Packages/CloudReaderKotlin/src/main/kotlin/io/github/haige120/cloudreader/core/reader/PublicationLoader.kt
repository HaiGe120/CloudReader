package io.github.haige120.cloudreader.core.reader

import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.parser.Parser
import org.jsoup.safety.Safelist

data class PublicationChapter(val title: String, val file: File)
data class PreparedPublication(val root: File, val chapters: List<PublicationChapter> = emptyList(), val images: List<File> = emptyList())

/** Bounded, script-free preparation shared by Android and desktop. Imported bytes are never modified. */
object PublicationLoader {
    private const val MAX_ENTRY = 64L * 1024 * 1024
    private const val MAX_TOTAL = 1024L * 1024 * 1024
    private const val MAX_XML = 16 * 1024 * 1024
    internal val natural = Comparator<String> { a, b ->
        val x = Regex("[0-9]+|[^0-9]+").findAll(a.lowercase()).map { it.value }.toList()
        val y = Regex("[0-9]+|[^0-9]+").findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val result = if (p.first().isDigit() && q.first().isDigit()) {
                val pn = p.trimStart('0').ifEmpty { "0" }; val qn = q.trimStart('0').ifEmpty { "0" }
                pn.length.compareTo(qn.length).takeIf { it != 0 } ?: pn.compareTo(qn)
            } else p.compareTo(q)
            if (result != 0) return@Comparator result
        }
        x.size.compareTo(y.size).takeIf { it != 0 } ?: a.compareTo(b)
    }

    fun prepare(source: File, cache: File, format: String = source.extension.lowercase()): PreparedPublication {
        require(source.isFile) { "The local book is missing." }
        require(format in listOf("epub", "fb2", "cbz")) { "No reader is enabled for ${format.uppercase()}." }
        cache.mkdirs()
        val stage = File(cache, "publication-${UUID.randomUUID()}").canonicalFile
        check(stage.mkdirs()) { "Could not create reader cache." }
        try {
            return when (format) {
                "fb2" -> fb2(source, stage)
                else -> {
                    unpack(source, stage)
                    if (format == "cbz") {
                        val images = stage.walkTopDown().filter { it.isFile && it.extension.lowercase() in listOf("jpg", "jpeg", "png", "gif", "webp") }
                            .sortedWith { a, b -> natural.compare(a.relativeTo(stage).path, b.relativeTo(stage).path) }.toList()
                        require(images.isNotEmpty()) { "This comic has no supported images." }
                        PreparedPublication(stage, images = images)
                    } else epub(stage)
                }
            }
        } catch (failure: Throwable) {
            stage.deleteRecursively()
            throw failure
        }
    }

    private fun unpack(source: File, root: File) {
        var total = 0L
        ZipFile(source).use { archive ->
            require(archive.size() <= 10_000) { "The archive contains too many entries." }
            val names = HashSet<String>()
            archive.entries().asSequence().forEach { entry ->
                check(!Thread.currentThread().isInterrupted) { "Reader preparation cancelled." }
                val target = safeFile(root, entry.name)
                require(names.add(target.canonicalPath)) { "The archive contains duplicate paths." }
                require(entry.size <= MAX_ENTRY) { "An archive entry exceeds the size limit." }
                if (entry.isDirectory) { check(target.isDirectory || target.mkdirs()); return@forEach }
                check(target.parentFile.isDirectory || target.parentFile.mkdirs())
                var entryBytes = 0L
                archive.getInputStream(entry).use { input -> target.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        check(!Thread.currentThread().isInterrupted) { "Reader preparation cancelled." }
                        val count = input.read(buffer); if (count < 0) break
                        entryBytes += count; total += count
                        require(entryBytes <= MAX_ENTRY && total <= MAX_TOTAL) { "The archive expands beyond the reader limit." }
                        output.write(buffer, 0, count)
                    }
                } }
            }
        }
    }

    private fun epub(root: File): PreparedPublication {
        val encryption = File(root, "META-INF/encryption.xml")
        if (encryption.isFile) {
            val allowed = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
            require(xml(encryption).getAllElements().filter { it.tagName().substringAfter(':') == "EncryptionMethod" }.all { it.attr("Algorithm") in allowed }) { "DRM-protected EPUB resources are not supported." }
        }
        require(!File(root, "META-INF/rights.xml").isFile) { "DRM-protected EPUBs are not supported." }
        val container = xml(File(root, "META-INF/container.xml"))
        val packagePath = container.getAllElements().firstOrNull { it.tagName().substringAfter(':') == "rootfile" }?.attr("full-path")
            ?.takeIf { it.isNotBlank() } ?: error("The EPUB package is missing.")
        val packageFile = safeFile(root, packagePath)
        val packageDoc = xml(packageFile)
        val manifest = packageDoc.getAllElements().filter { it.tagName().substringAfter(':') == "item" }.associateBy { it.attr("id") }
        val chapters = packageDoc.getAllElements().filter { it.tagName().substringAfter(':') == "itemref" }.mapIndexed { index, ref ->
            val item = manifest[ref.attr("idref")] ?: error("The EPUB spine references a missing resource.")
            val resource = URI(item.attr("href").replace(" ", "%20"))
            require(!resource.isAbsolute && resource.rawAuthority == null && !resource.path.startsWith('/')) { "Invalid EPUB resource path." }
            val relative = resource.path
            val chapter = safeFile(root, packageFile.parentFile.relativeTo(root).invariantSeparatorsPath.let { if (it == "") relative else "$it/$relative" })
            require(chapter.extension.lowercase() in listOf("html", "xhtml", "htm")) { "Fixed-layout and non-HTML EPUB chapters are not supported." }
            val document = parseChapter(chapter)
            val title = document.selectFirst("h1,h2")?.text()?.takeIf { it.isNotBlank() }
                ?: document.title().takeIf { it.isNotBlank() } ?: "Chapter ${index + 1}"
            sanitize(document.body(), chapter, root, first = index == 0)
            PublicationChapter(title, chapter)
        }
        require(chapters.isNotEmpty()) { "This EPUB has no readable chapters." }
        // Notes and linked HTML outside the spine must receive the same active-content policy.
        root.walkTopDown().filter { it.isFile && it.extension.lowercase() in listOf("html", "xhtml", "htm") && chapters.none { chapter -> chapter.file == it } }
            .forEach { file -> sanitize(parseChapter(file).body(), file, root) }
        return PreparedPublication(root, chapters)
    }

    private fun fb2(source: File, root: File): PreparedPublication {
        val document = xml(source)
        val binaries = document.getAllElements().filter { it.tagName().substringAfter(':') == "binary" }
        binaries.forEachIndexed { i, binary ->
            val data = java.util.Base64.getMimeDecoder().decode(binary.text())
            require(data.size <= MAX_ENTRY) { "An FB2 image exceeds the reader limit." }
            val ext = when (binary.attr("content-type")) { "image/png" -> "png"; "image/jpeg" -> "jpg"; "image/gif" -> "gif"; else -> return@forEachIndexed }
            File(root, "image-$i.$ext").writeBytes(data)
            document.getAllElements().filter { it.tagName().substringAfter(':') == "image" }.forEach { image ->
                val href = image.attributes().firstOrNull { it.key.substringAfter(':') == "href" }?.value
                if (href == "#${binary.id()}") image.tagName("img").attr("src", "image-$i.$ext")
            }
        }
        val bodies = document.getAllElements().filter { it.tagName().substringAfter(':') == "body" }
        require(bodies.isNotEmpty()) { "The FB2 has no readable body." }
        val chapters = bodies.mapIndexed { i, body ->
            body.getAllElements().toList().forEach { element ->
                when (element.tagName().substringAfter(':')) {
                    "title" -> element.tagName("h2")
                    "section", "body", "poem", "stanza" -> element.tagName("section")
                    "subtitle" -> element.tagName("h3")
                    "emphasis" -> element.tagName("em")
                    "strong" -> element.tagName("strong")
                    "v" -> element.tagName("p")
                    "empty-line" -> element.tagName("br")
                }
                element.attributes().firstOrNull { it.key.endsWith(":href") }?.let { element.attr("href", it.value) }
            }
            val title = body.selectFirst("h2,h3")?.text()?.takeIf { it.isNotBlank() } ?: "Part ${i + 1}"
            val target = File(root, "part-$i.html")
            sanitize(body, target, root)
            PublicationChapter(title, target)
        }
        return PreparedPublication(root, chapters)
    }

    private val alignment = Regex("""(?:^|;)\s*text-align\s*:\s*(center|left|right|start|end|justify)\b""", RegexOption.IGNORE_CASE)
    private val simpleSelector = Regex("""[.#]?[a-zA-Z0-9_-]{1,100}""")

    // Retain alignment from simple heading/credit rules without forwarding author
    // CSS, URL expressions or arbitrary selectors into the desktop WebView.
    private fun retainAlignment(document: Document) {
        val rules = mutableMapOf<String, String>()
        fun value(style: String) = alignment.find(style)?.groupValues?.get(1)?.lowercase()
        for (style in document.select("style")) {
            if (style.data().length > 256 * 1024) continue
            for (rule in style.data().splitToSequence('}')) {
                val align = value(rule.substringAfter('{', "")) ?: continue
                for (selector in rule.substringBefore('{').splitToSequence(',')) {
                    val key = selector.trim()
                    if (simpleSelector.matches(key)) rules[key] = align
                }
            }
        }
        document.select("h1,h2,h3,h4,h5,h6,p,li,blockquote,div,dd").forEach { element ->
            val align = value(element.attr("style")) ?: rules["#${element.id()}"]
                ?: element.classNames().firstNotNullOfOrNull { rules[".$it"] }
                ?: rules[element.normalName()] ?: element.attr("align").lowercase()
            if (align in setOf("left","right","center","end")) element.attr("data-reader-align", align)
        }
    }

    private fun parseChapter(file: File): Document {
        val html = EpubFormatting.expandMarkers(readBounded(file.inputStream()))
        return Jsoup.parse(html, file.toURI().toString()).also(::retainAlignment)
    }

    // A one-image SVG wrapper is common in EPUB covers. Extract only the raster
    // reference, then apply the same path checks as for ordinary image elements.
    private fun flattenSvg(svg: Element) {
        val image = svg.select("image").singleOrNull() ?: return
        val src = image.attr("href").ifBlank { image.attr("xlink:href") }
        if (src.isNotBlank()) svg.replaceWith(Element("img").attr("src", src).attr("alt", svg.selectFirst("title")?.text().orEmpty()))
    }

    // Vector-only covers are converted into a non-interactive image. Rebuild
    // geometric elements only, with no external references, scripts or CSS.
    private fun vectorCover(svg: Element): String? {
        val number = Regex("""[0-9]+(?:[.][0-9]+)?""")
        val dimensions = listOf("width", "height").map { svg.attr(it).removeSuffix("px") }
        val viewBox = svg.attr("viewBox").takeIf { it.matches(Regex("""[-+.0-9eE, ]{1,120}""")) }
            ?: if (dimensions.all { it.matches(number) }) "0 0 ${dimensions.joinToString(" ")}" else return null
        val shapes = setOf("rect", "circle", "ellipse", "line", "path", "polygon", "polyline")
        val attrs = setOf("x","y","x1","x2","y1","y2","rx","ry","cx","cy","r","d","points","width","height","fill","stroke","stroke-width")
        val safeValue = Regex("""[-a-zA-Z0-9#,.+% ]+""")
        val image = Element("svg").attr("xmlns", "http://www.w3.org/2000/svg")
            .apply { attributes().put("viewBox", viewBox).put("preserveAspectRatio", "xMidYMid meet") }
        svg.getAllElements().filter { it.normalName() in shapes }.forEach { shape ->
            val element = image.appendElement(shape.normalName())
            for (attr in shape.attributes()) if (attr.key in attrs && attr.value.matches(safeValue)) element.attr(attr.key, attr.value)
        }
        if (image.childrenSize() == 0) return null
        return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(image.outerHtml().toByteArray())
    }

    private fun sanitize(body: Element, output: File, root: File, first: Boolean = false) {
        body.select("script,style,iframe,object,embed,form,link,meta,math").remove()
        body.select("svg").forEach(::flattenSvg)
        val vector = if (first && body.text().isBlank()) body.select("img,svg").singleOrNull()
            ?.takeIf { it.normalName() == "svg" }?.let(::vectorCover) else null
        body.select("svg").remove()
        val base = output.parentFile.relativeTo(root).invariantSeparatorsPath
        fun localPath(raw: String, link: Boolean): String? = runCatching {
            val uri = URI(raw.replace(" ", "%20"))
            require(!uri.isAbsolute && uri.rawAuthority == null && !uri.path.startsWith('/'))
            val target = if (link && uri.path.isEmpty()) output
                else safeFile(root, if (base.isBlank()) uri.path else "$base/${uri.path}")
            require((link && target == output) || target.isFile)
            val allowed = if (link) setOf("html", "htm", "xhtml") else setOf("jpg","jpeg","png","gif","webp","bmp")
            require(target.extension.lowercase() in allowed)
            val relative = if (link && target == output) "" else target.relativeTo(output.parentFile).invariantSeparatorsPath
            URI(null, null, relative, if (link) uri.fragment else null).toASCIIString()
        }.getOrNull()
        body.select("img[src]").forEach { img ->
            val src = localPath(img.attr("src"), link = false)
            if (src == null) img.remove() else img.attr("src", src)
        }
        body.select("a[href]").forEach { a ->
            val href = localPath(a.attr("href"), link = true)
            if (href.isNullOrBlank()) a.removeAttr("href") else a.attr("href", href)
        }
        val safe = Safelist.relaxed().addTags("section", "figure", "figcaption", "article", "aside")
            .addAttributes(":all", "id", "data-reader-align").addAttributes("a", "href", "name").addAttributes("img", "src")
            .preserveRelativeLinks(true).removeProtocols("img", "src", "http", "https")
            .removeProtocols("a", "href", "http", "https", "ftp", "mailto")
        // JavaFX serves .xhtml with the XML MIME type. Void HTML tags, named
        // entities or a lowercase doctype leave WebKit without a document root.
        val outputSettings = Document.OutputSettings().syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
        val cleaned = Jsoup.clean(body.html(), "", safe, outputSettings)
        val contents = if (vector == null) cleaned else """<img src="$vector" alt="Cover" />"""
        val isCover = first && (vector != null || body.text().isBlank() && body.select("img[src]").size == 1)
        val cover = if (isCover) " data-cloudreader-cover='true'" else ""
        output.writeText("""<!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml"><head><meta charset="utf-8" /></head><body$cover>$contents</body></html>""")
    }

    fun safeFile(root: File, name: String): File {
        require(name.isNotBlank() && !name.startsWith('/') && '\\' !in name && ':' !in name && '\u0000' !in name) { "Unsafe archive path." }
        val resolved = File(root, name).canonicalFile
        require(resolved.toPath().startsWith(root.canonicalFile.toPath()) && resolved != root.canonicalFile) { "Archive path escapes the reader cache." }
        return resolved
    }

    private fun xml(file: File) = Jsoup.parse(readBounded(file.inputStream()), "", Parser.xmlParser()).also {
        require(it.childNodes().none { node -> node.nodeName() == "#doctype" }) { "Document types are not allowed in book XML." }
    }
    private fun readBounded(input: InputStream): String = input.use {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            require(output.size() + n <= MAX_XML) { "A book chapter exceeds the reader limit." }
            output.write(buffer, 0, n)
        }
        val bytes = output.toByteArray()
        require(bytes.size <= MAX_XML) { "A book chapter exceeds the reader limit." }
        bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }
}
