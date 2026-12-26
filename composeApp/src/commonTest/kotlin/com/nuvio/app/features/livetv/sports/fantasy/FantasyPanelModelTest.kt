package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.sports.GameState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FantasyPanelModelTest {

    private val day = 24 * 60 * 60_000L
    /** Tuesday, 3 September 2030, 10:00 UTC; the season below starts that Thursday. */
    private val firstTuesday = 1_914_660_000_000L
    private val window = firstTuesday until firstTuesday + 7 * day

    private fun matchup(roster: Int, matchup: Int?, points: Int, starters: List<String> = emptyList(), slots: List<Int> = emptyList()) =
        SleeperMatchup(roster, matchup, points, starters, slots, emptyMap())

    private fun panel(matchups: List<SleeperMatchup>) = buildFantasyPanel(
        leagueName = "Test", week = 1, rosterId = 1, matchups = matchups,
        rosters = listOf(SleeperRoster(1, "u1", emptyList(), emptyList()), SleeperRoster(2, "u2", emptyList(), emptyList())),
        users = listOf(SleeperLeagueUser("u1", "One", null), SleeperLeagueUser("u2", "Two", "The Twos")),
        players = mapOf("11" to fantasyTestPlayer("11", "Sam Sample", "WR", "WAS"), "12" to fantasyTestPlayer("12", "Bo Booter", "K", "BBB")),
        stats = mapOf("11" to mapOf("rec" to 2.0, "rec_yd" to 20.0)),
        games = listOf(
            fantasyTestGame("old", firstTuesday - day, GameState.POST),
            fantasyTestGame("now", firstTuesday + 5 * day, GameState.LIVE),
            fantasyTestGame("later", firstTuesday + 6 * day, GameState.PRE, away = "BBB", home = "CCC")
        ),
        window = window
    )

    @Test
    fun theRowsHaveTheirPointsAndTheirGame() {
        val p = panel(listOf(matchup(1, 5, 3_000, listOf("11", "0", "12", "99"), listOf(400, 0, 700, 0)), matchup(3, 6, 1), matchup(2, 5, 2_500)))!!
        assertEquals("One", p.myTeamName)
        assertEquals("The Twos", p.opponentTeamName)
        assertEquals(2_500, p.opponentPoints)
        assertEquals(listOf("11", "12", "99"), p.rows.map { it.playerId })
        assertEquals(listOf(400, 700, 0), p.rows.map { it.points })
        assertEquals(listOf("now", "later", null), p.rows.map { it.gameId })
        assertNull(p.rows.last().name)
        assertEquals(1, p.liveCount)
        assertEquals(1, p.toPlayCount)
    }

    @Test
    fun theOpponentsLineupHasItsOwnPoints() {
        val p = panel(listOf(matchup(1, 5, 400, listOf("11"), listOf(400)), matchup(2, 5, 700, listOf("0", "12"), listOf(0, 700)), matchup(3, 6, 1, listOf("11"))))!!
        assertEquals(listOf("12"), p.opponentRows.map { it.playerId })
        assertEquals(listOf(700), p.opponentRows.map { it.points })
        assertEquals(listOf("later"), p.opponentRows.map { it.gameId })
        // "Still to play" counts my own team only.
        assertEquals(0, p.toPlayCount)
        assertEquals(emptyList(), panel(listOf(matchup(1, null, 0, listOf("11")), matchup(2, null, 0, listOf("12"))))!!.opponentRows)
    }

    @Test
    fun aWeekWithoutAnOpponentOrWithoutTheTeam() {
        assertNull(panel(listOf(matchup(1, null, 0), matchup(2, null, 0)))!!.opponentPoints)
        assertNull(panel(listOf(matchup(2, 5, 0))))
    }

    private fun state(week: Int, start: String? = "2030-09-05", type: String = "regular") = SleeperState("2030", week, type, start)

    @Test
    fun aWeekRunsFromTuesdayToTuesday() {
        val now = firstTuesday + 9 * day
        assertEquals(firstTuesday + 7 * day until firstTuesday + 14 * day, fantasyWeekWindow(state(2), 2, now))
        assertEquals(window, fantasyWeekWindow(state(2), 1, now))
        // Sleeper has already moved on while the calendar has not.
        assertEquals(firstTuesday + 14 * day until firstTuesday + 21 * day, fantasyWeekWindow(state(3), 3, now))
    }

    @Test
    fun aWrongFirstDayGivesTheCalendarsWeek() {
        val now = firstTuesday + 9 * day
        val expected = firstTuesday + 7 * day until firstTuesday + 14 * day
        assertEquals(expected, fantasyWeekWindow(state(2, "2030-07-01"), 2, now))
        assertEquals(expected, fantasyWeekWindow(state(2, null), 2, now))
    }

    @Test
    fun thereIsNoWeekOutsideTheRegularSeason() {
        assertEquals(1, fantasyCurrentWeek(state(0)))
        assertEquals(18, fantasyCurrentWeek(state(19)))
        assertNull(fantasyCurrentWeek(state(1, type = "post")))
    }
}
