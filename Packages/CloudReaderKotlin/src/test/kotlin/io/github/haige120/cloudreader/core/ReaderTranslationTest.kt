package io.github.haige120.cloudreader.core

import io.github.haige120.cloudreader.core.reader.ReaderTranslation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderTranslationTest {
    @Test fun oneWordFollowsTheIosSelectionRules() {
        for (word in listOf("garden", "It’s", "well-known", "mother-in-law", "O'Brien")) {
            assertEquals(word, ReaderTranslation.englishWord(" “$word,”\n"))
        }
        for (invalid in listOf("two words", "42", "2nd", "", "café", "中文", "hi!there", "🙂", "A--B", "hello\nworld")) {
            assertNull(invalid, ReaderTranslation.englishWord(invalid))
        }
    }

    @Test fun appliesUtf8LimitBeforeTrimmingAndRejectsOverlongSelections() {
        val word = "a".repeat(117)
        assertEquals(word, ReaderTranslation.englishWord("“$word"))
        assertNull(ReaderTranslation.englishWord("“a$word"))
        assertNull(ReaderTranslation.englishWord("x".repeat(50_000)))
    }
}
