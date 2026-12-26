package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.EventSource
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.GuideSearch
import com.nuvio.app.features.livetv.sports.MatchReason
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsMatcher
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.TeamInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A provider's channel for one team ("NBA: Washington Wizards"): offered for its games as Maybe. */
class SportsTeamChannelsTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val tip = now + hour
    private val wizards = "US| NBA: WASHINGTON WIZARDS HD"

    private fun channel(name: String, group: String = "Sports") =
        LiveChannel(name, "pl", "Playlist", name, null, null, null, "pl::$group", group, 1, "http://h/x.ts")

    private fun team(league: String, id: String, name: String, location: String, abbr: String) =
        TeamInfo(league, id, name, "$location $name", abbr, location, null, null, null)

    private fun game(away: TeamInfo, home: TeamInfo) = SportsEvent(
        id = "espn:${home.leagueId}:1", leagueId = home.leagueId, startMs = tip, hasTime = true, state = GameState.PRE,
        title = "${away.name} at ${home.name}", subtitle = null, status = null,
        away = Side(away, null, null, false, false), home = Side(home, null, null, false, true),
        broadcasts = emptyList(), source = EventSource.ESPN, espnId = "1",
    )

    private val nba = game(
        team("basketball/nba", "22", "Trail Blazers", "Portland", "POR"),
        team("basketball/nba", "27", "Wizards", "Washington", "WSH"),
    )

    private fun found(ev: SportsEvent, channels: List<LiveChannel>, titles: Map<String, String> = emptyMap()): List<ChannelMatch> =
        SportsMatcher(GuideSearch.InMemory(titles.mapValues { (_, t) -> listOf(EpgProgram(tip, tip + 3 * hour, t)) }))
            .match(SportsMatcher.Input(listOf(ev), channels, emptyMap(), 0L, SportsSettings(), now)).matches[ev.id].orEmpty()

    private fun withGuide(title: String) = found(nba, listOf(channel(wizards)), mapOf(wizards to title))

    @Test
    fun aTeamsOwnChannelIsAMaybeWithoutAGuide() {
        val match = found(nba, listOf(channel(wizards))).single()
        assertTrue(match.teamChannelOnly)
        assertFalse(match.sure)
        assertEquals(MatchReason.ChannelName, match.how)
        assertNull(match.program)
    }

    @Test
    fun theLeagueMayBeInTheGroupButMustBeSomewhere() {
        assertEquals(1, found(nba, listOf(channel("Washington Wizards", group = "US | NBA"))).size)
        assertTrue(found(nba, listOf(channel("Washington Wizards", group = "Kids"))).isEmpty())
        assertTrue(found(nba, listOf(channel("NHL: Washington Wizards", group = "NHL"))).isEmpty())
    }

    @Test
    fun namesWithAnythingMoreAreNotATeamsChannel() {
        val names = listOf("NBA 01: Wizards vs. Heat (12.25 7:00 PM ET)", "NBA: Washington Wizards Classics", "NBA: Miami Heat", "NBA: Wizards 24/7")
        assertTrue(found(nba, names.map { channel(it) }).isEmpty())
    }

    @Test
    fun theGuideCanSaySomethingElseIsOn() {
        listOf("Heat at Wizards", "Wizards Classics", "No Game Today", "Paid Programming", "Wizards at Trail Blazers (Replay)")
            .forEach { assertTrue(withGuide(it).isEmpty(), it) }
        listOf("Washington Wizards", "Wizards Basketball").forEach { assertTrue(withGuide(it).single().teamChannelOnly, it) }
    }

    @Test
    fun theGuideNamingTheGameMakesItSure() {
        val match = withGuide("Trail Blazers at Wizards").single()
        assertTrue(match.sure)
        assertFalse(match.teamChannelOnly)
    }

    @Test
    fun aSureChannelComesFirstWhateverItsRegion() {
        val event = "NBA 03: Trail Blazers @ Wizards"
        val list = found(nba, listOf(channel(wizards, group = "USA"), channel(event)))
        assertEquals(listOf(event, wizards), list.map { it.channel.name })
    }

    @Test
    fun aSchoolIsNotMistakenForAnother() {
        val college = "basketball/mens-college-basketball"
        val ev = game(team(college, "1", "Badgers", "Wisconsin", "WIS"), team(college, "2", "Wolverines", "Michigan", "MICH"))
        val names = listOf("NCAAM: Michigan", "NCAAM: Michigan State", "NCAAW: Michigan")
        assertEquals(listOf("NCAAM: Michigan"), found(ev, names.map { channel(it) }).map { it.channel.name })
    }
}
