package io.github.haige120.cloudreader.core

import io.github.haige120.cloudreader.core.reader.PublicationLoader
import io.github.haige120.cloudreader.core.reader.EpubFormatting
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

class PublicationLoaderTest {
    private fun archive(entries: Map<String,String>, extension: String = "epub"): java.io.File {
        val source = Files.createTempFile("publication", ".$extension").toFile()
        ZipOutputStream(source.outputStream()).use { zip -> entries.forEach { (name,text) -> zip.putNextEntry(ZipEntry(name));zip.write(text.toByteArray());zip.closeEntry() } }
        return source
    }
    @Test fun epubFollowsSpineAndRemovesActiveAndRemoteContent() {
        val source=archive(mapOf(
            "META-INF/container.xml" to "<container><rootfiles><rootfile full-path='OPS/package.opf'/></rootfiles></container>",
            "OPS/package.opf" to "<package><manifest><item id='one' href='one.xhtml'/><item id='two' href='two.xhtml'/></manifest><spine><itemref idref='two'/><itemref idref='one'/></spine></package>",
            "OPS/one.xhtml" to "<html><body><h1>One</h1><p>Chapter one.</p></body></html>",
            "OPS/two.xhtml" to "<html><body><h1>Two</h1><p>Before <strong>bold</strong> after.</p><script>fetch('https://example.com')</script><img src='https://example.com/tracker.png'/><a href='file:///etc/passwd'>Unsafe</a></body></html>"))
        val original=source.readBytes()
        val prepared=PublicationLoader.prepare(source,Files.createTempDirectory("reader-cache").toFile())
        try {
            assertEquals(listOf("Two","One"),prepared.chapters.map{it.title})
            val html=prepared.chapters.first().file.readText()
            assertTrue(html.contains("Before <strong>bold</strong> after."))
            assertFalse(html.contains("<script"));assertFalse(html.contains("tracker.png"));assertFalse(html.contains("file:///etc"))
            assertArrayEquals(original,source.readBytes())
        } finally { prepared.root.deleteRecursively();source.delete() }
    }
    @Test fun rejectsTraversalAndCleansTheFailedPreparation() {
        val source=archive(mapOf("../outside.txt" to "unsafe"))
        val cache=Files.createTempDirectory("reader-cache").toFile()
        try { PublicationLoader.prepare(source,cache);fail("Traversal must fail") } catch(_:IllegalArgumentException) { }
        assertTrue(cache.listFiles().orEmpty().isEmpty())
        assertFalse(java.io.File(cache.parentFile,"outside.txt").exists())
    }
    @Test fun fb2PreservesMixedTextNotesAndEmbeddedImages() {
        val source=Files.createTempFile("publication",".fb2").toFile()
        source.writeText("""<FictionBook xmlns:l="http://www.w3.org/1999/xlink"><body><section><title><p>Chapter</p></title><p>Before <emphasis>inside</emphasis> after <a l:href="#note">note</a>.</p><image l:href="#cover"/></section><section id="note"><p>A note.</p></section></body><binary id="cover" content-type="image/png">aGVsbG8=</binary></FictionBook>""")
        val prepared=PublicationLoader.prepare(source,Files.createTempDirectory("reader-cache").toFile())
        val html=prepared.chapters.single().file.readText()
        assertTrue(html.contains("Before <em>inside</em> after"));assertTrue(html.contains("#note"));assertTrue(html.contains("image-0.png"))
        assertTrue(java.io.File(prepared.root,"image-0.png").isFile)
        prepared.root.deleteRecursively()
    }
    @Test fun comicUsesNaturalOrderAndKeepsOddLastPage() {
        val source=archive(mapOf("10.jpg" to "ten","2.jpg" to "two","1.jpg" to "one"),"cbz")
        val prepared=PublicationLoader.prepare(source,Files.createTempDirectory("reader-cache").toFile())
        assertEquals(listOf("1.jpg","2.jpg","10.jpg"),prepared.images.map{it.name})
        prepared.root.deleteRecursively()
    }
    @Test fun absoluteAndBackslashPathsCannotEscape() {
        val root=Files.createTempDirectory("reader-root").toFile()
        listOf("/etc/passwd","C:/windows/file","..\\outside","../../outside").forEach { name ->
            try { PublicationLoader.safeFile(root,name);fail("Unsafe path: $name") } catch(_:IllegalArgumentException) { }
        }
    }

