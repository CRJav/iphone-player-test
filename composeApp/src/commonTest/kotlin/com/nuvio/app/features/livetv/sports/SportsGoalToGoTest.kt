package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals

class SportsGoalToGoTest {
    private fun shown(text: String, offense: String = "PSU", defense: String = "UK") = SportsFeeds.goalToGo(text, offense, defense)

    @Test
    fun aDistanceToTheGoalLineOrPastItIsGoal() {
        assertEquals("2nd & Goal at UK 1", shown("2nd & 17 at UK 1"))
        assertEquals("1st & Goal at UK 10", shown("1st & 10 at UK 10"))
        assertEquals("3rd & Goal at TA&M 4", shown("3rd & 8 at TA&M 4", defense = "TA&M"))
    }

    @Test
    fun everyOtherTextStaysAsItIs() {
        listOf(
            "3rd & 14 at UK 23",
            // Its own half, midfield, a team that isn't in the game.
            "1st & 10 at PSU 5", "1st & 10 at 50", "1st & 10 at KEN 5",
            "2nd & Goal at UK 1", "2nd & 17", "2nd & 17 at UK", " & Goal at UK 3", "",
        ).forEach { assertEquals(it, shown(it)) }
        // Abbreviations missing, or the same for both.
        assertEquals("2nd & 17 at UK 1", shown("2nd & 17 at UK 1", defense = ""))
        assertEquals("2nd & 17 at UK 1", shown("2nd & 17 at UK 1", offense = "UK"))
    }

    /** The situation line of a live game, Penn State at Kentucky, as the scoreboard is read. */
    private fun line(status: String, possession: String?, text: String, sport: Sport = Sport.AMERICAN_FOOTBALL): String? {
        val ball = possession?.let { ""","possession":"$it"""" }.orEmpty()
        val raw = """
            {"events":[{"id":"1","date":"2026-12-30T18:00Z","competitions":[{
              "status":{"period":1,"type":{"name":"$status","state":"in"}},
              "competitors":[
                {"homeAway":"home","team":{"id":"96","name":"Kentucky","abbreviation":"UK"}},
                {"homeAway":"away","team":{"id":"213","name":"Penn State","abbreviation":"PSU"}}],
              "situation":{"downDistanceText":"$text"$ball}
            }]}]}
        """.trimIndent()
        return SportsFeeds.parseScoreboard(League("football/test", sport, "Test", "TEST"), raw).single().situation
    }

    @Test
    fun theScoreboardsLineIsCorrectedAlsoBetweenQuarters() {
        assertEquals("PSU ball · 2nd & Goal at UK 1", line("STATUS_IN_PROGRESS", "213", "2nd & 17 at UK 1"))
        assertEquals("2nd & Goal at UK 1", line("STATUS_END_PERIOD", "213", "2nd & 17 at UK 1"))
        assertEquals("UK ball · 1st & 10 at UK 5", line("STATUS_IN_PROGRESS", "96", "1st & 10 at UK 5"))
        assertEquals("2nd & 17 at UK 1", line("STATUS_IN_PROGRESS", null, "2nd & 17 at UK 1"))
        assertEquals("2nd & 17 at UK 1", line("STATUS_IN_PROGRESS", "213", "2nd & 17 at UK 1", Sport.BASKETBALL))
    }
}
