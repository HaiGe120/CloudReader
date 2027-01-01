package io.github.haige120.cloudreader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import io.github.haige120.cloudreader.ui.AppearancePanel
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import io.github.haige120.cloudreader.ui.ReaderHeader
import io.github.haige120.cloudreader.ui.ReaderNavigation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SharedReaderToolbarTest {
    @get:Rule val compose=createComposeRule()
    @Test fun customColorsCommitOnlyValidHexAndResetPreservesTheSwatches() {
        val initial = ReadingAppearance(family = "Mono", layout = ReaderLayout.SPREAD, theme = "Dark")
        var saved = initial
        compose.setContent {
            CloudReaderTheme {
                AppearancePanel(initial, { before, next ->
                    assertEquals(saved, before)
                    saved = next
                }) {}
            }
        }
        compose.onNodeWithContentDescription("Text size").performSemanticsAction(SemanticsActions.SetProgress) { it(32f) }
        compose.onNodeWithContentDescription("More appearance options").performClick()
        compose.onNodeWithContentDescription("Theme").performClick()
        compose.onNodeWithText("Custom").performClick()
        compose.onNodeWithContentDescription("Paper color").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("#ABCD")
        compose.runOnIdle {
            assertEquals(32, saved.fontSize)
            assertEquals(initial.customBackground, saved.customBackground)
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("#ABCDEF")
        compose.onNodeWithContentDescription("Text color").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Text #1D3A2A").performScrollTo().performClick()
        compose.onNodeWithText("Reset appearance").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(ReadingAppearance(layout = ReaderLayout.SCROLL,
                customBackground = "#ABCDEF", customForeground = "#1D3A2A"), saved)
        }
    }

    @Test fun fixedPagesHideTypeAndKeepTheirTypographyAfterReset() {
        val initial = ReadingAppearance(family = "Sans", fontSize = 26, theme = "Sepia")
        var saved = initial
        compose.setContent {
            CloudReaderTheme {
                AppearancePanel(initial, { _, next -> saved = next }, showTypography = false, pdf = true) {}
            }
        }
        compose.onNodeWithContentDescription("Font").assertDoesNotExist()
        compose.onNodeWithContentDescription("Text size").assertDoesNotExist()
        compose.onNodeWithContentDescription("More appearance options").performClick()
        compose.onNodeWithText("Continuous").assertIsDisplayed()
        compose.onNodeWithText("Reset appearance").performClick()
        compose.runOnIdle { assertEquals(initial.copy(layout = ReaderLayout.SCROLL, theme = "System"), saved) }
    }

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
