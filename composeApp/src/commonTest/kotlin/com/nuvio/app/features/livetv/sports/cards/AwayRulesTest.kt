package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.FollowedTeam
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.TeamInfo
import com.nuvio.app.features.player.WindowKind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AwayRulesTest {
    private val minute = 60_000L
    private val now = 1_798_308_000_000L

    private fun AwayLimits.at(nowMs: Long, locked: Boolean = false, arrivedAt: Long? = null) =
        block(nowMs, now, locked, arrivedAt)

    @Test
    fun oneMinuteLiesBetweenAnyTwoSwitches() {
        val limits = AwayLimits()
        assertNull(limits.at(now))
        limits.switched(now, asked = false)
        assertEquals(AwayBlock.TOO_SOON, limits.at(now + minute - 1, arrivedAt = now))
        assertNull(limits.at(now + minute, arrivedAt = now))
        // After a switch the viewer asked for, and on the game Follow the action began on or came to with the app in front.
        limits.switched(now + 4 * minute, asked = true)
        assertEquals(AwayBlock.TOO_SOON, limits.at(now + 5 * minute - 1))
        assertNull(limits.at(now + 5 * minute))
        assertEquals(AwayBlock.TOO_SOON, AwayLimits().at(now + minute - 1, arrivedAt = now))
        assertNull(AwayLimits().at(now + minute, arrivedAt = now))
    }

    @Test
    fun onlyALoopRunsIntoTheHourlyLimit() {
        val limits = AwayLimits()
        repeat(AWAY_SWITCHES_AN_HOUR) { limits.switched(now + it * minute / 2, asked = false) }
        assertEquals(AwayBlock.HOURLY_LIMIT, limits.at(now + 41 * minute))
        assertEquals(FollowHold.HOUR_LIMIT, AwayBlock.HOURLY_LIMIT.hold)
        // The first one is an hour ago.
        assertNull(limits.at(now + 60 * minute))
        val asked = AwayLimits()
        repeat(100) { asked.switched(now + it * minute / 4, asked = true) }
        assertNull(asked.at(now + 40 * minute))
        // A switch a minute, the most there can be.
        val every = AwayLimits()
        for (i in 0 until 120) {
            assertNull(every.at(now + i * minute))
            every.switched(now + i * minute, asked = false)
        }
    }

    @Test
    fun newsWaitsOnlyForWhatEndsByItself() {
        assertEquals(setOf(AwayBlock.TOO_SOON, AwayBlock.NOT_PLAYING, AwayBlock.IN_CALL, AwayBlock.HOURLY_LIMIT), AwayBlock.entries.filter { it.passes }.toSet())
    }

    @Test
    fun aProviderThatDoesNotTellIsNamedByItsPlaceOnly() {
        assertEquals("second playlist doesn't say how many streams are in use: no switch to Reds - Blues", streamsUntoldLine(2, "Reds - Blues"))
        assertTrue(streamsUntoldLine(10, "x").startsWith("tenth playlist "))
        assertTrue(streamsUntoldLine(11, "x").startsWith("playlist 11 "))
        assertTrue(streamsUntoldLine(null, "x").startsWith("a source that is no playlist "))
    }

    @Test
    fun whateverComesFirstOnLeavingItWorksForTheWindowInTheEnd() {
        fun work(inFront: Boolean, window: WindowKind) = cardWork(inFront, window, playerOpen = true, frontWanted = true, awayWanted = true)
        // Not in front any more, then the window; and the other way round.
        assertEquals(listOf(CardWork.NONE, CardWork.NONE, CardWork.AWAY), listOf(WindowKind.NONE, WindowKind.IN_APP, WindowKind.AWAY).map { work(false, it) })
        assertEquals(listOf(CardWork.FRONT, CardWork.FRONT, CardWork.AWAY),
            listOf(work(true, WindowKind.IN_APP), work(true, WindowKind.AWAY), work(false, WindowKind.AWAY)))
        assertEquals(CardWork.NONE, cardWork(false, WindowKind.AWAY, playerOpen = false, frontWanted = true, awayWanted = true))
        assertEquals(CardWork.NONE, cardWork(false, WindowKind.AWAY, playerOpen = true, frontWanted = true, awayWanted = false))
    }

    @Test
    fun aClockSetBackDoesNotBlockForLongerThanTheGap() {
        val limits = AwayLimits()
        limits.switched(now + 300 * minute, asked = false)
        assertEquals(AwayBlock.TOO_SOON, limits.at(now, arrivedAt = now + 300 * minute))
        assertNull(limits.at(now + minute, arrivedAt = now + 300 * minute))
    }

    @Test
    fun aLostStreamIsNobodysPlaceToTake() = runTest {
        suspend fun decide(plays: Boolean, count: Pair<Int?, Int?>) =
            StreamLook(awayHolds(plays, "a"), emptyMap(), 2, { true }) { count }.decide("a").verdict
        // One stream allowed and one in use: ours while the window plays, someone else's once it doesn't.
        assertEquals(StreamVerdict.ALLOW_AFTER_CLOSING_OWN, decide(true, Pair(1, 1)))
        assertEquals(StreamVerdict.BLOCKED, decide(false, Pair(1, 1)))
        assertEquals(StreamVerdict.BLOCKED, decide(false, Pair(null, null)))
        // A place that is really free stays usable for a Switch the viewer pressed.
        assertEquals(StreamVerdict.ALLOW, decide(false, Pair(2, 1)))
    }

    @Test
    fun aStreamLostSinceTheQuestionStopsTheSwitch() {
        assertTrue(awayStillHeld("a", "a"))
        assertFalse(awayStillHeld("a", awayHolds(false, "a")))
        assertFalse(awayStillHeld("a", "b"))
        // Nothing was counted as ours, so nothing can be lost.
        assertTrue(awayStillHeld(null, "a"))
        assertTrue(awayStillHeld<String>(null, null))
    }

    @Test
    fun aWindowThatStandsStillAndACallStopIt() {
        val limits = AwayLimits()
        assertEquals(AwayBlock.NOT_PLAYING, limits.block(now, now, locked = false, plays = false))
        assertEquals(AwayBlock.IN_CALL, limits.block(now, now, locked = false, inCall = true))
        assertNull(limits.block(now, now, locked = false))
    }

    @Test
    fun aLockedPhoneAndTwoHoursAwayStopIt() {
        val limits = AwayLimits()
        assertEquals(AwayBlock.LOCKED, limits.at(now, locked = true))
        assertNull(limits.at(now + 120 * minute))
        assertEquals(AwayBlock.TOO_LONG_AWAY, limits.at(now + 120 * minute + 1))
        assertFalse(limits.isOver(now + 120 * minute, now))
        assertTrue(limits.isOver(now + 120 * minute + 1, now))
    }

    @Test
    fun tooManyConnectionsAndAFailureEndWithTheViewersReturn() {
        val limits = AwayLimits()
        limits.tooMany()
        assertEquals(AwayBlock.TOO_MANY_STREAMS, limits.at(now))
        assertFalse(limits.windowUsable)
        limits.back()
        assertNull(limits.at(now))
        limits.failed()
        assertEquals(AwayBlock.FAILED_BEFORE, limits.at(now))
        assertTrue(limits.isOver(now, now))
        limits.back()
        assertNull(limits.at(now))
        assertTrue(limits.windowUsable)
    }

    @Test
    fun onlyScoresOfOtherGamesAreTold() {
        assertTrue(awayNotifies(CardKind.SCORE, switchedOn = true, watched = false, followed = true, followWants = false))
        assertTrue(awayNotifies(CardKind.SCORE, switchedOn = true, watched = false, followed = false, followWants = true))
        assertFalse(awayNotifies(CardKind.SCORE, switchedOn = true, watched = false, followed = false, followWants = false))
        assertFalse(awayNotifies(CardKind.SCORE, switchedOn = true, watched = true, followed = true, followWants = true))
        assertFalse(awayNotifies(CardKind.SCORE, switchedOn = false, watched = false, followed = true, followWants = true))
        for (kind in listOf(CardKind.START, CardKind.FINAL, CardKind.BIG_PLAY)) {
            assertFalse(awayNotifies(kind, switchedOn = true, watched = false, followed = true, followWants = true))
        }
    }

    @Test
    fun anOldNotificationOrAFinishedGameNeverChangesTheWindow() {
        fun switches(at: Long = now, live: Boolean = true, open: Boolean = true, on: Boolean = true, usable: Boolean = true) =
            awayNoticeSwitchesWindow(now, at, live, open, on, usable)
        assertTrue(switches())
        assertTrue(switches(at = now - 10 * minute))
        assertFalse(switches(at = now - 10 * minute - 1))
        assertFalse(switches(live = false))
        assertFalse(switches(open = false))
        assertFalse(switches(on = false))
        assertFalse(switches(usable = false))
    }

    private fun score(league: String, word: CardWord) = CardEvent(
        CardKind.SCORE, word,
        CardGame("g", league, CardGameState.LIVE, now, "Reds at Blues", CardTeam("1", "Reds", "RED", 1), CardTeam("2", "Blues", "BLU", 0)), now
    )

    @Test
    fun theWordFitsTheSportAndHideScoresSaysNothing() {
        assertEquals(AwayWord.GOAL, awayWord(score("soccer/eng.1", CardWord.GOAL), false))
        assertEquals(AwayWord.TOUCHDOWN, awayWord(score("football/nfl", CardWord.TOUCHDOWN), false))
        assertEquals(AwayWord.FIELD_GOAL, awayWord(score("football/nfl", CardWord.FIELD_GOAL), false))
        assertEquals(AwayWord.RUN, awayWord(score("baseball/mlb", CardWord.SCORE), false))
        assertEquals(AwayWord.SCORE, awayWord(score("basketball/nba", CardWord.SCORE), false))
        for (word in listOf(CardWord.GOAL, CardWord.TOUCHDOWN, CardWord.SCORE)) {
            assertEquals(AwayWord.SOMETHING, awayWord(score("soccer/eng.1", word), true))
        }
    }

    @Test
    fun bothTeamsAreNamedInTheSportsOrder() {
        val game = score("soccer/eng.1", CardWord.GOAL).game
        assertEquals("Blues - Reds", awayNames(game, homeFirst = true))
        assertEquals("Reds - Blues", awayNames(game, homeFirst = false))
        assertEquals("Reds at Blues", awayNames(game.copy(away = null, home = null), homeFirst = true))
    }

    private fun side(league: String, id: String, home: Boolean) =
        Side(TeamInfo(league, id, id, id, id, null, null, null, null), "0", null, false, home)

    private fun game(league: String, away: String, home: String, state: GameState = GameState.LIVE, startMs: Long = now) =
        SportsEvent("$league:$away-$home", league, startMs, true, state, "$away at $home", null, null, side(league, away, false), side(league, home, true))

    @Test
    fun onlyLeaguesWhereAFollowedTeamPlaysNowOrSoonAreRead() {
        val nfl = "football/nfl"
        val nba = "basketball/nba"
        val follows = SportsFollows(teams = listOf(FollowedTeam(nfl, "8", "Lions", "DET", null, null)))
        assertEquals(setOf(nfl), awayTeamLeagues(listOf(game(nfl, "8", "3"), game(nba, "1", "2")), now, emptySet(), follows))
        assertEquals(emptySet(), awayTeamLeagues(listOf(game(nfl, "3", "4")), now, emptySet(), follows))
        assertEquals(emptySet(), awayTeamLeagues(listOf(game(nfl, "8", "3", GameState.POST)), now, emptySet(), follows))
        assertEquals(emptySet(), awayTeamLeagues(listOf(game(nfl, "8", "3", GameState.PRE, now + 90 * minute)), now, emptySet(), follows))
        assertEquals(emptySet(), awayTeamLeagues(listOf(game(nfl, "8", "3")), now, setOf(nfl), follows))
    }
}
