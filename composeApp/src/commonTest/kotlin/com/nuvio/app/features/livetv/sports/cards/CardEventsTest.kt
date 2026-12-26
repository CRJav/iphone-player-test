package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardEventsTest {

    private val nfl = "football/nfl"
    private val nba = "basketball/nba"

    private fun game(
        id: String = "g1", league: String = nfl, state: CardGameState = CardGameState.LIVE, away: Int? = 0, home: Int? = 0,
        period: Int? = 1, clock: Int? = 600, start: Long = 0L
    ) = CardGame(
        id = id, leagueId = league, state = state, startMs = start,
        away = CardTeam("1", "Away", "AWY", away), home = CardTeam("2", "Home", "HOM", home),
        period = period, clockSeconds = clock
    )

    private fun ev(previous: CardGame, current: CardGame) = cardEventBetween(previous, current, 1_000L)

    // ---- What makes an event ----

    @Test
    fun startFinalAndAScoreEachMakeAnEvent() {
        val live = game()
        val start = ev(game(state = CardGameState.SCHEDULED), live)
        assertEquals(CardKind.START, start?.kind)
        assertEquals(CardWord.START, start?.word)
        assertEquals(CardKind.FINAL, ev(live, game(state = CardGameState.FINISHED))?.kind)
        val scored = ev(live, game(home = 7))
        assertEquals(CardEvent(CardKind.SCORE, CardWord.TOUCHDOWN, game(home = 7), 1_000L), scored)
        assertEquals("g1", scored?.gameId)
        assertEquals(nfl, scored?.leagueId)
    }

    @Test
    fun noEventWithoutAChangeOrForAGameThatIsOff() {
        val scheduled = game(state = CardGameState.SCHEDULED)
        assertNull(ev(game(), game(clock = 500)))
        assertNull(ev(scheduled, scheduled))
        assertNull(ev(scheduled, game(state = CardGameState.NONE)))
        assertNull(ev(game(), game(state = CardGameState.NONE)))
    }

    @Test
    fun aCorrectedOrMissingScoreIsNoEvent() {
        assertNull(ev(game(away = 7), game(away = 0)))
        assertNull(ev(game(away = 7, home = 3), game(away = 0, home = 10))) // one side down: a correction
        assertNull(ev(game(away = null), game(away = 7)))
        assertNull(ev(game(), game(away = 7, home = null)))
    }

    @Test
    fun wordsBySport() {
        fun word(league: String, points: Int) = ev(game(league = league), game(league = league, home = points))?.word
        assertEquals(CardWord.TOUCHDOWN, word(nfl, 6))
        assertEquals(CardWord.FIELD_GOAL, word(nfl, 3))
        assertEquals(CardWord.SCORE, word(nfl, 2))
        assertEquals(CardWord.GOAL, word("soccer/eng.1", 1))
        assertEquals(CardWord.GOAL, word("hockey/nhl", 1))
        assertEquals(CardWord.SCORE, word("baseball/mlb", 1))
    }

    @Test
    fun theExtraPointOfFootballIsNoEvent() {
        assertNull(ev(game(away = 7, home = 6), game(away = 7, home = 7)))
        assertNotNull(ev(game(home = 6), game(home = 8)))
    }

    // ---- Basketball: only a close finish ----

    private fun hoops(away: Int, home: Int, period: Int, clock: Int?, league: String = nba) =
        game(league = league, away = away, home = home, period = period, clock = clock)

    @Test
    fun aBasketCountsFromFiveMinutesLeftInTheLastPeriod() {
        assertNull(ev(hoops(60, 60, 3, 30), hoops(60, 62, 3, 20)))
        assertNull(ev(hoops(90, 92, 4, 330), hoops(94, 92, 4, 301)))
        assertNotNull(ev(hoops(90, 92, 4, 301), hoops(94, 92, 4, 300)))
        assertNotNull(ev(hoops(110, 110, 5, 290), hoops(112, 110, 5, 280)))
        assertNull(ev(hoops(90, 92, 4, 200), hoops(94, 92, 4, null))) // clock unknown: no card
    }

    @Test
    fun aBasketCountsOnlyWhenTheGameIsWithinFivePointsAfterIt() {
        assertNotNull(ev(hoops(92, 90, 4, 300), hoops(92, 92, 4, 280)))
        assertNotNull(ev(hoops(90, 93, 4, 200), hoops(90, 95, 4, 190)))
        assertNull(ev(hoops(90, 95, 4, 200), hoops(90, 96, 4, 190)))
        assertNotNull(ev(hoops(88, 96, 4, 200), hoops(91, 96, 4, 190))) // back within 5
    }

    @Test
    fun mensCollegePlaysTwoHalves() {
        val college = "basketball/mens-college-basketball"
        assertNotNull(ev(hoops(60, 60, 2, 200, college), hoops(60, 62, 2, 190, college)))
        assertNull(ev(hoops(60, 60, 1, 200, college), hoops(60, 62, 1, 190, college)))
        assertNull(ev(hoops(60, 60, 2, 200), hoops(60, 62, 2, 190)))
    }

    @Test
    fun startAndFinalOfBasketballAlwaysCount() {
        assertEquals(CardKind.START, ev(game(league = nba, state = CardGameState.SCHEDULED), hoops(0, 0, 1, 720))?.kind)
        assertEquals(CardKind.FINAL, ev(hoops(80, 120, 4, 0), hoops(80, 120, 4, 0).copy(state = CardGameState.FINISHED))?.kind)
    }

    // ---- Racing ----

    private fun race(state: CardGameState, race: Boolean = true) =
        CardGame(id = "r", leagueId = "racing/f1", state = state, startMs = 0L, raceSession = race)

    @Test
    fun onlyTheRaceItselfStartsAndEnds() {
        assertEquals(CardKind.START, ev(race(CardGameState.SCHEDULED), race(CardGameState.LIVE))?.kind)
        assertEquals(CardKind.FINAL, ev(race(CardGameState.LIVE), race(CardGameState.FINISHED))?.kind)
        assertNull(ev(race(CardGameState.SCHEDULED, race = false), race(CardGameState.LIVE, race = false)))
        assertNull(ev(race(CardGameState.LIVE), race(CardGameState.LIVE)))
    }

    @Test
    fun aRaceRightAfterAnotherSessionStartsToo() {
        assertEquals(CardKind.START, ev(race(CardGameState.LIVE, race = false), race(CardGameState.LIVE))?.kind)
        assertNull(ev(race(CardGameState.LIVE, race = false), race(CardGameState.FINISHED))) // the race was never seen
    }

    // ---- The tracker ----

    @Test
    fun theFirstReadOnlyRecords() {
        val t = CardTracker()
        assertEquals(emptyList(), t.update(listOf(game("a", home = 21), game("b", state = CardGameState.FINISHED)), 1_000L))
        val second = t.update(listOf(game("a", home = 28), game("b", state = CardGameState.FINISHED)), 31_000L)
        assertEquals(listOf("a"), second.map { it.gameId })
        assertEquals(mapOf("a" to 31_000L), t.lastEventAt())
    }

    @Test
    fun aLeagueTurnedOffAndOnIsRecordedAgainFirst() {
        val t = CardTracker()
        t.update(listOf(game("a"), game("n", league = nba)), 1_000L)
        t.forgetExcept(setOf(nba))
        assertNull(t.game("a"))
        assertNotNull(t.game("n"))
        assertTrue(t.update(listOf(game("a", home = 7)), 31_000L).isEmpty())
        assertEquals(1, t.update(listOf(game("a", home = 14)), 61_000L).size)
    }

    @Test
    fun aGameThatLeftTheFeedIsForgottenForTheLeaguesReadOnly() {
        val t = CardTracker()
        t.update(listOf(game("a"), game("n", league = nba)), 1_000L)
        t.update(emptyList(), 2_000L, setOf(nfl))
        assertNull(t.game("a"))
        assertNotNull(t.game("n"))
        assertTrue(t.update(listOf(game("a", home = 7)), 3_000L, setOf(nfl)).isEmpty())
    }

    @Test
    fun aFinishedGameIsForgottenTwelveHoursAfterItsStart() {
        val t = CardTracker()
        val twelveHours = 12L * 60 * 60_000
        val done = game("a", state = CardGameState.FINISHED)
        t.update(listOf(done, game("live")), twelveHours)
        assertNotNull(t.game("a"))
        t.update(listOf(done), twelveHours + 1)
        assertNull(t.game("a"))
        assertNotNull(t.game("live"))
    }

    @Test
    fun liveGamesOfTheAskedLeaguesInTheOrderSeen() {
        val t = CardTracker()
        t.update(listOf(game("b"), game("a"), game("n", league = nba), game("s", state = CardGameState.SCHEDULED)), 1_000L)
        assertEquals(listOf("b", "a"), t.liveGames(setOf(nfl)).map { it.id })
        t.clear()
        assertEquals(emptyList(), t.liveGames(setOf(nfl, nba)))
    }

    // ---- Rank and switch ----

    private fun rank(kind: CardKind, word: CardWord) = cardRank(CardEvent(kind, word, game(), 0L))

    @Test
    fun ranksOfWaitingCards() {
        assertEquals(0, rank(CardKind.SCORE, CardWord.TOUCHDOWN))
        assertEquals(0, rank(CardKind.SCORE, CardWord.GOAL))
        assertEquals(1, rank(CardKind.SCORE, CardWord.FIELD_GOAL))
        assertEquals(1, rank(CardKind.SCORE, CardWord.SCORE))
        assertEquals(2, rank(CardKind.BIG_PLAY, CardWord.SACK))
        assertEquals(3, rank(CardKind.FINAL, CardWord.FINAL))
        assertEquals(4, rank(CardKind.START, CardWord.START))
        assertEquals(5, rank(CardKind.BIG_PLAY, CardWord.RUN))
    }

    @Test
    fun onlyAFinalOffersNoSwitch() {
        for (kind in CardKind.entries) {
            assertEquals(kind != CardKind.FINAL, cardOffersSwitch(CardEvent(kind, CardWord.OTHER_PLAY, game(), 0L)), "$kind")
        }
    }

    @Test
    fun aBigPlayIsNoPlainPlay() {
        assertFalse(isEveryPlayWord(CardWord.INTERCEPTION))
        assertFalse(isEveryPlayWord(CardWord.NBA_CLUTCH))
        assertTrue(isEveryPlayWord(CardWord.NBA_BASKET))
        assertTrue(isEveryPlayWord(CardWord.HOCKEY_SHOT))
    }
}
