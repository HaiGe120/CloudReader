package io.github.haige120.cloudreader

import io.github.haige120.cloudreader.core.application.resumePdfPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReaderNavigationTest {
    @Test fun pdfSpreadsSaveLastVisiblePageAndRestoreToTheSamePair() {
        val pair = pdfPageRange(3, 11, 2)
        assertEquals(2, pair.first)
        assertEquals(3, pair.last)
        assertEquals(4.0 / 11, pair.progress, 1e-9)
        assertEquals("3–4 / 11", pair.label)
        for (count in 1..100) {
            for (columns in 1..2) {
                for (page in 0 until count) {
                    val range = pdfPageRange(page, count, columns)
                    val restoredPage = resumePdfPage(range.progress, count)
                    assertEquals(range, pdfPageRange(restoredPage, count, columns))
                }
            }
        }
    }

    @Test fun seekUsesPageStartAndClampsAtTheLastSpread() {
        assertEquals(0, seekPdfPage(-0.1, 10, 1))
        assertEquals(5, seekPdfPage(0.5, 10, 1))
        assertEquals(4, seekPdfPage(0.5, 10, 2))
        assertEquals(8, seekPdfPage(1.0, 10, 2))
        assertEquals(10, seekPdfPage(1.1, 11, 2))
        assertEquals("11 / 11", pdfPageRange(10, 11, 2).label)
        assertEquals(1.0, pdfPageRange(0, 1, 2).progress, 0.0)
        assertThrows(IllegalArgumentException::class.java) { pdfPageRange(0, 0, 1) }
    }

    @Test fun reflowKeepsFractionUntilAnActualTextAnchorIsAvailable() {
        assertEquals(ReflowPosition(1, 0.8, null), reflowPosition("reflow:1:0.8", 3))
        assertEquals(ReflowPosition(1, 0.8, 125), reflowPosition("reflow:1:0.8:125", 3))
        assertEquals(ReflowPosition(0, 0.0, 0), reflowPosition("reflow:0:0:0", 3))
        for (invalid in listOf("reflow:3:0.5", "reflow:-1:0.2", "reflow:0:NaN", "reflow:1:1.1", "txt:1:0", "reflow:0:0:-1")) {
            assertNull(invalid, reflowPosition(invalid, 3))
        }
    }

    @Test fun comicDecoderBoundsBitmapSizeEvenWhenSamplingRoundsToAPowerOfTwo() {
        assertEquals(1, comicSampleSize(128, 2048))
        assertEquals(2, comicSampleSize(3072, 1024))
        assertEquals(4, comicSampleSize(2000, 5400))
        assertThrows(IllegalArgumentException::class.java) { comicSampleSize(0, 1) }
        assertThrows(IllegalArgumentException::class.java) { comicSampleSize(100_000, 100_000) }
    }

    @Test fun splittingLongTextForMeasurementDoesNotSeparateSurrogatePairs() {
        assertEquals(listOf(0, 2, 3), pageStartOffsets("🙂a🙂", 1))
        val text = "中文".repeat(32_767) + "x🙂" + "a".repeat(40)
        assertEquals(listOf(0, 65_535), pageStartOffsets(text, 65_536))
        assertThrows(IllegalArgumentException::class.java) { pageStartOffsets(text, 0) }
    }
}
