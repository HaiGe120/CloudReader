package io.github.haige120.cloudreader

import java.util.concurrent.Executor
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTranslationEngineTest {
    @Test fun tallerDownloadPromptStaysBelowWordWhenSearchKeyboardCloses() {
        // A temporarily shorter window still has much more space below the selected word.
        assertEquals(250, translationCardTop(70, 490, 148, 307, 240))
        assertEquals(307, translationCardTop(70, 780, 148, 307, 240))
        // A selection near the end of the page must leave room for the toolbar above.
        assertEquals(342, translationCardTop(70, 780, 582, 741, 240))
    }

    @Test fun prefersExactMatchThenRegionalVariant() {
        val installed = listOf("fr-CA", "fr-FR", "de")
        assertEquals("fr-FR", ReaderTranslationEngine.matchingTarget("fr-fr", installed))
        assertEquals("de", ReaderTranslationEngine.matchingTarget("de-DE", installed))
        assertEquals("fr", ReaderTranslationEngine.matchingTarget("fr-Latn-CA", listOf("fr")))
        assertNull(ReaderTranslationEngine.matchingTarget("it", installed))
        assertNull(ReaderTranslationEngine.matchingTarget("en-US", listOf("en-US")))
        assertNull(ReaderTranslationEngine.matchingTarget("", listOf("")))
    }

    @Test fun preservesChineseScriptWhenMatchingLanguagePacks() {
        val installed = listOf("zh-CN", "zh-TW")
        assertEquals("zh-TW", ReaderTranslationEngine.matchingTarget("zh-Hant", installed))
        assertEquals("zh-CN", ReaderTranslationEngine.matchingTarget("zh-Hans", installed.reversed()))
        assertEquals("zh-Hant", ReaderTranslationEngine.matchingTarget("zh-HK", listOf("zh-Hant")))
        assertNull(ReaderTranslationEngine.matchingTarget("zh-Hant", listOf("zh", "zh-SG", "zh-Hans")))
        assertNull(ReaderTranslationEngine.matchingTarget("zh-Hans", listOf("zh-MO", "zh-Hant")))
    }

    @Test fun downloadableTargetsRemainSelectableWithoutASystemService() {
        val targets = ReaderTranslationEngine.supported()
        assertTrue("zh-Hans" in targets && "fr" in targets && "en" !in targets)
        assertEquals("zh", ReaderTranslationEngine.modelLanguage("zh-Hans"))
        assertEquals("zh", ReaderTranslationEngine.modelLanguage("zh-CN"))
        assertEquals("fr", ReaderTranslationEngine.modelLanguage("fr-CA"))
        assertNull(ReaderTranslationEngine.modelLanguage("zh-TW"))
        assertNull(ReaderTranslationEngine.modelLanguage("zh-Hant"))
        assertNull(ReaderTranslationEngine.modelLanguage("en-US"))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun stalledServiceHasOneBoundedProbeAndDoesNotDelayFollowingSelections() = runTest {
        val tasks = mutableListOf<Runnable>()
        val probe = TranslationCapabilityProbe<String>({ testScheduler.currentTime }, Executor { tasks.add(it) })
        val first = async { probe.read { listOf("fr") } }
        val second = async { probe.read { listOf("de") } }
        assertTrue(first.await().isEmpty())
        assertTrue(second.await().isEmpty())
        assertEquals(1, tasks.size)
        assertEquals(1_500L, testScheduler.currentTime)
        repeat(8) { assertTrue(probe.read { error("No extra call") }.isEmpty()) }
        assertEquals(1_500L, testScheduler.currentTime)
        assertEquals(1, tasks.size)
        tasks.single().run()
    }

    @Test fun missingSystemPermissionDoesNotHideLanguagesForever() = runTest {
        var now = 0L
        val probe = TranslationCapabilityProbe<String>({ now }, Executor { it.run() })
        assertTrue(probe.read { throw SecurityException() }.isEmpty())
        assertTrue(probe.read { listOf("not queried") }.isEmpty())
        now += 30_000
        assertEquals(listOf("fr"), probe.read { listOf("fr") })
    }
}
