package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.ScoringPlay
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsScoreDelay
import com.nuvio.app.features.livetv.sports.TeamInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class SportsScoreDelayTest {

    private fun team(id: String) = TeamInfo("nfl", id, id, id, id, null, null, null, null)

    private fun game(away: String, home: String, state: GameState = GameState.LIVE, status: String = "1st 10:00", start: Long = 0L) =
        SportsEvent(
            id = "g1", leagueId = "nfl", startMs = start, hasTime = true, state = state,
            title = "A at B", subtitle = null, status = status,
            away = Side(team("A"), away, null, false, false),
            home = Side(team("B"), home, null, false, true)
        )

    @Test
    fun offShowsTheNewestRightAway() {
        val d = SportsScoreDelay()
        val raw = listOf(game("7", "0"))
        assertSame(raw, d.apply(raw, 0, 1_000, liveVideo = false))
        assertNull(d.nextChangeAt.value)
    }

    @Test
    fun aChangeWaitsForTheDelay() {
        val d = SportsScoreDelay()
        d.apply(listOf(game("0", "0")), 30_000, 0, liveVideo = false)
        // A touchdown arrives at 10 s: still 0–0 until 40 s.
        assertEquals("0", d.apply(listOf(game("7", "0", status = "1st 8:00")), 30_000, 10_000, liveVideo = false).single().away?.score)
        assertEquals(40_000L, d.nextChangeAt.value)
        assertEquals("1st 10:00", d.apply(listOf(game("7", "0", status = "1st 8:00")), 30_000, 39_999, liveVideo = false).single().status)
        val shown = d.apply(listOf(game("7", "0", status = "1st 8:00")), 30_000, 40_000, liveVideo = false).single()
        assertEquals("7", shown.away?.score)
        assertEquals("1st 8:00", shown.status)
        assertNull(d.nextChangeAt.value)
    }

    @Test
    fun finalAndKickoffAreHeldBackToo() {
        val d = SportsScoreDelay()
        d.apply(listOf(game("", "", state = GameState.PRE, status = "", start = 60_000)), 60_000, 0, liveVideo = false)
        assertEquals(GameState.PRE, d.apply(listOf(game("0", "0")), 60_000, 5_000, liveVideo = false).single().state)
        assertEquals(GameState.LIVE, d.apply(listOf(game("0", "0")), 60_000, 65_000, liveVideo = false).single().state)
        d.apply(listOf(game("21", "14", state = GameState.POST, status = "Final")), 60_000, 100_000, liveVideo = false)
        assertEquals(GameState.LIVE, d.apply(listOf(game("21", "14", state = GameState.POST, status = "Final")), 60_000, 150_000, liveVideo = false).single().state)
        assertEquals("Final", d.apply(listOf(game("21", "14", state = GameState.POST, status = "Final")), 60_000, 160_000, liveVideo = false).single().status)
    }

    private val hours = 5 * 60 * 60_000L
    private val over = game("21", "14", state = GameState.POST, status = "Final")

    @Test
    fun aFinalAfterAGapShowsAtOnceAndTheNextChangeWaits() {
        val d = SportsScoreDelay()
        d.apply(listOf(game("7", "0")), 30_000, 0, liveVideo = false)
        d.resumed("nfl", hours)
        assertEquals("Final", d.apply(listOf(over), 30_000, hours + 10, liveVideo = false).single().status)
        assertNull(d.nextChangeAt.value)
        // A corrected score a minute later is held back as always.
        val corrected = game("22", "14", state = GameState.POST, status = "Final")
        assertEquals("21", d.apply(listOf(corrected), 30_000, hours + 60_000, liveVideo = false).single().away?.score)
        assertEquals(hours + 90_000, d.nextChangeAt.value)
        assertEquals("22", d.apply(listOf(corrected), 30_000, hours + 90_000, liveVideo = false).single().away?.score)
    }

    @Test
    fun theOldScoresOnceMoreDoNotUseTheGapUp() {
        val d = SportsScoreDelay()
        d.apply(listOf(game("7", "0")), 30_000, 0, liveVideo = false)
        d.resumed("nfl", hours)
        assertEquals("1st 10:00", d.apply(listOf(game("7", "0")), 30_000, hours + 5, liveVideo = false).single().status)
        assertEquals("Final", d.apply(listOf(over), 30_000, hours + 10, liveVideo = false).single().status)
        assertNull(d.nextChangeAt.value)
    }

    @Test
    fun savedScoresThatArriveAfterTheGapWasNotedDoNotHoldTheFinalBack() {
        val d = SportsScoreDelay()
        d.resumed("nfl", hours)
        // Right after a start: the saved scores get here only now, seen for the first time.
        assertEquals(GameState.LIVE, d.apply(listOf(game("7", "0")), 30_000, hours + 5, liveVideo = false).single().state)
        assertEquals("Final", d.apply(listOf(over), 30_000, hours + 10, liveVideo = false).single().status)
        assertNull(d.nextChangeAt.value)
        // The change after that waits, also within the minute.
        val corrected = game("22", "14", state = GameState.POST, status = "Final")
        assertEquals("21", d.apply(listOf(corrected), 30_000, hours + 20_000, liveVideo = false).single().away?.score)
        assertEquals(hours + 50_000, d.nextChangeAt.value)
    }

    @Test
    fun aGameThatChangesLongAfterTheGapIsHeldBack() {
        fun changedAfter(ms: Long): SportsEvent {
            val d = SportsScoreDelay()
            d.apply(listOf(game("7", "0")), 30_000, 0, liveVideo = false)
            d.resumed("nfl", hours)
            // The first scores after the gap say the same.
            d.apply(listOf(game("7", "0")), 30_000, hours + 10, liveVideo = false)
            return d.apply(listOf(over), 30_000, hours + ms, liveVideo = false).single()
        }
        assertEquals(GameState.POST, changedAfter(60_000).state)
        assertEquals(GameState.LIVE, changedAfter(60_001).state)
    }

    /** 14-0 comes 40 s after the gap; [liveVideo]: a channel was opened before that. */
    private fun SportsScoreDelay.touchdownAfterTheGap(liveVideo: Boolean) =
        apply(listOf(game("14", "0")), 30_000, hours + 40_000, liveVideo).single().away?.score

    @Test
    fun aGameFirstSeenAfterTheGapIsHeldBackOnceAChannelIsOpen() {
        fun firstSeen() = SportsScoreDelay().also {
            it.resumed("nfl", hours)
            assertEquals("7", it.apply(listOf(game("7", "0")), 30_000, hours + 5, liveVideo = false).single().away?.score)
        }
        val d = firstSeen()
        assertEquals("7", d.touchdownAfterTheGap(liveVideo = true))
        assertEquals(hours + 70_000, d.nextChangeAt.value)
        assertEquals("14", d.apply(listOf(game("14", "0")), 30_000, hours + 70_000, liveVideo = true).single().away?.score)
        assertEquals("14", firstSeen().touchdownAfterTheGap(liveVideo = false))
    }

    @Test
    fun aGameUnchangedAtTheReturnIsHeldBackOnceAChannelIsOpen() {
        fun unchanged() = SportsScoreDelay().also {
            it.apply(listOf(game("7", "0")), 30_000, 0, liveVideo = false)
            it.resumed("nfl", hours)
            it.apply(listOf(game("7", "0")), 30_000, hours + 10, liveVideo = false)
        }
        val d = unchanged()
        assertEquals("7", d.touchdownAfterTheGap(liveVideo = true))
        assertEquals(hours + 70_000, d.nextChangeAt.value)
        assertEquals("14", unchanged().touchdownAfterTheGap(liveVideo = false))
    }

    @Test
    fun aGapOfOneLeagueLeavesTheOthersHeldBack() {
        val d = SportsScoreDelay()
        fun other(ev: SportsEvent) = ev.copy(id = "g2", leagueId = "nba")
        d.apply(listOf(game("7", "0"), other(game("7", "0"))), 30_000, 0, liveVideo = false)
        d.resumed("nfl", hours)
        val shown = d.apply(listOf(over, other(over)), 30_000, hours + 10, liveVideo = false)
        assertEquals(listOf(GameState.POST, GameState.LIVE), shown.map { it.state })
        assertEquals(hours + 30_010, d.nextChangeAt.value)
    }

    @Test
    fun aChangeStillWaitingFromBeforeTheGapIsDropped() {
        val d = SportsScoreDelay()
        d.apply(listOf(game("0", "0")), 30_000, 0, liveVideo = false)
        d.apply(listOf(game("7", "0", status = "1st 8:00")), 30_000, 10_000, liveVideo = false)
        assertEquals(40_000L, d.nextChangeAt.value)
        d.resumed("nfl", 20_000)
        assertEquals("Final", d.apply(listOf(over), 30_000, 20_010, liveVideo = false).single().status)
        assertNull(d.nextChangeAt.value)
    }

    @Test
    fun switchedOffItForgetsTheGap() {
        val d = SportsScoreDelay()
        d.resumed("nfl", hours)
        d.apply(listOf(game("7", "0")), 0, hours + 10, liveVideo = false)
        // On again, the game last seen before that gap's time: only a gap still known would let its change through.
        d.apply(listOf(game("7", "0")), 30_000, hours - 10_000, liveVideo = false)
        assertEquals(GameState.LIVE, d.apply(listOf(over), 30_000, hours + 5_000, liveVideo = false).single().state)
    }

    @Test
    fun scoringPlaysStopAtTheShownScore() {
        val plays = listOf(
            ScoringPlay("1st", "A", "TD", "7", "0"),
            ScoringPlay("2nd", "B", "TD", "7", "7"),
            ScoringPlay("2nd", "A", "FG", "10", "7")
        )
        assertEquals(2, SportsScoreDelay.playsUpTo(plays, game("7", "7")).size)
        assertEquals(0, SportsScoreDelay.playsUpTo(plays, game("", "", state = GameState.PRE)).size)
    }
}
