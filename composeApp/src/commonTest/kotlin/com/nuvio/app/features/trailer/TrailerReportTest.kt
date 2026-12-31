package com.nuvio.app.features.trailer

import com.nuvio.app.features.livetv.model.ReportShortener
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrailerReportTest {
    private var time = 5_000L
    private val records = mutableListOf<TrailerRecord>()
    private val watch = TrailerWatch("Netflix", now = { time }, add = { records += it })
    private val found = TrailerFound(TrailerPlaybackSource("https://example.com/a"), "first trailer", "visionos", ahead = true)

    private fun pass(ms: Long) {
        time += ms
    }

    private fun lines() = records.map { it.line() }

    @Test
    fun aTrailerThatPlaysGivesOneLineWithItsSteps() {
        watch.stands(true)
        pass(300)
        watch.stands(true)
        watch.known()
        pass(100)
        watch.asks()
        pass(500)
        watch.answered(found)
        pass(900)
        watch.shows()
        watch.shows()
        watch.left()
        assertEquals(
            listOf(
                "Trailer: Netflix, began +5.0s, first picture after 1.8 s (details 0.3, pause 0.1, lookup 0.5, player 0.9), " +
                    "first trailer, from visionos, looked up ahead",
            ),
            lines(),
        )
    }

    @Test
    fun aTrailerThatDoesNotPlaySaysWhy() {
        watch.stands(true)
        watch.known()
        watch.asks()
        pass(400)
        watch.answered(TrailerFound(null, "nothing to play"))
        assertEquals("Trailer: Netflix, began +5.0s, none after 0.4 s (details 0.0, pause 0.0, lookup 0.4): nothing to play", lines().single())

        watch.stands(false)
        watch.stands(true)
        watch.known()
        watch.asks()
        watch.answered(found)
        pass(15_000)
        watch.gaveNoPicture()
        assertTrue(lines().last().endsWith("player 15.0), first trailer, from visionos, looked up ahead: no picture came"), lines().last())
    }

    @Test
    fun goingOnIsWorthALineOnlyAfterAWait() {
        watch.stands(true)
        pass(60_000)
        watch.left()
        assertEquals(0, records.size, "nothing was looked for")
        watch.stands(false)
        watch.stands(true)
        watch.known()
        watch.asks()
        pass(2_999)
        watch.stands(false)
        assertEquals(0, records.size)
        watch.stands(true)
        watch.known()
        watch.asks()
        pass(3_000)
        watch.stands(false)
        assertEquals("left before it came", records.single().reason)
    }

    @Test
    fun theLogKeepsTheLatestAndCountsAll() {
        val log = TrailerLog()
        assertNull(log.total())
        assertEquals(emptyList(), log.lines())
        repeat(30) { i ->
            log.add(TrailerRecord("Hulu", 0, 100, 100, 100L * i, 100, "visionos", i % 2 == 0, "first trailer", null))
        }
        log.add(TrailerRecord("Hulu", 0, 100, 100, 100, null, null, false, null, "nothing to play"))
        assertEquals(21, log.lines().size)
        assertEquals("Trailer total: 30 of 31 played, first picture usually after 1.8 s (longest 3.2), 15 looked up ahead", log.total())
    }

    @Test
    fun theShortReportGivesUpTrailersBeforeAnythingThatMatters() {
        val trailers = listOf(
            TrailerRecord("Netflix", 0, 100, 100, 15_450, null, null, false, null, "nothing to play"),
            TrailerRecord("Hulu", 0, 100, 100, 4_500, 5_000, "android", true, "separate files", "no picture came"),
            TrailerRecord("Peacock", 0, 100, 100, 4_500, null, null, true, null, "no answer"),
        ).map { "+9.0s  ${it.line()}" }
        val others = listOf("+1.0s  Playlist A failed", "+2.0s  Guide stored in 3.1 s")
        val short = ReportShortener.shorten("phone", others.take(1) + trailers + others.drop(1), limit = 150)
        assertTrue("Playlist A" in short && "Guide" in short, short)
        assertTrue("Trailer" !in short, short)
    }
}
