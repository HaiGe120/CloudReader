package io.github.haige120.cloudreader

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import io.github.haige120.cloudreader.core.application.AppDestination
import io.github.haige120.cloudreader.core.application.ShelfOrder
import io.github.haige120.cloudreader.core.model.BookRecord
import io.github.haige120.cloudreader.ui.CloudReaderShell
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import io.github.haige120.cloudreader.ui.LibraryContent
import io.github.haige120.cloudreader.ui.LibraryLayout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic books and in-memory callbacks only. No library, preferences or sync account. */
class LibraryLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var destination: AppDestination? = null
    private var preferences = LibraryLayout()
    private var imports = 0
    private var syncs = 0
    private var finished: BookRecord? = null

    private fun shelf(initial: LibraryLayout) {
        val book = BookRecord(
            id = "00000000-0000-0000-0000-000000000001", title = "Tide Tables",
            fileName = "tide.epub", format = "epub", addedAt = 1.0, modifiedAt = 2.0,
            lastOpenedAt = 2.0, progress = 0.35, isBookmarked = true, author = "María Nieve",
        )
        // Match MainActivity. The default test window pans the toolbar offscreen for a bottom text field.
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            @Suppress("DEPRECATION")
            compose.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        compose.setContent {
            var layout by remember { mutableStateOf(initial) }
            var search by remember { mutableStateOf("") }
            var favorites by remember { mutableStateOf(false) }
            var completed by remember { mutableStateOf<BookRecord?>(null) }
            CloudReaderTheme {
                CloudReaderShell(
                    AppDestination.LIBRARY, { destination = it }, remember { SnackbarHostState() },
                    layout = layout, onLayoutChange = { layout = it; preferences = it },
                ) {
                    LibraryContent(
                        books = listOf(completed ?: book), search = search, favoritesOnly = favorites,
                        syncStatus = "Your shelf is ready offline", onSearch = { search = it },
                        onFavorites = { favorites = !favorites }, onImport = { imports++ },
                        onSync = { syncs++ }, onOpen = {}, onAsk = {}, onFavorite = {},
                        onRemove = {}, onRename = { _, _ -> },
                        onFinish = { completed = it.copy(progress = 1.0); finished = completed },
                    )
                }
            }
        }
    }

    private fun choose(label: String) {
        val menu = compose.onNodeWithContentDescription("View and sort")
        // The IME animates outside Compose's clock. Require the control to be visible before tapping it.
        compose.waitUntil(timeoutMillis = 3_000) { menu.isDisplayed() }
        menu.assertIsDisplayed().performClick()
        compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun checkPanels(navigation: Boolean, reading: Boolean) {
        val settings = compose.onNodeWithText("Settings")
        val card = compose.onNodeWithContentDescription("Continue reading Tide Tables")
        if (navigation) settings.assertIsDisplayed() else settings.assertDoesNotExist()
        if (reading) card.assertIsDisplayed() else card.assertDoesNotExist()
    }

    @Test fun authorSearchAndLongPressMoveTheSameFavoriteFromReadingToFinished() {
        shelf(LibraryLayout(showNavigation = false, showContinueReading = false))
        compose.onNodeWithContentDescription("Search library").performClick()
        compose.onNodeWithContentDescription("Search title or author").performTextReplacement("MARIA tide")
        compose.onNodeWithText("Reading").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Open Tide Tables").performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("Mark as finished").assertIsDisplayed().performClick()
        compose.onNodeWithText("No matching books").assertExists()
        compose.onNodeWithText("Finished").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Open Tide Tables").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(true, finished?.isBookmarked)
            assertEquals(1.0, finished?.progress)
        }
    }

    @Test fun closingAuthorSearchRestoresResumeAndKeepsListOrder() {
        shelf(LibraryLayout())
        choose("List")
        choose("Sort by")
        compose.onNodeWithText("Author").performClick()
        compose.onNodeWithContentDescription("Search library").performClick()
        compose.onNodeWithContentDescription("Search title or author").performTextReplacement("nieve")
        compose.onNodeWithContentDescription("Open Tide Tables").assertIsDisplayed()
        compose.onNodeWithContentDescription("Continue reading Tide Tables").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithContentDescription("Search title or author").performTextReplacement("missing")
        compose.onNodeWithText("No matching books").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close search").performClick()
        compose.onNodeWithContentDescription("Continue reading Tide Tables").assertIsDisplayed()
        compose.runOnIdle {
            val diff = preferences.changesFrom(LibraryLayout())
            assertEquals(LibraryLayout(list = true, order = ShelfOrder.AUTHOR), LibraryLayout.load(diff::get))
            assertEquals(2, diff.size)
        }
    }

    @Test fun finishingTheLastBookRemovesItFromResumeWithoutLosingItsFavorite() {
        shelf(LibraryLayout())
        compose.onNodeWithContentDescription("Continue reading Tide Tables").assertIsDisplayed()
        compose.onNodeWithContentDescription("Actions for Tide Tables").performClick()
        compose.onNodeWithText("Mark as finished").performClick()
        compose.onNodeWithContentDescription("Continue reading Tide Tables").assertDoesNotExist()
        compose.onNodeWithContentDescription("Open Tide Tables").assertIsDisplayed()
        compose.runOnIdle { assertEquals(true, finished?.isBookmarked) }
    }

    @Test fun bothPanelsCanBeRestoredAndHiddenIndependently() {
        shelf(LibraryLayout(showNavigation = false, showContinueReading = false))
        checkPanels(false, false)
        choose("Continue Reading")
        checkPanels(false, true)
        choose("Navigation bar")
        checkPanels(true, true)
        choose("Continue Reading")
        checkPanels(true, false)
        choose("Navigation bar")
        checkPanels(false, false)
    }

    @Test fun hidingPanelsRetainsFiltersAndLeavesLibraryActionsReachable() {
        shelf(LibraryLayout(showNavigation = true, showContinueReading = true))
        compose.onNodeWithText("Favorites").performClick()
        compose.onNodeWithContentDescription("Search library").performClick()
        compose.onNodeWithContentDescription("Search title or author").assertIsFocused().performTextReplacement("Tide")
        choose("Navigation bar")
        choose("Continue Reading")
        compose.onNodeWithContentDescription("Search title or author").assertTextContains("Tide").assertIsNotFocused()
        compose.onNodeWithText("Favorites").assertIsSelected()
        choose("Sync now")
        compose.onNodeWithContentDescription("Import books").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Ask AI").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, syncs)
            assertEquals(1, imports)
            assertEquals(AppDestination.ASSISTANT, destination)
        }
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.runOnIdle { assertEquals(AppDestination.SETTINGS, destination) }
    }
}
