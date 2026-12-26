package com.nuvio.app.features.livetv.sports.fantasy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SleeperFeedTest {

    private fun league(id: String, status: String) = SleeperLeague(id, "League $id", status, "2030", "nfl", emptyMap())

    @Test
    fun anUnknownNameIsNoUser() {
        assertNull(parseSleeperUser("null"))
        assertNull(parseSleeperUser("<html>"))
        assertEquals("u1", parseSleeperUser("""{"user_id":"u1","username":"someone"}""")?.userId)
    }

    @Test
    fun scoringWeightsAreWholeNumbers() {
        val l = parseSleeperLeague("""{"league_id":"L1","name":"Test","status":"in_season","season":"2030","sport":"nfl",
            "scoring_settings":{"pass_yd":0.04,"rec":0.5,"pass_int":-2.0,"bonus":null}}""")
        assertEquals(mapOf("pass_yd" to 400L, "rec" to 5_000L, "pass_int" to -20_000L), l?.scoring)
        assertNull(parseSleeperLeague("null"))
    }

    @Test
    fun rostersAndMatchupsAreRead() {
        val rosters = parseSleeperRosters("""[{"roster_id":1,"owner_id":"u1","co_owners":["u2"],"players":["11","12"]},{"roster_id":2,"owner_id":null,"co_owners":null,"players":null}]""")!!
        assertEquals(1, fantasyRosterOf(rosters, "u1")?.rosterId)
        assertEquals(1, fantasyRosterOf(rosters, "u2")?.rosterId)
        assertNull(fantasyRosterOf(rosters, "u3"))
        val m = parseSleeperMatchups("""[{"roster_id":1,"matchup_id":null,"points":126.36,"starters":["11","0"],"starters_points":[12.1,0.0],"players_points":{"12":3.45}}]""")!!.single()
        assertNull(m.matchupId)
        assertEquals(12_636, m.points)
        assertEquals(listOf(1_210, 0), m.startersPoints)
        assertEquals(345, m.playersPoints["12"])
        // A place without a value stays a place, or the points after it would move up.
        val gap = parseSleeperMatchups("""[{"roster_id":1,"starters":["11",null,"12"],"starters_points":[1.0,0.0,2.5]}]""")!!.single()
        assertEquals(listOf("11", "0", "12"), gap.starters)
    }

    @Test
    fun theStateHasTheSeasonsFirstDay() {
        val s = parseSleeperState("""{"week":3,"season":"2030","season_type":"regular","season_start_date":"2030-09-05"}""")
        assertEquals(SleeperState("2030", 3, "regular", "2030-09-05"), s)
    }

    @Test
    fun onlyTheWantedStatsAreKept() {
        val body = """[{"player_id":"11","player":{"name":"A \"}] B"},"stats":{"rec":4.0}},
            {"player_id":"12","stats":{"rec":9}},
            {"other":{"player_id":"11"},"player_id":"13","stats":{"rec":1}}]"""
        assertEquals(mapOf("11" to mapOf("rec" to 4.0)), parseSleeperStats(body, setOf("11")))
        assertEquals(emptyMap(), parseSleeperStats("[]", setOf("11")))
    }

    @Test
    fun aCutOffOrForeignStatsAnswerIsNone() {
        assertNull(parseSleeperStats("""[{"player_id":"11","stats":{"rec":4}}""", setOf("11")))
        assertNull(parseSleeperStats("null", setOf("11")))
    }

    @Test
    fun aLongNumberIsALeagueAndTheRestAName() {
        assertEquals("123456789012", assertIs<FantasyInput.LeagueNumber>(fantasyInput(" 123456789012 ")).id)
        assertEquals("12345", assertIs<FantasyInput.Username>(fantasyInput("12345")).name)
        assertEquals("some_one", assertIs<FantasyInput.Username>(fantasyInput("some_one")).name)
    }

    @Test
    fun whatCanChangeTheAddressIsRefused() {
        for (text in listOf("", "  ", "..", "a/b", "a?b", "a b", "a%2f", "x".repeat(65))) assertIs<FantasyInput.Invalid>(fantasyInput(text))
    }

    @Test
    fun theOnlyLeagueInSeasonIsTaken() {
        val rows = fantasyLeagueRows(listOf(league("a", "complete"), league("b", "in_season"), league("c", "drafting")))
        assertEquals(listOf("b", "a", "c"), rows.map { it.league.leagueId })
        assertEquals("b", fantasyAutoPickLeague(rows)?.leagueId)
        assertNull(fantasyAutoPickLeague(fantasyLeagueRows(listOf(league("a", "in_season"), league("b", "a_new_word")))))
    }

    @Test
    fun aTeamIsNamedAfterItselfOrItsOwner() {
        val rosters = listOf(SleeperRoster(1, "u1", emptyList(), emptyList()), SleeperRoster(2, "u2", emptyList(), emptyList()), SleeperRoster(3, null, emptyList(), emptyList()))
        val users = listOf(SleeperLeagueUser("u1", "One", "The Ones"), SleeperLeagueUser("u2", "Two", null))
        assertEquals(listOf("The Ones", "Two", null), listOf(1, 2, 3).map { fantasyTeamName(it, rosters, users) })
    }
}
