package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.TeamInfo
import com.nuvio.app.features.livetv.sports.cards.CardKind
import com.nuvio.app.features.livetv.sports.cards.cardOffersSwitch
import com.nuvio.app.features.livetv.sports.cards.cardRank
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two invented teams: AAA (id 1) at WSH (id 2), and invented players. */
internal fun fantasyTestGame(id: String = "g1", startMs: Long = 0L, state: GameState = GameState.LIVE, away: String = "AAA", home: String = "WSH"): SportsEvent {
    fun side(abbr: String, teamId: String, isHome: Boolean) =
        Side(TeamInfo(FANTASY_LEAGUE_ID, teamId, abbr, abbr, abbr, null, null, null, null), "0", null, winner = false, home = isHome)
    return SportsEvent(id, FANTASY_LEAGUE_ID, startMs, true, state, "$away at $home", null, null, side(away, "1", false), side(home, "2", true), espnId = id)
}

internal fun fantasyTestPlayer(id: String, name: String, position: String, team: String?, espnId: String? = null) =
    SleeperPlayer(id, name.takeIf { position != FANTASY_DEFENSE }, name.substringBefore(' '), name.substringAfter(' '), position, team, espnId)

class FantasyPlaysTest {

    private val scoring = mapOf("rec" to 10_000L, "rec_yd" to 1_000L, "rec_td" to 60_000L, "xpm" to 10_000L, "def_td" to 60_000L)
    private val game = fantasyTestGame()
    private val catcher = FantasyStarterRef("11", "Sample", "501", null)
    private val kicker = FantasyStarterRef("12", "Booter", "502", null)

    private fun athlete(id: String, role: String) = """{"athlete":{"${'$'}ref":"http://feed.invalid/seasons/2030/athletes/$id?lang=en"},"type":"$role"}"""

    private fun page(vararg participants: String, type: String = "Passing Touchdown") = """{"count":1,"pageIndex":2,"pageCount":3,"items":[
        {"id":"900","sequenceNumber":"40","type":{"text":"$type"},"statYardage":10,"awayScore":6,"homeScore":3,"scoringPlay":true,"scoreValue":6,
         "wallclock":"2030-09-08T17:30:00Z","team":{"${'$'}ref":"http://feed.invalid/teams/1?x"},"start":{"team":{"${'$'}ref":"http://feed.invalid/teams/1?x"}},
         "participants":[${participants.joinToString(",")}]}]}"""

    @Test
    fun aPageIsReadWithItsPlayers() {
        val p = parseFantasyPlaysPage(page(athlete("501", "receiver")))!!
        assertEquals(3, p.pageCount)
        val play = p.plays.single()
        assertEquals(FantasyPlayKind.PASS_TOUCHDOWN, play.kind)
        assertEquals(setOf(FantasyRole.RECEIVER), play.rolesOf("501"))
        assertEquals("1", play.teamId)
        assertNull(parseFantasyPlaysPage("""{"error":1}"""))
    }

    @Test
    fun aTouchdownNamesTheScore() {
        val play = parseFantasyPlaysPage(page(athlete("501", "receiver")))!!.plays.single()
        val line = fantasyPlayLines(play, listOf(catcher, kicker), scoring, game).single()
        assertEquals(FantasyAction.TD_CATCH, line.action)
        assertEquals(800, line.points)
        assertEquals(FantasyScoreLine("AAA", 6, "WSH", 3), line.score)
    }

    @Test
    fun theFirstReadTellsOfNothingAndALaterKickIsNew() {
        val tracker = FantasyPlayTracker()
        val before = parseFantasyPlaysPage(page(athlete("501", "receiver")))!!.plays.single()
        val after = parseFantasyPlaysPage(page(athlete("501", "receiver"), athlete("502", "patScorer")))!!.plays.single()
        val starters = listOf(catcher, kicker)
        assertTrue(tracker.update("g1", fantasyPlayLines(before, starters, scoring, game)).isEmpty())
        val new = tracker.update("g1", fantasyPlayLines(after, starters, scoring, game))
        assertEquals(listOf(FantasyAction.EXTRA_POINT), new.map { it.action })
        assertTrue(tracker.update("g1", fantasyPlayLines(after, starters, scoring, game)).isEmpty())
        tracker.retainOnly(emptySet())
        assertTrue(tracker.update("g1", fantasyPlayLines(after, starters, scoring, game)).isEmpty())
    }

