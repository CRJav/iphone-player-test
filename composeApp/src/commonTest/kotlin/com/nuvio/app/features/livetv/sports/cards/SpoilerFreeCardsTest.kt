package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SpoilerFreeCardsTest {

    private val game = CardGame(
        id = "g", leagueId = "football/nfl", state = CardGameState.LIVE, startMs = 0L, title = "Away at Home",
        away = CardTeam("a", "Away", "AWY", 9871), home = CardTeam("h", "Home", "HOM", 9872),
        period = 4, clockSeconds = 176, clock = "2:56", ballTeamId = "a"
    )

    private fun card(kind: CardKind, word: CardWord, play: CardPlay? = null) = spoilerFree(CardEvent(kind, word, game, 0L, play))

    @Test
    fun aStartStaysAStartWithBothTeams() {
        val expected = SpoilerFreeCard(
            SpoilerFreeKind.START, "g", "football/nfl", "Away at Home",
            SpoilerFreeTeam("a", "Away", "AWY"), SpoilerFreeTeam("h", "Home", "HOM")
        )
        assertEquals(expected, card(CardKind.START, CardWord.START))
    }

    @Test
    fun aScoreAndABigPlayOfEitherTeamAreTheSameUpdate() {
        val score = card(CardKind.SCORE, CardWord.TOUCHDOWN, CardPlay("Touchdown run", "a", points = 6))
        assertEquals(SpoilerFreeKind.UPDATE, score?.kind)
        assertEquals(score, card(CardKind.SCORE, CardWord.FIELD_GOAL, CardPlay("Field goal", "h", points = 3)))
        assertEquals(score, card(CardKind.BIG_PLAY, CardWord.INTERCEPTION, CardPlay("Interception", "h")))
    }

    @Test
    fun aFinalMakesNoCard() {
        assertNull(card(CardKind.FINAL, CardWord.FINAL))
    }

    @Test
    fun nothingOfTheScoreThePlayOrTheClockIsLeft() {
        val text = card(CardKind.SCORE, CardWord.TOUCHDOWN, CardPlay("Long run", "a", points = 6)).toString()
        for (part in listOf("9871", "9872", "TOUCHDOWN", "Long run", "2:56", "176")) assertFalse(part in text, part)
    }

    @Test
    fun aRaceHasNoTeams() {
        val race = CardGame("r", "racing/f1", CardGameState.LIVE, 0L, title = "Grand Prix", raceSession = true)
        assertEquals(
            SpoilerFreeCard(SpoilerFreeKind.START, "r", "racing/f1", "Grand Prix", null, null),
            spoilerFree(CardEvent(CardKind.START, CardWord.START, race, 0L))
        )
    }
}
