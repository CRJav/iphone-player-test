package com.nuvio.app.core.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ScrollWatchTest {
    @Test
    fun gapsAreCountedFromTheFrameTimes() {
        val gaps = gapsOf(8, 8, 8, 13, 26, 51, 12)

        assertEquals(7, gaps.frames)
        assertEquals(126 * MILLI, gaps.nanos)
        assertEquals(12, gaps.usualMillis)
        assertEquals(51 * MILLI, gaps.worst)
        assertEquals(listOf(3, 2, 1), listOf(gaps.over12, gaps.over25, gaps.over50))
    }

    @Test
    fun theTimeTheAppWasAwayIsNoGap() {
        val gaps = gapsOf(8, 6_000, 8)

        assertEquals(2, gaps.frames)
        assertEquals(8 * MILLI, gaps.worst)
    }

    @Test
    fun theLongGapNamesWhatTheFrameBeforeItHasDrawn() {
        val answered = ScrollEvent.ROW_ANSWERED.bit
        val later = ScrollGaps().apply {
            frame(100 * MILLI, 0)
            frame(108 * MILLI, answered)
            frame(182 * MILLI, 0)
            frame(190 * MILLI, ScrollEvent.DETAILS.bit)
        }
        val fromTheStart = ScrollGaps().apply {
            frame(100 * MILLI, answered)
            frame(174 * MILLI, 0)
        }

        assertEquals(listOf(74 * MILLI, 74 * MILLI), listOf(later.worst, fromTheStart.worst))
        assertEquals(listOf(answered, answered), listOf(later.worstEvents, fromTheStart.worstEvents))
    }

    @Test
    fun aLineTellsWhatFellIntoTheScroll() {
        val gaps = gapsOf(8, 8, 74, 8, 30, worstEvents = ScrollEvent.ROW_ANSWERED.bit or ScrollEvent.DETAILS.bit)
        val events = ScrollEvents().apply {
            add(ScrollEvent.DECODE, 41 * MILLI)
            add(ScrollEvent.DECODE, 9 * MILLI)
            add(ScrollEvent.PAGE)
            add(ScrollEvent.ROW_ANSWERED)
            add(ScrollEvent.ROW_ANSWERED)
            add(ScrollEvent.FROM_NETWORK)
        }

        assertEquals(
            "Scroll: Disney+ home down, began +812.3s, 0.1 s, 5 frames, usual 8 ms, worst 74 ms (row answered, details), " +
                "over 12/25/50 ms: 2/2/1, visit 1, during it: page drawn anew 1, row answered 2, " +
                "picture from network 1, decoding 2 in 50 ms (longest 41), garbage collections 2",
            ScrollRecord("Disney+ home", ScrollKind.LIST.direction(0, 5), 1, gaps, events, 2, started = 812_345).line(),
        )
        assertEquals(
            "Scroll: Home sideways, began +0.0s, 0.0 s, 1 frames, usual 8 ms, worst 8 ms (nothing noted), " +
                "over 12/25/50 ms: 0/0/0, visit 3, during it: nothing noted",
            ScrollRecord("Home", ScrollKind.ROW.direction(0, 0), 3, gapsOf(8), ScrollEvents(), 0, started = 0).line(),
        )
    }

    @Test
    fun directionComesFromThePlacesOfTheList() {
        assertEquals("down", ScrollKind.LIST.direction(1, 2))
        assertEquals("up", ScrollKind.LIST.direction(2, 1))
        assertEquals("up and down", ScrollKind.LIST.direction(1, 1))
    }

    @Test
    fun theTwentyWorstAreKeptAndAllAreInTheTotals() {
        val log = ScrollLog()
        for (worst in 1..25) log.add(scroll("Home", visit = 2, worst))
        log.add(scroll("Netflix shows", visit = 1, 60))
        log.add(scroll("Netflix shows", visit = 2, 30))
        val lines = log.lines()

        // 60, 30 and 25 down to 8.
        assertEquals(22, lines.size)
        assertEquals(
            listOf(60, 30) + (25 downTo 8),
            lines.take(20).map { it.substringAfter("worst ").substringBefore(" ms").toInt() },
        )
        assertEquals(log.totals(), lines.drop(20))
        assertEquals(
            listOf(
                "Scroll total: Netflix shows, 2 scrolls, 0.1 s, over 12/25/50 ms: 2/2/1 (first visit 1/1/1), worst 60 ms",
                "Scroll total: Home, 25 scrolls, 0.3 s, over 12/25/50 ms: 13/0/0 (first visit 0/0/0), worst 25 ms",
            ),
            log.totals(),
        )
    }

    @Test
    fun visitsAreCountedForEachPage() {
        val log = ScrollLog()

        assertEquals(listOf(1, 2, 1), listOf("Home", "Home", "Hulu home").map(log::beginVisit))
    }

    private fun scroll(page: String, visit: Int, worst: Int) =
        ScrollRecord(page, "down", visit, gapsOf(worst), ScrollEvents(), 0, started = 0)

    /** The [worstEvents] come with the longest gap. */
    private fun gapsOf(vararg millis: Int, worstEvents: Int = 0) = ScrollGaps().apply {
        var now = MILLI
        frame(now, 0)
        for (gap in millis) {
            now += gap * MILLI
            frame(now, if (gap == millis.max()) worstEvents else 0)
        }
    }

    private companion object {
        const val MILLI = 1_000_000L
    }
}