    @Test
    fun aDefenseOnlyShowsItsTouchdown() {
        val defense = FantasyStarterRef("WAS", "Testers", null, "2")
        val own = parseFantasyPlaysPage(page(athlete("501", "receiver")))!!.plays.single()
        assertTrue(fantasyPlayLines(own, listOf(defense), scoring, game).isEmpty())
        val line = fantasyPlayLines(own.copy(teamId = "2"), listOf(defense), scoring, game).single()
        assertEquals(FantasyAction.DEF_TD, line.action)
        assertEquals(600, line.points)
    }

    private fun line(points: Int, at: Long?, action: FantasyAction = FantasyAction.CATCH) = FantasyPlayLine("p", "11", "Sample", action, 5, points, null, at)

    @Test
    fun smallAndOldPlaysMakeNoPopUp() {
        val now = 1_000_000L
        assertEquals(1, fantasyPopups(listOf(line(100, now)), "g1", now).size)
        assertTrue(fantasyPopups(listOf(line(99, now), line(500, now - 5 * 60_000L - 1)), "g1", now).isEmpty())
        assertEquals(now, fantasyPopups(listOf(line(100, null)), "g1", now).single().atMs)
    }

    @Test
    fun theCardOfAPopUpIsNeverTheWatchedGames() {
        val popups = listOf(FantasyAction.TD_CATCH, FantasyAction.FIELD_GOAL, FantasyAction.CATCH).map { fantasyCardEvent(FantasyPopup(line(100, 5L, it), "g1", 5L)) }
        assertEquals(listOf(0, 1, 2), popups.map(::cardRank))
        assertEquals(CardKind.BIG_PLAY, popups.last().kind)
        assertTrue(popups.all { it.gameId == FANTASY_CARD_GAME_ID && it.atMs == 5L && it.fantasy?.gameId == "g1" })
        // A tap only closes it.
        assertTrue(popups.none(::cardOffersSwitch))
    }

    @Test
    fun playersAreFoundByIdOrByName() {
        val athletes = listOf(FantasyAthlete("501", "Sam O'Sample Jr.", "WR", "WSH"), FantasyAthlete("502", "Bo Booter", "PK", "WSH"), FantasyAthlete("503", "Bo Booter", "LB", "WSH"))
        assertEquals("77", fantasyMatchAthlete(fantasyTestPlayer("11", "Sam Osample", "WR", "WAS", "77"), athletes))
        assertEquals("501", fantasyMatchAthlete(fantasyTestPlayer("11", "Sam Osample", "WR", "WAS"), athletes))
        assertEquals("502", fantasyMatchAthlete(fantasyTestPlayer("12", "Bo Booter", "K", "WAS"), athletes))
        assertNull(fantasyMatchAthlete(fantasyTestPlayer("13", "Bo Booter", "QB", "WAS"), athletes))
        assertNull(fantasyMatchAthlete(fantasyTestPlayer("11", "Sam Osample", "WR", "AAA"), athletes))
    }

    @Test
    fun onlyRostersOfPlayersWithoutAnIdAreNeeded() {
        val starters = listOf(
            fantasyTestPlayer("11", "Sam Sample", "WR", "WAS"), fantasyTestPlayer("12", "Bo Booter", "K", "AAA", "502"),
            fantasyTestPlayer("AAA", "Test Town", FANTASY_DEFENSE, "AAA"), fantasyTestPlayer("13", "No Team", "QB", null)
        )
        assertEquals(setOf("2"), fantasyRostersNeeded(starters, listOf(game)))
        assertEquals(listOf(game), fantasyStarterGames(listOf(game, fantasyTestGame("g2", away = "BBB", home = "CCC")), starters))
        val refs = fantasyStarterRefs(starters, listOf(game), emptyList())
        assertEquals(listOf(FantasyStarterRef("12", "Booter", "502", null, "K"), FantasyStarterRef("AAA", "Town", null, "1")), refs)
    }

    @Test
    fun aRosterIsRead() {
        val body = """{"team":{"abbreviation":"WSH"},"athletes":[{"items":[{"id":"501","fullName":"Sam Sample","position":{"abbreviation":"WR"}}]},{"items":[]}]}"""
        assertEquals(listOf(FantasyAthlete("501", "Sam Sample", "WR", "WSH")), parseFantasyTeamRoster(body))
        assertNull(parseFantasyTeamRoster("[]"))
    }
}
