package io.github.haige120.cloudreader

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import io.github.haige120.cloudreader.ui.CompactReadingProgress
import io.github.haige120.cloudreader.ui.readingPercentage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReadingPercentageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactProgressShowsTheSameWholePercentAsTheLibrary() {
        compose.setContent { CloudReaderTheme { CompactReadingProgress(0.309) {} } }
        compose.onNodeWithText("30%").assertIsDisplayed()
        assertEquals("99%", readingPercentage(0.999))
        assertEquals("100%", readingPercentage(1.0))
        assertEquals("0%", readingPercentage(Double.NaN))
    }
}
