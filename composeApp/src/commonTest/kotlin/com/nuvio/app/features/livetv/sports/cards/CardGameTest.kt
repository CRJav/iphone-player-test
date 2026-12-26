package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.TeamInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardGameTest {

    private val nfl = "football/nfl"
    private val nhl = "hockey/nhl"
    private val college = "basketball/mens-college-basketball"

    private fun side(id: String, score: String?, home: Boolean, ball: Boolean = false, league: String = nfl) = Side(
        team = TeamInfo(
            leagueId = league, id = id, name = "Team $id", fullName = "City Team $id", abbr = "T$id",
            location = null, color = null, altColor = null, logo = null
        ),
        score = score, record = null, winner = false, home = home, onOffense = ball
    )

    private fun event(
        state: GameState = GameState.LIVE,
        league: String = nfl,
        status: String? = "4th · 2:56",
        away: Side? = side("1", "14", home = false, ball = true, league = league),
        home: Side? = side("2", "10", home = true, league = league),
        situation: String? = "T1 ball · 2nd & 7 at T2 38",
        statusCode: String? = null,
        noteCode: String? = null
    ) = SportsEvent(
        id = "e1", leagueId = league, startMs = 5_000L, hasTime = true, state = state, title = "T1 at T2", subtitle = null,
        status = status, away = away, home = home, situation = situation, espnId = "77", statusCode = statusCode, noteCode = noteCode
    )

    // ---- The event as the rules see it ----

    @Test
    fun aLiveGameCarriesTeamsScoreClockBallAndDown() {
        val g = event(situation = "DET ball · 2nd & 7 at CHI 38").toCardGame()!!
        assertEquals("e1", g.id)
        assertEquals("77", g.espnId)
        assertEquals(5_000L, g.startMs)
        assertEquals(CardGameState.LIVE, g.state)
        assertEquals(CardTeam("1", "Team 1", "T1", 14), g.away)
        assertEquals(CardTeam("2", "Team 2", "T2", 10), g.home)
        assertEquals(4, g.period)
        assertEquals(176, g.clockSeconds)
        assertEquals("2:56", g.clock)
        assertEquals("1", g.ballTeamId)
        assertEquals(CardDown(2, 7, "CHI", 38), g.down)
        assertFalse(g.raceSession)
    }

    @Test
    fun clockBallAndDownAreOnlyReadWhileTheGameIsOn() {
        for (state in listOf(GameState.PRE, GameState.POST, GameState.OFF)) {
            val g = event(state = state).toCardGame()!!
            assertNull(g.period, "$state")
            assertNull(g.clockSeconds, "$state")
            assertNull(g.clock, "$state")
            assertNull(g.ballTeamId, "$state")
            assertNull(g.down, "$state")
        }
    }

    @Test
    fun everyStateOfTheAppHasItsCardState() {
        assertEquals(CardGameState.SCHEDULED, event(state = GameState.PRE).toCardGame()?.state)
        assertEquals(CardGameState.LIVE, event(state = GameState.LIVE).toCardGame()?.state)
        assertEquals(CardGameState.FINISHED, event(state = GameState.POST).toCardGame()?.state)
        assertEquals(CardGameState.NONE, event(state = GameState.OFF).toCardGame()?.state)
    }

    @Test
    fun anEventWithoutTwoTeamsIsNothingForTheRules() {
        assertNull(event(away = null).toCardGame())
        assertNull(event(home = null).toCardGame())
        assertNull(event(league = "golf/pga", away = null, home = null).toCardGame())
    }

    @Test
    fun aCricketScoreIsNoWholeNumberSoTheTeamHasNone() {
        val cricket = "cricket/1"
        val g = event(league = cricket, away = side("1", "245/6", false, league = cricket), home = side("2", " 180 ", true, league = cricket)).toCardGame()!!
        assertNull(g.away?.score)
        assertEquals(180, g.home?.score)
    }

    @Test
    fun onlyFootballHasABallAndADown() {
        val g = event(league = "basketball/nba").toCardGame()!!
        assertNull(g.ballTeamId)
        assertNull(g.down)
        assertEquals(4, g.period)
    }

    // ---- The race weekend ----

    private fun race(state: GameState, noteCode: String?) =
        event(state = state, league = "racing/f1", status = null, away = null, home = null, situation = null, noteCode = noteCode).toCardGame()

    @Test
    fun onlyTheRaceItselfIsARaceSession() {
        assertNotNull(race(GameState.PRE, "race"))
        assertTrue(race(GameState.PRE, "race")!!.raceSession)
        assertTrue(race(GameState.LIVE, "race_live")!!.raceSession)
        assertTrue(race(GameState.POST, null)!!.raceSession) // the weekend is only over once the race is
        assertFalse(race(GameState.PRE, "race_next")!!.raceSession)
        assertFalse(race(GameState.LIVE, "race_session_live")!!.raceSession)
        assertFalse(race(GameState.LIVE, null)!!.raceSession) // read without its sessions
    }

    // ---- The clock ----

    private fun clock(status: String?, league: String = nfl, code: String? = null) = parseCardClock(status, code, league)

    @Test
    fun periodAndClockAreReadInBothOrders() {
        assertEquals(CardClock(4, 176, "2:56", CardPhase.IN_PLAY), clock("4th · 2:56"))
        assertEquals(CardClock(4, 47, "47.2", CardPhase.IN_PLAY), clock("47.2 - 4th"))
        assertEquals(CardClock(4, null, null, CardPhase.IN_PLAY), clock("4th"))
    }

    @Test
    fun overtimesCountOnAfterTheLastRegularPeriod() {
        assertEquals(5, clock("OT · 3:12")?.period)
        assertEquals(6, clock("2nd OT · 4:00")?.period) // not the 2nd quarter
        assertEquals(6, clock("2OT · 4:00")?.period)
        assertEquals(4, clock("OT · 3:12", nhl)?.period)
        assertEquals(3, clock("OT · 3:12", college)?.period)
        assertEquals(2, clock("2nd Half · 4:10", college)?.period)
    }

    @Test
    fun breaksHaveTheirOwnPhase() {
        assertEquals(CardClock(3, 0, null, CardPhase.PERIOD_OVER), clock("End of 3rd"))
        assertEquals(CardClock(2, 0, null, CardPhase.HALFTIME), clock("Halftime"))
        assertEquals(CardClock(1, 0, null, CardPhase.HALFTIME), clock("Halftime", college))
        assertEquals(CardClock(2, 0, null, CardPhase.HALFTIME), clock(null, code = "halftime"))
        assertEquals(CardClock(5, null, null, CardPhase.SHOOTOUT), clock("Shootout", nhl))
    }

    @Test
    fun soccerHasAMinuteAndNoPeriod() {
        assertEquals(CardClock(null, 4_320, "72'", CardPhase.IN_PLAY), clock("72'", "soccer/eng.1"))
        assertEquals(90 * 60, clock("90'+4'", "soccer/eng.1")?.seconds)
        assertEquals(CardPhase.HALFTIME, clock("HT", "soccer/eng.1")?.phase)
    }

    @Test
    fun baseballHasAnInningAndItsHalf() {
        val mlb = "baseball/mlb"
        assertEquals(CardClock(5, null, null, CardPhase.INNING_TOP), clock("Top 5th", mlb))
        assertEquals(CardPhase.INNING_MIDDLE, clock("Mid 5th", mlb)?.phase)
        assertEquals(CardPhase.INNING_BOTTOM, clock("Bot 9th", mlb)?.phase)
        assertEquals(CardClock(7, null, null, CardPhase.PERIOD_OVER), clock("End 7th", mlb))
    }

    @Test
    fun aTextThatIsNotUnderstoodGivesNothing() {
        assertNull(clock(null))
        assertNull(clock(""))
        assertNull(clock("Delayed"))
        assertNull(clock("Rain Delay", "baseball/mlb"))
    }

    @Test
    fun clockTextInSeconds() {
        assertEquals(272, cardClockSeconds("4:32"))
        assertEquals(45, cardClockSeconds("45.3"))
        assertEquals(0, cardClockSeconds("0.0"))
        assertNull(cardClockSeconds(""))
        assertNull(cardClockSeconds(null))
        assertNull(cardClockSeconds("abc"))
    }

    // ---- The down ----

    @Test
    fun downDistanceAndSpot() {
        assertEquals(CardDown(2, 7, "CHI", 38), parseCardDown("DET ball · 2nd & 7 at CHI 38"))
        assertEquals(CardDown(1, null, "CHI", 3), parseCardDown("1st & Goal at CHI 3"))
        assertEquals(CardDown(3, 4, null, 50), parseCardDown("3rd & 4 at 50"))
        assertEquals(CardDown(4, 1, null, null), parseCardDown("4th & 1"))
        assertNull(parseCardDown("DET ball"))
        assertNull(parseCardDown(null))
    }
}
