package com.nuvio.app.features.livetv.sports

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The feeds keep their answers in one place for the whole app, so every test asks for a league or day of its own. */
class SportsOtherFeedsTest {
    private val day = "20270115"
    private fun season(vararg ids: String) =
        "{\"events\":[" + ids.joinToString(",") { "{\"id\":\"$it\",\"date\":\"2027-01-15T15:00Z\"}" } + "]}"

    private fun bar(list: String) = "{\"SiteKit\":{\"Scorebar\":$list}}"
    private fun schedule(list: String) = "{\"SiteKit\":{\"Schedule\":$list}}"

    @Test
    fun aFailedRequestIsAFailureNotADayWithoutGames() = runTest {
        for (path in listOf("cricket/t1", "cricket/panel", "hockeytech/ahl", "milb/901")) {
            val e = assertFailsWith<FeedError>(path) { OtherFeeds.scoreboard(path, "20270201", "20270201") { throw FeedError("HTTP 503") } }
            assertEquals("HTTP 503", e.message)
        }
    }

    @Test
    fun oneFailedRequestOfADayFailsTheDay() = runTest {
        // The score bar came, the season didn't.
        assertFailsWith<FeedError> {
            OtherFeeds.scoreboard("hockeytech/echl", day, day) { url -> if ("view=scorebar" in url) bar("[]") else throw FeedError("HTTP 503") }
        }
        // The league came, its season didn't.
        assertFailsWith<FeedError> {
            OtherFeeds.scoreboard("cricket/t2", day, day) { url -> if ("season=" in url) throw FeedError("HTTP 500") else season("a") }
        }
    }

    @Test
    fun anAnswerWithoutGamesIsNoFailure() = runTest {
        val empty = "{\"events\":[]}"
        assertEquals(empty, OtherFeeds.scoreboard("cricket/t3", day, day) { empty }.raw)
        assertEquals(empty, OtherFeeds.scoreboard("cricket/panel", "20270202", "20270202") { "{\"scores\":[]}" }.raw)
        assertEquals(empty, OtherFeeds.scoreboard("hockeytech/pwhl", day, day) { url -> if ("view=scorebar" in url) bar("[]") else schedule("[]") }.raw)
        assertEquals(empty, OtherFeeds.scoreboard("milb/902", day, day) { "{\"dates\":[]}" }.raw)
    }

    @Test
    fun anAnswerThatIsSomethingElseIsAFailure() = runTest {
        assertFailsWith<FeedError> { OtherFeeds.scoreboard("cricket/panel", "20270203", "20270203") { "{\"message\":\"no\"}" } }
        assertFailsWith<FeedError> { OtherFeeds.scoreboard("hockeytech/ohl", day, day) { "{\"error\":\"no\"}" } }
        assertFailsWith<FeedError> { OtherFeeds.scoreboard("milb/903", day, day) { "{\"message\":\"no\"}" } }
    }

    @Test
    fun aYearWithoutASeasonIsNoFailure() = runTest {
        // ESPN answers HTTP 404 for a season that isn't there (yet).
        val read = OtherFeeds.scoreboard("cricket/t4", "20261231", "20270101") { url ->
            when {
                "season=2027" in url -> throw FeedError("HTTP 404")
                "season=" in url -> "{\"events\":[{\"id\":\"a\",\"date\":\"2026-12-31T15:00Z\"}]}"
                else -> "{\"events\":[]}"
            }
        }
        assertTrue("\"a\"" in read.raw)
    }

    @Test
    fun aKeptAnswerKeepsItsAge() = runTest {
        var requests = 0
        val get: suspend (String) -> String = { requests++; "{\"dates\":[]}" }
        val first = OtherFeeds.scoreboard("milb/904", day, day, get)
        assertEquals(first.at, OtherFeeds.scoreboard("milb/904", day, day, get).at)
        assertEquals(1, requests)
        // The cache itself, with a clock of its own.
        var now = 1_000L
        val cache = SportsFeedCache { now }
        cache.getAged("a", 60_000L) { "x" }
        now = 40_000L
        assertEquals(1_000L, cache.getAged("a", 60_000L) { "y" }.at)
        now = 61_000L
        val again = cache.getAged("a", 60_000L) { "y" }
        assertEquals("y" to 61_000L, again.value to again.at)
    }

    @Test
    fun aStoppedRequestIsNeitherAnAnswerNorAFailure() = runTest {
        val started = CompletableDeferred<Unit>()
        var ended = false
        val job = launch {
            sportsRead { OtherFeeds.scoreboard("cricket/t5", day, day) { started.complete(Unit); awaitCancellation() } }
            ended = true
        }
        started.await()
        job.cancel()
        job.join()
        assertFalse(ended)
        // Nothing of it was kept: the next one asks again.
        assertTrue("\"b\"" in OtherFeeds.scoreboard("cricket/t5", day, day) { season("b") }.raw)
    }
}
