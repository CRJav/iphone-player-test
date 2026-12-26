package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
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
import kotlin.test.assertTrue

/** ESPN's short names for regional networks, against the names playlists use. */
class SportsRegionalNetworksTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val tip = now + hour

    private fun channel(name: String) =
        LiveChannel(name, "pl", "Playlist", name, null, null, null, "pl::Sports", "Sports", 1, "http://h/x.ts")

    private fun team(id: String, name: String, location: String, abbr: String) =
        TeamInfo("basketball/nba", id, name, "$location $name", abbr, location, null, null, null)

    private fun game(network: String) = SportsEvent(
        id = "espn:basketball/nba:1", leagueId = "basketball/nba", startMs = tip, hasTime = true, state = GameState.PRE,
        title = "Trail Blazers at Wizards", subtitle = null, status = null,
        away = Side(team("22", "Trail Blazers", "Portland", "POR"), null, null, false, false),
        home = Side(team("27", "Wizards", "Washington", "WSH"), null, null, false, true),
        broadcasts = listOf(network), source = EventSource.ESPN, espnId = "1",
    )

    /** The channels found for a game on [network], with [title] on all of them (null: no guide). */
    private fun found(network: String, vararg names: String, title: String? = "NBA Basketball") = SportsMatcher(
        GuideSearch.InMemory(if (title == null) emptyMap() else names.associateWith { listOf(EpgProgram(tip, tip + 3 * hour, title)) })
    ).match(SportsMatcher.Input(listOf(game(network)), names.map(::channel), emptyMap(), 0L, SportsSettings(), now))
        .matches["espn:basketball/nba:1"].orEmpty()

    private fun names(network: String, vararg names: String) = found(network, *names).map { it.channel.name }.toSet()

    @Test
    fun mnmtIsMonumentalAndStaysAMaybe() {
        val list = found("MNMT", "US Monumental Sports Network", "US: ESPN HD")
        assertEquals(listOf("US Monumental Sports Network"), list.map { it.channel.name })
        assertFalse(list.single().sure)
        assertEquals(MatchReason.ListedByEspn("MNMT"), list.single().how)
    }

    @Test
    fun monumentalAndItsSecondChannelAreKeptApart() {
        val all = arrayOf("US: Monumental Sports Network", "US: Monumental Sports Network 2")
        assertEquals(setOf(all[0]), names("MNMT", *all))
        assertEquals(setOf(all[1]), names("MNMT2", *all))
    }

    @Test
    fun aRegionalNetworkNeedsSportInTheGuide() {
        assertTrue(found("MNMT", "US Monumental Sports Network", title = null).isEmpty())
        assertTrue(found("MNMT", "US Monumental Sports Network", title = "Paid Programming").isEmpty())
        assertTrue(found("MNMT", "US Monumental Sports Network", title = "NBA Basketball: Heat at Celtics").isEmpty())
    }

    @Test
    fun aRegionFindsOnlyItsOwnFanDuelChannel() {
        val all = arrayOf("US: FanDuel Sports Southeast HD", "US: FanDuel Sports Network South", "US: Bally Sports Southeast", "US: FanDuel Sports Sun")
        assertEquals(setOf(all[0], all[2]), names("FanDuel SN SE", *all))
        assertEquals(setOf(all[1]), names("FanDuel SN South", *all))
        assertEquals(setOf(all[3]), names("FanDuel SN Sun", *all))
    }

    @Test
    fun nbcSportsRegionsAreKeptApart() {
        val all = arrayOf("US: NBC Sports Bay Area", "US: NBC Sports Boston", "US: NBC Sports California", "US: NBC Sports Philadelphia")
        assertEquals(setOf(all[0]), names("NBC Sports BA", *all))
        assertEquals(setOf(all[1]), names("NBC Sports BO", *all))
        assertEquals(setOf(all[2]), names("NBC Sports CA", *all))
        assertEquals(setOf(all[3]), names("NBC Sports Phil", *all))
    }

    @Test
    fun msgAndTheLosAngelesSportsNetsAreKeptApart() {
        val msg = arrayOf("US: MSG", "US: MSG 2", "US: MSG Sportsnet")
        assertEquals(setOf(msg[0]), names("MSG", *msg))
        assertEquals(setOf(msg[1]), names("MSG2", *msg))
        assertEquals(setOf(msg[2]), names("MSGSN", *msg))
        assertEquals(setOf(msg[0]), names("DAZN (MSG)", *msg))
        val la = arrayOf("US: Spectrum SportsNet", "US: Spectrum SportsNet LA", "CA: Sportsnet West")
        assertEquals(setOf(la[0]), names("Spectrum Sports Net", *la))
        assertEquals(setOf(la[1]), names("SportsNet LA", *la))
    }

    @Test
    fun theOtherShortNamesFindTheirChannels() {
        assertEquals(setOf("US: Marquee Sports Network"), names("Marquee Sports Net", "US: Marquee Sports Network"))
        assertEquals(setOf("US: Chicago Sports Network"), names("CHSN", "US: Chicago Sports Network"))
        assertEquals(setOf("US: YES Network"), names("DAZN (YES)", "US: YES Network", "UK: DAZN 1"))
        assertEquals(setOf("US: The CW"), names("CW", "US: The CW"))
        assertEquals(setOf("US: Disney+ 1"), names("Disney+", "US: Disney+ 1", "US: Disney Channel"))
    }
}
