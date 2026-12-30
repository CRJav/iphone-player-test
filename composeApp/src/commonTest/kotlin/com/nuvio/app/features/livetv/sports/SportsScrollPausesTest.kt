package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How long a background search may wait for scrolls ([SportsMatcher.ScrollPauses]). */
class SportsScrollPausesTest {
    private val waits = ArrayList<Long>()

    private fun pauses(allowed: () -> Boolean = { true }, took: (Long) -> Long = { it }, scrolling: () -> Boolean) =
        SportsMatcher.ScrollPauses(allowed, scrolling) { ms ->
            waits += ms
            took(ms)
        }

    @Test
    fun allWaitsOfASearchTogetherAreTenSecondsAtMost() {
        var left = 100
        val budget = pauses { left-- > 0 }
        budget.waitWhileScrolling()
        val first = waits.sum()
        assertTrue(first in 1L..9_999L)
        // The next scroll has only what the first one left.
        left = Int.MAX_VALUE
        budget.waitWhileScrolling()
        assertEquals(10_000L, waits.sum())
        assertEquals(10_000L, budget.pausedMs)
        val count = waits.size
        budget.waitWhileScrolling()
        assertEquals(count, waits.size)
    }

    @Test
    fun itGoesOnWhenTheScrollEnds() {
        val budget = pauses { waits.size < 3 }
        budget.waitWhileScrolling()
        assertEquals(3, waits.size)
        assertTrue(waits.all { it <= 100L })
        assertEquals(waits.sum(), budget.pausedMs)
    }

    @Test
    fun withoutAScrollThereIsNoWait() {
        pauses { false }.waitWhileScrolling()
        assertEquals(0, waits.size)
    }

    @Test
    fun aViewerWhoWaitsForTheSearchEndsThePause() {
        pauses(allowed = { false }) { true }.waitWhileScrolling()
        assertEquals(0, waits.size)
        pauses(allowed = { waits.size < 2 }) { true }.waitWhileScrolling()
        assertEquals(2, waits.size)
    }

    @Test
    fun aSleepThatTookLongerCountsInFull() {
        val budget = pauses(took = { 4_000L }) { true }
        budget.waitWhileScrolling()
        assertEquals(3, waits.size)
    }
}
