package io.github.haige120.cloudreader

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.CoordinatesProvider
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.action.ViewActions.swipeUp
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf

/** UI-only fixtures: no application container, database, preferences or library files. */
@RunWith(AndroidJUnit4::class)
class TextReaderChromeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val sample = (1..500).joinToString("\n\n") { "Passage $it: This reading fixture has enough selectable words to exercise scrolling and horizontal pages." }

    @Test fun nativeSelectionPublishesChangedAndClearedWordBounds() {
        var highlight: Pair<String, Rect?> = "" to null
        lateinit var page: SelectableBookText
        compose.setContent {
            androidx.compose.ui.viewinterop.AndroidView(factory = { context ->
                SelectableBookText(context) { text, anchor -> highlight = text to anchor }.apply {
                    page = this
                    setTextIsSelectable(true)
                    text = "dawn dusk"
                    textSize = 24f
                }
            })
        }
        compose.runOnIdle {
            val passage = page.text as android.text.Spannable
            android.text.Selection.setSelection(passage, 0, 4)
            assertEquals("dawn", highlight.first)
            val dawn = requireNotNull(highlight.second)
            assertTrue(!dawn.isEmpty)
            android.text.Selection.setSelection(passage, 5, 9)
            assertEquals("dusk", highlight.first)
            assertTrue(requireNotNull(highlight.second).left > dawn.left)
            android.text.Selection.removeSelection(passage)
            assertEquals("" to null, highlight)
        }
    }

    @Test fun repeatingLongPressOnBlankParagraphKeepsWordSelectionWorking() {
        val content = "first\n\nriver"
        lateinit var page: SelectableBookText
        compose.setContent {
            androidx.compose.ui.viewinterop.AndroidView(factory = { context ->
                SelectableBookText(context).apply {
                    page = this
                    setTextIsSelectable(true)
                    text = content
                    textSize = 24f
                    setPadding(16, 260, 16, 64)
                }
            })
        }
        val blank = CoordinatesProvider { view ->
            val origin = IntArray(2).also(view::getLocationOnScreen)
            val lines = requireNotNull(page.layout)
            floatArrayOf(origin[0] + view.width / 2f, origin[1] + page.totalPaddingTop +
                (lines.getLineTop(1) + lines.getLineBottom(1)) / 2f)
        }
        val hold = GeneralClickAction(Tap.LONG, blank, Press.FINGER)
        onView(withText(content)).perform(hold)
        compose.runOnIdle {
            // Android versions differ in whether the first gesture highlights a newline.
            android.text.Selection.setSelection(page.text as android.text.Spannable, 6, 7)
        }
        onView(withText(content)).perform(hold)
        compose.runOnIdle {
            android.text.Selection.setSelection(page.text as android.text.Spannable, 7, 12)
            assertEquals("river", page.text.subSequence(page.selectionStart, page.selectionEnd).toString())
        }
    }

    @Test fun searchHighlightsTheSelectedPassageAndBackRestoresTheExactStartingPoint() {
        val current = mutableStateOf(Triple(.15, sample.indexOf("Passage 70:"), .2))
        val start = current.value
        val width = mutableStateOf(1f)
        val size = mutableStateOf(18f)
        val writes = mutableListOf<Triple<Double, Int, Double>>()
        compose.setContent {
            MaterialTheme {
                val (value, offset, y) = current.value
                Box(Modifier.fillMaxWidth(width.value)) {
                    TextReaderContent(bookId = "search", title = "Fixture", contents = sample,
                        initialProgress = value, progress = value, initialOffset = offset, facingOffset = offset,
                        appearance = TextReaderAppearance(fontSize = size.value), initialY = y,
                        onPosition = { progress, at, height ->
                            current.value = Triple(progress, at, height)
                            writes += current.value
                        },
                        onSettingsChanged = {}, onClose = {}, onAsk = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        compose.onNodeWithContentDescription("Find in Book").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Passage 358:")
        compose.waitUntil(8_000) { compose.onAllNodesWithText("1 match").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Text").performClick()
        compose.waitUntil(5_000) { current.value.second == sample.indexOf("Passage 358:") }
        fun assertMatchInView() = onView(isAssignableFrom(ScrollView::class.java)).check { view, missing ->
            if (missing != null) throw missing
            val page = (view as ScrollView).getChildAt(0) as TextView
            val at = current.value.second
            val top = page.layout.getLineTop(page.layout.getLineForOffset(at))
            assertTrue("The selected line must be on screen", top in view.scrollY until (view.scrollY + view.height))
            val content = page.text as android.text.Spannable
            val mark = content.getSpans(at, at + 1, android.text.style.BackgroundColorSpan::class.java).single()
            assertEquals(at, content.getSpanStart(mark))
            assertEquals(at + "Passage 358:".length, content.getSpanEnd(mark))
        }
        assertMatchInView()
        val visited = current.value
        for ((newWidth, newSize) in listOf(.77f to 30f, 1f to 20f)) {
            compose.runOnIdle { width.value = newWidth; size.value = newSize }
            compose.waitForIdle()
            assertMatchInView()
            compose.runOnIdle {
                assertEquals(visited, current.value)
                assertEquals("Reflow must leave the portable position untouched", listOf(visited), writes)
            }
        }
        compose.onNodeWithText("Back").performClick()
        compose.runOnIdle {
            assertEquals(start, current.value)
            assertEquals(listOf(visited, start), writes)
        }
    }

    @Test fun aShortBilingualTextIsOnePageWithNoPhantomNextPage() {
        val text = "小河\n\nOne quiet river."
        compose.setContent {
            MaterialTheme {
                TextReaderContent(bookId = "short", title = "Fixture", contents = text, progress = 0.0,
                    appearance = TextReaderAppearance(layout = "facing"),
                    onPosition = { _, _, _ -> throw AssertionError("Initial pagination moved the reader") },
                    onSettingsChanged = {}, onClose = {}, onAsk = {})
            }
        }
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Page 1 of 1").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Next page").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous page").assertIsNotEnabled()
        onView(withText(text)).check(androidx.test.espresso.assertion.ViewAssertions.matches(isDisplayed()))
    }

    @Test fun favoritesAndPageTurnsAreAvailableInTheScrollingReader() {
        val favorite = mutableStateOf(false)
        val progress = mutableStateOf(0.0)
        compose.setContent {
            MaterialTheme {
                TextReaderContent(
                    bookId = "scroll-actions", title = "Fixture", contents = sample,
                    progress = progress.value, isFavorite = favorite.value,
                    onToggleFavorite = { favorite.value = !favorite.value },
                    onSettingsChanged = {}, onProgress = { value, _ -> progress.value = value },
                    onClose = {}, onAsk = {},
                )
            }
        }
        fun viewport(): List<Int> {
            var bounds = emptyList<Int>()
            onView(isAssignableFrom(ScrollView::class.java)).check { view, missing ->
                if (missing != null) throw missing
                val xy = IntArray(2).also(view::getLocationOnScreen)
                bounds = listOf(xy[0], xy[1], view.width, view.height, view.scrollY)
            }
            return bounds
        }
        val initial = viewport()
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        compose.onNodeWithContentDescription("Close book").assertIsDisplayed()
        assertEquals("Controls must leave text and scroll position fixed", initial, viewport())
        compose.onNodeWithContentDescription("Add to favorites").performClick()
        compose.onNodeWithContentDescription("Remove from favorites").assertIsDisplayed()
        compose.onNodeWithContentDescription("Next page").performClick()
        compose.waitUntil(5_000) { progress.value > 0 }
        compose.onNodeWithContentDescription("Reading progress").assertIsDisplayed()
    }

    @Test fun measuredPagesRetainShortLinesAndEverySourceCharacterAcrossChunks() = kotlinx.coroutines.runBlocking {
        val text = "First line\nSecond line\n短行🙂\n\n".repeat(2500)
        val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f }
        val starts = measuredTextPages(text, 400, 200, paint, 7f)
        assertTrue(starts.size > 1_000)
        assertEquals(0, starts.first())
        assertTrue(starts.zipWithNext().all { (a, b) -> b > a && b - a < 80 && !text[b].isLowSurrogate() })
        assertTrue(text.length - starts.last() < 80)
    }

    @Test fun appearanceIsCollapsedAndBackClosesOptionsBeforeBook() {
        val settings = mutableStateOf(TextReaderAppearance())
        val changes = mutableMapOf<String, String>()
        var closes = 0
        compose.setContent {
            MaterialTheme {
                TextReaderContent(
                    bookId = "appearance-fixture", title = "Test book", contents = sample,
                    appearance = settings.value,
                    onSettingsChanged = { updates -> updates.forEach { (key, value) ->
                        changes[key] = value
                        settings.value = when (key) {
                            "reader.theme" -> settings.value.copy(theme = value)
                            "reader.font" -> settings.value.copy(font = value)
                            "reader.fontSize" -> settings.value.copy(fontSize = value.toFloat())
                            "reader.layout" -> settings.value.copy(layout = value)
                            else -> settings.value
                        }
                    } },
                    onProgress = { _, _ -> }, onClose = { closes++ }, onAsk = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        compose.onNodeWithContentDescription("More appearance options").assertDoesNotExist()
        compose.onNodeWithText("Serif").assertDoesNotExist()
        compose.onNodeWithContentDescription("Reading appearance").performClick()
        compose.onNodeWithContentDescription("More appearance options").assertIsDisplayed()
        compose.onNodeWithText("One page").assertDoesNotExist()
        compose.onNodeWithContentDescription("Dark").performClick()
        compose.onNodeWithContentDescription("Font").performClick()
        compose.onNodeWithText("Mono").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Increase text size").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("dark", changes["reader.theme"])
            assertEquals("mono", changes["reader.font"])
            assertEquals("21", changes["reader.fontSize"])
        }
        pressBack()
        compose.onNodeWithContentDescription("More appearance options").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, closes) }
        compose.onNodeWithContentDescription("Close book").assertIsDisplayed()
        pressBack()
        compose.runOnIdle { assertEquals(1, closes) }
    }

    @Test fun contentTapHidesAndRestoresChromeWhileScrollAndSelectionStayNative() {
        var lastOffset = 0
        var asked: String? = null
        compose.setContent {
            MaterialTheme {
                TextReaderContent(
                    bookId = "scroll-fixture", title = "Test book", contents = sample,
                    onSettingsChanged = {}, onProgress = { _, offset -> lastOffset = offset },
                    onClose = {}, onAsk = { asked = it },
                )
            }
        }
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        onView(isAssignableFrom(ScrollView::class.java)).perform(click())
        awaitHidden()
        compose.onNodeWithContentDescription("Close book").assertDoesNotExist()
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        compose.onNodeWithContentDescription("Reading appearance").assertIsDisplayed()
        onView(isAssignableFrom(ScrollView::class.java)).perform(swipeUp())
        compose.runOnIdle { assertTrue("A native scroll must advance the reading position", lastOffset > 0) }
        compose.onNodeWithContentDescription("Reading appearance").assertIsDisplayed()
        onView(withText(sample)).perform(longPressVisibleWord())
        onView(withText(sample)).check { view, missing ->
            if (missing != null) throw missing
            val textView = view as TextView
            assertTrue("A long press must retain native text selection (focused=${textView.isFocused}, selectable=${textView.isTextSelectable}, selection=${textView.selectionStart}..${textView.selectionEnd})", textView.hasSelection())
        }
        compose.onNodeWithContentDescription("Reading appearance").assertIsDisplayed()
        // Dismiss native selection before testing the independent book-level AI action.
        pressBack()
        compose.onNodeWithContentDescription("Ask AI about this book").performClick()
        compose.runOnIdle { assertEquals("", asked) }
    }

    @Test fun facingPagesKeepSwipeNavigationWhenChromeIsHidden() {
        var lastOffset = 0
        val facingOffset = mutableStateOf(0)
        compose.setContent {
            MaterialTheme {
                TextReaderContent(
                    bookId = "pages-fixture", title = "Test book", contents = sample,
                    appearance = TextReaderAppearance(layout = "facing"),
                    facingOffset = facingOffset.value,
                    onSettingsChanged = {}, onProgress = { _, offset -> lastOffset = offset; facingOffset.value = offset },
                    onClose = {}, onAsk = {},
                )
            }
        }
        awaitHidden()
        awaitMeasuredPage()
        compose.onNodeWithContentDescription("Next page").assertDoesNotExist()
        // Find the native page by its text rather than touching the restore button overlay.
        onView(isRoot()).perform(swipeLeft())
        compose.runOnIdle { assertTrue("Horizontal paging must remain active with hidden controls", lastOffset > 0) }
        var hiddenOffset = 0
        compose.runOnIdle { hiddenOffset = lastOffset }
        compose.onNodeWithContentDescription("Show reading controls").performClick()
        awaitMeasuredPage()
        compose.onNodeWithContentDescription("Next page").assertIsDisplayed()
        assertVisibleTextContains(hiddenOffset)
    }

    private fun awaitHidden() {
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithContentDescription("Show reading controls").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitMeasuredPage() {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Preparing pages…").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun assertVisibleTextContains(offset: Int) {
        onView(isRoot()).check { root, missing ->
            if (missing != null) throw missing
            fun containsAnchor(view: View): Boolean {
                if (view is TextView) {
                    val passage = view.text.toString()
                    val start = if (passage.isNotEmpty()) sample.indexOf(passage) else -1
                    val visible = Rect()
                    if (start >= 0 && offset in start until start + passage.length && view.getGlobalVisibleRect(visible)) return true
                }
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) if (containsAnchor(view.getChildAt(index))) return true
                }
                return false
            }
            assertTrue("Showing controls must keep the previous reading passage visible", containsAnchor(root))
        }
    }

    private fun longPressVisibleWord(): ViewAction = object : ViewAction {
        override fun getDescription() = "long press a visible word in the native selectable text"

        override fun getConstraints(): Matcher<View> = allOf(isAssignableFrom(TextView::class.java), isDisplayed())

        override fun perform(uiController: UiController, view: View) {
            // Espresso/Compose idleness does not mean a platform ScrollView fling has ended.
            // Resolve the word only once native scrolling and the text's screen bounds settle.
            val deadline = SystemClock.uptimeMillis() + 5_000
            var stableSince = SystemClock.uptimeMillis()
            var previous = Rect()
            var previousScrollY = Int.MIN_VALUE
            val scroll = generateSequence(view.parent) { it.parent }.filterIsInstance<ScrollView>().firstOrNull()
            while (true) {
                val bounds = Rect()
                check(view.getGlobalVisibleRect(bounds)) { "Selectable text is not visible" }
                val scrollY = scroll?.scrollY ?: 0
                if (bounds != previous || scrollY != previousScrollY || view.isLayoutRequested) {
                    stableSince = SystemClock.uptimeMillis()
                    previous = bounds
                    previousScrollY = scrollY
                }
                if (SystemClock.uptimeMillis() - stableSince >= 300) break
                check(SystemClock.uptimeMillis() < deadline) { "Native text scrolling did not settle before selection" }
                uiController.loopMainThreadForAtLeast(50)
            }
            val coordinates = CoordinatesProvider { target ->
                val textView = target as TextView
                val layout = requireNotNull(textView.layout) { "Selectable text has no layout" }
                val visible = Rect()
                check(textView.getGlobalVisibleRect(visible)) { "Selectable text is not visible" }
                val origin = IntArray(2).also(textView::getLocationOnScreen)
                val centerY = visible.centerY() - origin[1] + textView.scrollY - textView.totalPaddingTop
                val centerLine = layout.getLineForVertical(centerY.coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
                val lines = (centerLine until layout.lineCount) + (centerLine - 1 downTo 0)
                val word = Regex("\\p{L}{3,}")
                var point: FloatArray? = null
                for (line in lines) {
                    val lineStart = layout.getLineStart(line)
                    val match = word.find(textView.text.subSequence(lineStart, layout.getLineEnd(line))) ?: continue
                    val wordStart = lineStart + match.range.first
                    val wordEnd = lineStart + match.range.last + 1
                    val x = origin[0] + textView.totalPaddingLeft - textView.scrollX +
                        (layout.getPrimaryHorizontal(wordStart) + layout.getPrimaryHorizontal(wordEnd)) / 2f
                    val y = origin[1] + textView.totalPaddingTop - textView.scrollY +
                        layout.getLineBaseline(line) + layout.getLineAscent(line) / 2f
                    if (visible.contains(x.toInt(), y.toInt())) {
                        val nativeOffset = textView.getOffsetForPosition(x - origin[0], y - origin[1])
                        check(nativeOffset in wordStart until wordEnd) {
                            "Selection coordinates must hit the visible word, got offset $nativeOffset instead of $wordStart..$wordEnd"
                        }
                        point = floatArrayOf(x, y)
                        break
                    }
                }
                checkNotNull(point) { "No visible word was found for native selection" }
            }
            GeneralClickAction(Tap.LONG, coordinates, Press.FINGER).perform(uiController, view)
        }
    }
}
