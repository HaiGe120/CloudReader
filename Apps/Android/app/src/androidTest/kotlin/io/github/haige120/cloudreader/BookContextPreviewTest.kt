package io.github.haige120.cloudreader

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.haige120.cloudreader.ui.AssistantContent
import io.github.haige120.cloudreader.ui.BookContextPreview
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class BookContextPreviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectedPassageAndBookCanBeReviewedOrExcludedBeforeSending() {
        val allowed = mutableStateOf(true)
        compose.setContent {
            CloudReaderTheme {
                AssistantContent(emptyList(), null, "", false, allowed.value,
                    BookContextPreview("Mountain water", "An autumn walk", "quiet river", "The hills were green."),
                    null, "Offline fixture", {}, {}, {}, { allowed.value = it },
                    { throw AssertionError("Preview must never send a request") }, {}, {}, {})
            }
        }
        compose.onNodeWithText("Mountain water").assertIsDisplayed()
        compose.onNodeWithText("quiet river").assertIsDisplayed()
        compose.onNodeWithText("Send").assertIsNotEnabled()
        compose.onNodeWithText("Review").performClick()
        compose.onNodeWithText("Highlighted text").assertIsDisplayed()
        compose.onNodeWithText("An autumn walk").assertIsDisplayed()
        compose.onNodeWithText("The hills were green.").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.onNode(isToggleable()).performClick()
        compose.runOnIdle { assertFalse(allowed.value) }
        compose.onNodeWithText("quiet river").assertDoesNotExist()
        compose.onNodeWithText("Review").assertDoesNotExist()
    }
}