    private fun chapter(body: String, check: (org.jsoup.nodes.Document) -> Unit) {
        val source = archive(mapOf(
            "META-INF/container.xml" to "<container><rootfile full-path='OPS/package.opf'/></container>",
            "OPS/package.opf" to "<package><manifest><item id='one' href='page.xhtml'/></manifest><spine><itemref idref='one'/></spine></package>",
            "OPS/page.xhtml" to "<html><head><title>Book</title></head><body>$body</body></html>",
            "OPS/notes.xhtml" to "<html><body><p id='foot'>Note</p></body></html>",
            "Media/cover image.png" to "image",
        ))
        val cache = Files.createTempDirectory("reader-fixture").toFile()
        try {
            val book = PublicationLoader.prepare(source, cache)
            val file = book.chapters.single().file
            val xml = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(file)
            assertEquals("http://www.w3.org/1999/xhtml", xml.documentElement.namespaceURI)
            check(Jsoup.parse(file.readText()))
        } finally {
            source.delete()
            cache.deleteRecursively()
        }
    }

    @Test fun xhtmlMarkersStayEmptyAndOnlySafeLocalLinksRemain() = chapter("""
        <h1><a href="#page1"><span>Chapter</span></a></h1>
        <p><a id="page1" title="quoted > delimiter"/>Opening text <a name="page2"><strong>emphasis</strong></a>
        <a href="notes.xhtml#foot"><sup>1</sup></a><a href="../outside.html">Missing</a>
        <a href="../../escape.html">Outside</a><a href="javascript:alert(1)">Unsafe</a></p>
    """) { doc ->
        assertEquals("", doc.getElementById("page1")!!.text())
        assertEquals("emphasis", doc.selectFirst("a[name=page2] strong")?.text())
        assertEquals(listOf("#page1", "notes.xhtml#foot"), doc.select("a[href]").eachAttr("href"))
        assertEquals("1", doc.selectFirst("a[href] sup")?.text())
    }

    @Test fun alignmentsRemainReadableWithoutPublisherCss() = chapter("""
        <style>h1 { text-align:center } .credit { text-align:right } .prose { text-align:justify }</style>
        <h1>Title</h1><p class="credit">Name</p><p class="prose">Some prose</p>
        <p style="text-align: end; background:url(https://example.com/image)">Date</p>
    """) { doc ->
        assertEquals("center", doc.selectFirst("h1")?.attr("data-reader-align"))
        assertEquals(listOf("right","","end"), doc.select("p").map { it.attr("data-reader-align") })
        assertTrue(doc.select("style,[style]").isEmpty())
        assertFalse(doc.html().contains("example.com"))
    }

    @Test fun firstRasterCoverInsideSvgIsLocalAndKeepsItsAspectRatio() = chapter("""
        <p><a id="cover"/><svg width="120" height="160"><image xlink:href="../Media/cover%20image.png"/></svg></p>
    """) { doc ->
        assertTrue(doc.body().hasAttr("data-cloudreader-cover"))
        assertEquals("../Media/cover%20image.png", doc.selectFirst("img")?.attr("src"))
        assertTrue(doc.select("svg").isEmpty())
    }

    @Test fun vectorCoverCanOnlyContainInertShapes() = chapter("""
        <svg width="120" height="160" preserveAspectRatio="none">
          <rect width="120" height="160" fill="navy" onclick="alert(1)"/>
          <circle r="10" fill="url(https://example.com/paint)"/>
          <script>alert(2)</script>
        </svg>
    """) { doc ->
        val src = doc.selectFirst("img")!!.attr("src")
        val svg = String(java.util.Base64.getDecoder().decode(src.substringAfter("base64,")))
        assertTrue(svg, svg.contains("""viewBox="0 0 120 160""""))
        assertTrue(svg, svg.contains("""preserveAspectRatio="xMidYMid meet""""))
        assertTrue(svg, svg.contains("""fill="navy""""))
        assertFalse(svg.contains("alert"))
        assertFalse(svg.contains("example.com"))
    }

    @Test fun textAndImageAreNeverTreatedAsCover() = chapter("""
        <p>Reading&nbsp;text<br/><img src="../Media/cover%20image.png"/></p><img src="https://example.com/not-local.png"/>
    """) { doc ->
        assertFalse(doc.body().hasAttr("data-cloudreader-cover"))
        assertEquals(1, doc.select("img").size)
    }

    @Test fun readiumPreparesMarkupWithoutSerializingOrChangingOtherResources() {
        val chapter = """<html><head></head><body><p><a id="page1" title=">"/>Opening text <a href="#page1">Link</a></p></body></html>"""
        val result = EpubFormatting.readiumChapter(chapter.toByteArray(), first = true).decodeToString()
        assertTrue(result, result.contains("""<a id="page1" title=">"></a>Opening text <a href="#page1">Link</a>"""))
        assertFalse(result, result.contains("100vh"))
        val bytes = byteArrayOf(-1, -2, 0, 1)
        assertArrayEquals(bytes, EpubFormatting.readiumChapter(bytes, first = false))
    }
}
