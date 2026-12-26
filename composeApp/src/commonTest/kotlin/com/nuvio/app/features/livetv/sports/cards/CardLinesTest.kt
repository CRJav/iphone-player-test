package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CardLinesTest {

    private val nfl = "football/nfl"
    private val nba = "basketball/nba"

    private fun game(
        league: String = nfl, state: CardGameState = CardGameState.LIVE, away: Int? = 0, home: Int? = 0,
        period: Int? = null, clock: String? = null, phase: CardPhase = CardPhase.IN_PLAY, ball: String? = null
    ) = CardGame(
        id = "g", leagueId = league, state = state, startMs = 0L,
        away = CardTeam("a", "Away", "AWY", away), home = CardTeam("h", "Home", "HOM", home),
        period = period, clock = clock, phase = phase, ballTeamId = ball
    )

    private fun event(league: String, word: CardWord, play: CardPlay?, kind: CardKind = CardKind.SCORE) =
        CardEvent(kind, word, game(league), 0L, play)

    private fun play(team: String? = "a", points: Int? = null, ball: String? = null) =
        CardPlay("text", teamId = team, ballTeamId = ball, points = points)

    // ---- The title of a play ----

    @Test
    fun titlesBySportWithTheTeam() {
        fun title(league: String, word: CardWord, points: Int?) = cardPlayTitle(event(league, word, play(points = points)))
        assertEquals(PlayTitle(PlayTitleKind.THREE, "Away"), title(nba, CardWord.SCORE, 3))
        assertEquals(PlayTitleKind.TWO, title(nba, CardWord.SCORE, 2)?.kind)
        assertEquals(PlayTitleKind.FREE_THROW, title(nba, CardWord.SCORE, 1)?.kind)
        assertEquals(PlayTitleKind.SCORE, title(nba, CardWord.SCORE, null)?.kind)
        assertEquals(PlayTitleKind.TOUCHDOWN, title(nfl, CardWord.TOUCHDOWN, 6)?.kind)
        assertEquals(PlayTitleKind.FIELD_GOAL, title(nfl, CardWord.FIELD_GOAL, 3)?.kind)
        assertEquals(PlayTitleKind.SCORE, title(nfl, CardWord.SCORE, 2)?.kind)
        assertEquals(PlayTitleKind.GOAL, title("soccer/eng.1", CardWord.GOAL, 1)?.kind)
        assertEquals(PlayTitleKind.GOAL, title("hockey/nhl", CardWord.GOAL, 1)?.kind)
        assertEquals(PlayTitleKind.SCORE, title("baseball/mlb", CardWord.SCORE, 3)?.kind)
    }

    @Test
    fun noTitleWithoutAPlayOrForABigPlayAndNoTeamWhenItIsUnknown() {
        assertNull(cardPlayTitle(event(nba, CardWord.SCORE, null)))
        assertNull(cardPlayTitle(event(nfl, CardWord.INTERCEPTION, play(), CardKind.BIG_PLAY)))
        assertEquals(PlayTitle(PlayTitleKind.THREE, null), cardPlayTitle(event(nba, CardWord.SCORE, play(team = "zzz", points = 3))))
    }

    @Test
    fun theTeamOfAPlayIsTheCreditedOneAndOfASackTheOther() {
        assertEquals("a", cardPlayTeam(event(nfl, CardWord.TOUCHDOWN, play("a")))?.id)
        assertEquals("a", cardPlayTeam(event(nfl, CardWord.INTERCEPTION, play("a", ball = "h"), CardKind.BIG_PLAY))?.id)
        assertEquals("h", cardPlayTeam(event(nfl, CardWord.SACK, play("a", ball = "a"), CardKind.BIG_PLAY))?.id)
        assertEquals("h", cardPlayTeam(event(nfl, CardWord.SACK, play("a"), CardKind.BIG_PLAY))?.id)
        assertNull(cardPlayTeam(event(nfl, CardWord.SACK, play("zzz"), CardKind.BIG_PLAY)))
        assertNull(cardPlayTeam(event(nfl, CardWord.TOUCHDOWN, play("zzz"))))
        assertNull(cardPlayTeam(event(nfl, CardWord.TOUCHDOWN, null)))
    }

    // ---- Who leads ----

    @Test
    fun theLeadNamesTheTeamAheadWithTheHighScoreFirst() {
        val over = CardGameState.FINISHED
        assertEquals(CardLead(CardLeadKind.LEAD, "Home", 98, 97), cardLead(game(away = 97, home = 98)))
        assertEquals(CardLead(CardLeadKind.LEAD, "Away", 98, 97), cardLead(game(away = 98, home = 97)))
        assertEquals(CardLead(CardLeadKind.TIED, null, 100, 100), cardLead(game(away = 100, home = 100)))
        assertEquals(CardLead(CardLeadKind.FINAL_WIN, "Home", 112, 108), cardLead(game(state = over, away = 108, home = 112)))
        assertEquals(CardLead(CardLeadKind.FINAL_TIED, null, 1, 1), cardLead(game(state = over, away = 1, home = 1)))
        assertNull(cardLead(game(away = null, home = 1)))
    }

    // ---- Where the game is ----

    @Test
    fun periodsBySport() {
        fun line(league: String, period: Int?, clock: String?) = cardPeriodLine(game(league, period = period, clock = clock))
        assertEquals(PeriodLine(PeriodKind.QUARTER, 4, "3:48"), line(nba, 4, "3:48"))
        assertEquals(PeriodLine(PeriodKind.HALF, 2, "3:48"), line("basketball/mens-college-basketball", 2, "3:48"))
        assertEquals(PeriodLine(PeriodKind.PERIOD, 3, "4:10"), line("hockey/nhl", 3, "4:10"))
        assertEquals(PeriodLine(PeriodKind.CLOCK, null, "52'"), line("soccer/eng.1", null, "52'"))
        assertNull(line("soccer/eng.1", null, null))
    }

    @Test
    fun overtimesAreCountedFromOneButExtraInningsStayInnings() {
        assertEquals(PeriodLine(PeriodKind.OVERTIME, 1, "1:12"), cardPeriodLine(game(nba, period = 5, clock = "1:12")))
        assertEquals(PeriodLine(PeriodKind.OVERTIME, 2, "4:00"), cardPeriodLine(game(nfl, period = 6, clock = "4:00")))
        assertEquals(PeriodLine(PeriodKind.OVERTIME, 1, "2:00"), cardPeriodLine(game("hockey/nhl", period = 4, clock = "2:00")))
        assertEquals(
            PeriodLine(PeriodKind.INNING, 11, null, CardPhase.INNING_TOP),
            cardPeriodLine(game("baseball/mlb", period = 11, phase = CardPhase.INNING_TOP))
        )
    }

    @Test
    fun halftimeAndTheEnd() {
        assertEquals(PeriodLine(PeriodKind.HALF, 1, null, CardPhase.HALFTIME), cardPeriodLine(game("soccer/eng.1", phase = CardPhase.HALFTIME)))
        assertEquals(CardPhase.HALFTIME, cardPeriodLine(game(nfl, period = 2, phase = CardPhase.HALFTIME))?.phase)
        assertEquals(PeriodLine(PeriodKind.FINAL), cardPeriodLine(game(state = CardGameState.FINISHED, period = 4, clock = "0:00")))
        assertNull(cardPeriodLine(game(state = CardGameState.SCHEDULED, period = 1, clock = "15:00")))
    }

    @Test
    fun theTeamWithTheBall() {
        assertEquals("Home", cardBallTeam(game(ball = "h"))?.name)
        assertNull(cardBallTeam(game()))
        assertNull(cardBallTeam(game(ball = "zzz")))
    }
}
