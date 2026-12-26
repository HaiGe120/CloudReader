package io.github.haige120.cloudreader

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses a private temporary image fixture, no database or user preferences. */
@RunWith(AndroidJUnit4::class)
class ComicReaderContentTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun scrollAndFacingPagesShareTheCurrentPageAndSupportOddFinalSpreads() {
        val directory = File(compose.activity.cacheDir, "comic-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        try {
            val files = List(5) { index ->
                val bitmap = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.rgb(30 * index, 64, 100))
                File(directory, "$index.png").apply {
                    outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    bitmap.recycle()
                }
            }
            val page = AtomicInteger(1)
            val layout = mutableStateOf(ReaderLayout.SCROLL)
            val target = mutableStateOf<Int?>(null)
            compose.setContent {
                MaterialTheme {
                    ComicReaderContent(
                        images = files, appearance = ReadingAppearance(layout = layout.value), widthDp = 800,
                        initialPage = page.get(), requestedPage = target.value, onRequestHandled = { target.value = null },
                        onPage = { page.set(it) }, onTap = {}, modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            awaitPage(2)
            compose.onNodeWithContentDescription("Comic page 2").performTouchInput { swipeUp() }
            compose.waitUntil(5_000) { page.get() >= 2 }
            compose.runOnIdle { target.value = 3 }
            compose.waitUntil(5_000) { page.get() == 3 && target.value == null }
            compose.runOnIdle { layout.value = ReaderLayout.SPREAD }
            awaitPage(3)
            awaitPage(4)
            compose.runOnIdle { assertEquals(2, page.get()); target.value = 4 }
            compose.waitUntil(5_000) { page.get() == 4 && target.value == null }
            awaitPage(5)
            compose.runOnIdle { assertEquals(4, page.get()) }
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun awaitPage(number: Int) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("Comic page $number").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Comic page $number").assertIsDisplayed()
    }
}
