package io.github.haige120.cloudreader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import io.github.haige120.cloudreader.ui.ReaderHeader
import io.github.haige120.cloudreader.ui.ReaderNavigation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SharedReaderToolbarTest {
    @get:Rule val compose=createComposeRule()
    @Test fun compactReaderKeepsEveryActionVisibleAndOperable(){
        var turns=0
        compose.setContent{CloudReaderTheme{Column(Modifier.width(360.dp)){
            ReaderHeader("A long book title that must not crowd its controls", false, {}, {}, {}, {}, {})
            ReaderNavigation(0.05, "Page 2 of 20", {}, { turns++ }, {})
        }}}
        listOf("Close book", "Hide reading controls", "Previous page", "Next page", "Reading appearance",
            "Ask AI about this book", "Add to favorites", "Reading progress").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.runOnIdle{assertEquals(1,turns)}
    }
}
