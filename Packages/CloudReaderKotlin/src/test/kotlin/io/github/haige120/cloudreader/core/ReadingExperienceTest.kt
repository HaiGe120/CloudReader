package io.github.haige120.cloudreader.core

import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.model.BookRecord
import io.github.haige120.cloudreader.core.reader.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Same reading examples as iOS 1.3, exercised against the shared Android and desktop code. */
class ReadingExperienceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val book = BookRecord("00000000-0000-0000-0000-000000000123", "Quiet Roads",
        fileName = "quiet.epub", format = "epub", addedAt = 2.0, modifiedAt = 10.0)

    private fun archive(name: String, entries: Map<String, String>): File = tmp.newFile(name).also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (path, body) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun epub(): File {
        val chapters = listOf("<svg><text>Cover</text></svg>",
            "一 🌔<style>p { color: red }</style>", "abcdef<script>ignored()</script><template>hidden</template>", "xy")
        val entries = linkedMapOf("META-INF/container.xml" to
            """<container><rootfiles><rootfile full-path="O/package.opf"/></rootfiles></container>""")
        val items = chapters.indices.joinToString("") {
            """<item id="id$it" href="part%20$it.xhtml" media-type="application/xhtml+xml"/>"""
        }
        val refs = chapters.indices.joinToString("") { """<itemref idref="id$it"/>""" }
        entries["O/package.opf"] = """<package xmlns:dc="urn:dc" xmlns:opf="urn:opf">
            <metadata><dc:title>Quiet Roads</dc:title><dc:creator>María   Nieve</dc:creator>
            <dc:creator opf:role="edt">Editor</dc:creator><dc:creator opf:role="aut">林海</dc:creator>
            <dc:description>&lt;p&gt;One &amp; two.&lt;/p&gt;</dc:description></metadata>
            <manifest>$items</manifest><spine>$refs<itemref idref="id2" linear="no"/></spine></package>"""
        chapters.forEachIndexed { i, body ->
            entries["O/part $i.xhtml"] = "<html><head><title>Ignored</title></head><body>$body</body></html>"
        }
        return archive("reading.epub", entries)
    }

    @Test fun weightedSpineIsComputedFromBodyScalarsAndPreparedBooksAgree() {
        val file = epub()
        val before = file.readBytes()
        val files = BookFiles()
        val map = files.epub(file)
        assertSame(map, files.epub(file))
        assertEquals(4, map.size)
        assertEquals(0.0, map.display(.25), 0.0)
        assertEquals(.20, map.display(.50), 1e-10)
        assertEquals(.80, map.display(.75), 1e-10)
        assertEquals(.25, map.portable(0.0), 0.0)
        assertEquals(.625, map.portable(.5), 1e-10)
        val prepared = PublicationLoader.prepare(file, tmp.newFolder())
        assertEquals(4, prepared.chapters.size)
        for (i in 0..100) {
            val display = i / 100.0
            assertEquals(display, prepared.progressMap!!.display(map.portable(display)), 1e-9)
        }
        val equal = EpubProgressMap(listOf(0, 8, 8, 8))
        assertEquals(1.0 / 3, equal.display(.5), 1e-10)
        assertEquals(.625, equal.portable(.5), 1e-10)
        assertEquals(.5, EpubProgressMap(listOf(0, 0, 0)).display(.5), 1e-10)
        assertEquals(BookMetadata("Quiet Roads", "María Nieve, 林海", "One & two."), files.metadata(file, "epub"))
        val legacy = book.copy(title = "My copy", progress = .5)
        val shelf = LibraryPresentation(listOf(legacy), details = mapOf(book.id to files.shelf(file, legacy)))
        assertEquals(.2, shelf.percentage(legacy)!!, 1e-10)
        assertEquals("María Nieve, 林海", shelf.author(legacy))
        assertEquals("My copy", legacy.title)
        assertNull(legacy.author)
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun progressUsesExactEndpointsAndKeepsTheLastPageOfAnIntermediateChapter() {
        for (count in listOf(1, 2, 7, 30)) {
            for (progress in listOf(0.0, .01, .25, .5, .99, 1.0)) {
                val (section, part) = resumeReflowPosition(progress, count)
                assertTrue(section in 0 until count)
                assertEquals(progress, spineProgress(section, part, count), .000001)
            }
            for (i in 0 until count) {
                assertEquals(i, resumeReflowPosition(i.toDouble() / count, count).first)
                assertEquals(i, resumeReflowPosition(spineProgress(i, 1.0, count), count).first)
            }
        }
        assertEquals(0 to 0.0, resumeReflowPosition(Double.POSITIVE_INFINITY, 3))
        assertEquals(0.0, spineProgress(0, Double.NaN, 3), 0.0)
        assertEquals(0.0, spineProgress(0, 1.0, 0), 0.0)
    }

    @Test fun fb2SearchDoesNotLabelLaterSectionsWithTheFirstHeading() = runBlocking {
        val source = tmp.newFile("walks.fb2").apply {
            writeText("""<FictionBook><description><title-info><book-title>Collected Walks</book-title></title-info></description>
                <body><section><title><p>On the water</p></title><p>First walk</p></section>
                <section><title><p>The far side</p></title><p>Last walk</p></section></body></FictionBook>""")
        }
        val prepared = PublicationLoader.prepare(source, tmp.newFolder("walks"))
        val match = BookSearchIndex.prepared(prepared).search("Last walk").matches.single()
        assertEquals("Collected Walks", match.sectionTitle)
        val body = BookSearchIndex.bodyText(prepared.chapters.single().file.readText())
        assertEquals(body.indexOf("Last walk"), match.place.offset)
        assertEquals(0, match.place.section)
    }

    @Test fun embeddedMetadataUsesLabelsAndFallsBackWithoutInventingAnAuthor() {
        val fb = tmp.newFile("story.fb2").apply { writeText("""<FictionBook><description><title-info>
            <author><first-name>Mei</first-name><last-name>Yu</last-name></author><book-title>Hill</book-title>
            <annotation><p>First snow.</p></annotation></title-info></description></FictionBook>""") }
        assertEquals(BookMetadata("Hill", "Mei Yu", "First snow."), BookMetadata.read(fb, "fb2"))
        val cbz = archive("story.cbz", mapOf("Volume/ComicInfo.xml" to
            "<ComicInfo><Title>Ice</Title><Writer>雪</Writer><Summary>Cold.</Summary></ComicInfo>"))
        assertEquals(BookMetadata("Ice", "雪", "Cold."), BookMetadata.read(cbz, "cbz"))
        val text = tmp.newFile("story.txt")
        text.writeText("Title: Storm\nAuthor: P. Luo")
        assertEquals(BookMetadata("Storm", "P. Luo"), BookMetadata.read(text, "txt"))
        text.writeText("title: 小河\nauthor: 李明", Charsets.UTF_16)
        assertEquals(BookMetadata("小河", "李明"), BookMetadata.read(text, "txt"))
        text.writeText("Just a title?\nAuthor: Unknown author")
        assertEquals(BookMetadata(), BookMetadata.read(text, "txt"))
        val pdf = tmp.newFile("info.pdf")
        assertEquals(BookMetadata("The (fjord)", "李明", "A trip"), BookMetadata.read(pdf, "pdf") {
            BookMetadata("  The (fjord) ", "李明", "A   trip")
        })
        assertEquals(BookMetadata(), BookMetadata.read(pdf, "pdf") { throw java.io.IOException("Unreadable PDF") })
    }

    @Test fun shelfCombinesFiltersWithFoldedTitleAndAuthorTerms() {
        val finished = book.copy(author = "María Nieve", progress = 1.0, isBookmarked = true)
        val started = book.copy(id = "2", title = "Snow", progress = .4)
        val opened = book.copy(id = "3", lastOpenedAt = 4.0)
        val books = listOf(started, opened, finished, book.copy(id = "4"))
        fun visible(filter: ShelfFilter, query: String = "") =
            LibraryPresentation(books, query, filter = filter, details = mapOf("2" to ShelfDetails("李敏", null))).visible
        assertEquals(listOf(finished), visible(ShelfFilter.FAVORITES, "  MARIA  ｒｏａ "))
        assertEquals(listOf(finished), visible(ShelfFilter.FINISHED))
        assertEquals(listOf(opened, started), visible(ShelfFilter.READING))
        assertEquals(listOf(started), visible(ShelfFilter.READING, "Snow 李"))
        assertTrue(visible(ShelfFilter.FINISHED, "Snow").isEmpty())
        assertEquals(4, visible(ShelfFilter.ALL, "   ").size)
        assertNull(started.author)
    }

    @Test fun turnsUsePhysicalPagesAndChapterEdgesIndependentlyOfStoredProgress() {
        assertEquals(PageTurns(false, false), PageTurns.reflow(0, 1, 1, .7))
        assertEquals(PageTurns(false, true), PageTurns.reflow(0, 2, 1, 0.0))
        assertEquals(PageTurns(true, false), PageTurns.reflow(1, 2, 1, 0.0))
        assertEquals(PageTurns(true, true), PageTurns.reflow(1, 3, 1, 0.0))
        assertEquals(PageTurns(true, true), PageTurns.reflow(0, 1, 3, .4))
        assertEquals(PageTurns(true, false), PageTurns.reflow(0, 1, 3, 1.0))
    }

    @Test fun literalUnicodeSearchKeepsOriginalUtf16RangesAndMoreResults() = runBlocking {
        val body = "🌔 文 (a+b).\n \tOPEN\nThen (A+b). open 继续阅读。"
        val index = BookSearchIndex.text(body)
        val first = index.search(" (a+b). OPEN ", 1)
        assertTrue(first.hasMore)
        assertEquals("(a+b). OPEN", first.matches.single().match)
        val hits = index.search("(a+b). open")
        assertFalse(hits.hasMore)
        assertEquals(listOf("(a+b).\n \tOPEN", "(A+b). open"), hits.matches.map {
            body.substring(it.place.offset, it.place.offset + it.length)
        })
        assertEquals("阅读", index.search("阅读").matches.single().match)
        val composed = BookSearchIndex.text("The cafe\u0301 opens.").search("cafe").matches.single()
        assertEquals("café", Normalizer.normalize(composed.match, Normalizer.Form.NFC))
        assertEquals(" opens.", composed.after)
        assertTrue(index.search("[.*]").matches.isEmpty())
        assertTrue(index.search("[.*]").hasText)
        assertTrue(index.search(" \n").matches.isEmpty())
        assertFalse(BookSearchIndex.text("  \n").search("page").hasText)
        val repeated = BookSearchIndex.text("reading ".repeat(125))
        assertEquals(100, repeated.search("reading").matches.size)
        assertEquals(125, repeated.search("reading", 200).matches.size)
    }

    @Test fun searchKeepsInlineTextSkipsBrokenAndInvisibleContentAndPropagatesCancellation() = runBlocking {
        val html = "<p>One <b>quiet</b> road</p><script>noise</script><div hidden>noise</div><p>in rain</p>"
        val part = BookSearchIndex.bodyText(html)
        assertEquals("One quiet road\nin rain", part)
        val index = BookSearchIndex(2, { "Section $it" }) { if (it == 0) error("missing") else part }
        val results = index.search("quiet road in")
        assertEquals(1, results.skippedSections)
        assertEquals("Section 1", results.matches.single().sectionTitle)
        assertTrue(index.search("noise").matches.isEmpty())
        try {
            BookSearchIndex(1, { "title" }) { throw CancellationException("stopped") }.search("x")
            fail("Cancellation must not become a skipped chapter")
        } catch (_: CancellationException) { }
    }

    @Test fun sameSizeSameTimeReplacementInvalidatesDigestMetadataAndLocalAnchor() {
        val path = tmp.newFile("text.txt").toPath()
        Files.writeString(path, "Author: Blue")
        val stamp = Files.getLastModifiedTime(path)
        val cache = BookFiles()
        val old = cache.digest(path.toFile())
        val token = BookEdition.read(path.toFile()).token
        val place = ReadingPlace(1, 883, .31)
        val encoded = place.encode(token, .25)
        assertEquals(place, ReadingPlace.decode(encoded, token, .25))
        assertNull(ReadingPlace.decode(encoded, token, Math.nextUp(.25)))
        assertFalse(encoded.contains("Blue"))
        repeat(30) { assertEquals(old, cache.digest(path.toFile())) }
        assertEquals(1L, cache.digestReads)
        assertEquals("Blue", cache.metadata(path.toFile(), "txt").author)
        val next = tmp.newFile("replacement").toPath()
        Files.writeString(next, "Author: Pink")
        Files.setLastModifiedTime(next, stamp)
        Files.move(next, path, StandardCopyOption.REPLACE_EXISTING)
        assertNotEquals(old, cache.digest(path.toFile()))
        assertEquals(2L, cache.digestReads)
        assertEquals("Pink", cache.metadata(path.toFile(), "txt").author)
        assertNull(ReadingPlace.decode(encoded, BookEdition.read(path.toFile()).token, .25))
    }

    @Test fun adjacentChapterContextCompletesOnlyTheSplitParagraphAndSkipsUnreadableEdges() = runBlocking {
        val previous = "Unrelated\nBeginning of paragraph " + "word ".repeat(125)
        val index = BookSearchIndex(3, { "Section $it" }) {
            when (it) {
                0 -> previous
                1 -> "Reading here"
                else -> error("unavailable")
            }
        }
        val context = index.context(1, "Reading here", true, true, 600)
        assertTrue("Retain the start of the split paragraph", context.contains("Beginning of paragraph"))
        assertFalse(context.contains("Unrelated"))
        assertEquals("Reading here", index.context(1, "Reading here", false, false))
        assertEquals(1112, BookSearchIndex.chapterEdge("a".repeat(2000), true, 600).length)
    }

    @Test fun deviceOnlyMetadataSurvivesPublishEchoRetryAndRestartUntilARealMove() {
        val dir = tmp.newFolder()
        val source = tmp.newFile("edition.txt")
        fun state() = BookMetadataEdits(dir) { source }
        val local = book.copy(progress = .2, localLocation = "old")
        val first = state().edit(local, title = "Mine", now = 20.0)
        state().published(first, "first")
        val second = state().edit(first, favorite = true, now = 25.0)
        val remote = local.copy(progress = .72, modifiedAt = 18.0)
        val combined = state().reconcile(second, remote, 30.0)
        assertEquals(.72, combined.progress, 0.0)
        assertTrue(combined.isBookmarked)
        assertEquals("Mine", combined.title)
        assertNull(combined.localLocation)
        assertEquals(combined, state().reconcile(combined, first, 35.0))
        assertEquals(combined, state().reconcile(combined, remote, 35.0))
        val moved = combined.copy(progress = .15, modifiedAt = 40.0)
        assertEquals(moved, state().reconcile(moved, combined, 45.0))
    }
}
