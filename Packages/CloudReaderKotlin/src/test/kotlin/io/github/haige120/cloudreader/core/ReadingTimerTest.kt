package io.github.haige120.cloudreader.core

import io.github.haige120.cloudreader.core.application.ReadingTimer
import org.junit.Assert.*
import org.junit.Test

class ReadingTimerTest {
    private var time = 1_000L
    private val saved = mutableMapOf<String, Long>()
    private val transitions = mutableListOf<Boolean?>()
    private fun timer() = ReadingTimer({ saved[it] ?: 0 }, { id, value -> saved[id] = value },
        now = { time }, publish = { _, running -> transitions += running })

    @Test fun leavingAndReopeningOnlyCountsFocusedTime() {
        val timer = timer()
        val session = timer.Session("a")
        session.resume()
        time += 2_250
        session.resume()
        session.pause()
        session.pause()
        time += 3_600_000
        assertEquals(2_250L, timer.elapsed("A"))
        session.resume()
        time += 750
        session.close()
        session.resume()
        time += 600_000
        assertEquals(listOf(true, false, true, null), transitions)
        val reopened = timer().Session("A")
        reopened.resume()
        time += 2_000
        assertEquals(5_000L, reopened.elapsed())
    }

    @Test fun stalePauseAndCloseCannotOverwriteAnotherReader() {
        val timer = timer()
        val first = timer.Session("a")
        val second = timer.Session("b")
        first.resume()
        time += 20_000
        second.resume()
        time += 5_000
        first.close()
        first.pause()
        time += 2_000
        second.pause()
        assertEquals(20_000L, timer.elapsed("a"))
        assertEquals(7_000L, timer.elapsed("b"))
        assertEquals(listOf(true, false, true, false), transitions)
    }

    @Test fun replacementWindowOfSameBookContinuesFromLastInterval() {
        val timer = timer()
        val first = timer.Session("a")
        val second = timer.Session("A")
        first.resume()
        time += 1_250
        second.resume()
        time += 3_750
        first.checkpoint()
        first.close()
        second.close()
        assertEquals(5_000L, saved["A"])
    }

    @Test fun interruptionOnlyRestoresCompletedIntervals() {
        val session = timer().Session("a")
        session.resume()
        repeat(2) { time += ReadingTimer.CHECKPOINT_MS; session.checkpoint() }
        time += 999_000
        assertEquals(30_000L, timer().elapsed("a"))
        assertEquals(0L, timer().elapsed("b"))
    }

    @Test fun hoursNeverWrapAndInvalidTotalsAreClamped() {
        saved["A"] = -100
        assertEquals(0L, timer().elapsed("a"))
        assertEquals("0:00", ReadingTimer.formatted(-1))
        assertEquals("59:59", ReadingTimer.formatted(3_599_999))
        assertEquals("1:00:00", ReadingTimer.formatted(3_600_000))
        assertEquals("25:00:01", ReadingTimer.formatted(90_001_000))
    }
}
