package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.FollowedTeam
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.MatchReason
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.TeamInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardCoverageTest {
    private val minute = 60_000L
    private val now = 1_798_308_000_000L
    private val nfl = "football/nfl"
    private val nba = "basketball/nba"
    private val f1 = "racing/f1"
    private val lions = SportsFollows(teams = listOf(FollowedTeam(nfl, "8", "Lions", "DET", null, null)))

    private fun side(league: String, id: String, home: Boolean) =
        Side(TeamInfo(league, id, id, id, id, null, null, null, null), "0", null, false, home)

    private fun game(league: String, away: String, home: String, state: GameState = GameState.LIVE, startMs: Long = now) =
        SportsEvent("$league:$away-$home", league, startMs, true, state, "$away at $home", null, null, side(league, away, false), side(league, home, true))

    private fun race(state: GameState = GameState.LIVE) = SportsEvent("race", f1, now, true, state, "Race", null, null, null, null)

    private fun leagues(
        events: List<SportsEvent>, master: Boolean = true, choices: Map<String, LeagueCardChoice> = emptyMap(),
        hidden: Set<String> = emptySet(), follows: SportsFollows = lions, follow: Set<String> = emptySet(),
        readNow: Set<String> = emptySet()
    ) = cardLeaguesToRead(events, now, master, choices, hidden, follows, follow, readNow)

    @Test
    fun followAloneReadsALimitedNumberOfLeaguesAndNeverDropsTheOnesItHas() {
        val ids = (1..25).map { "soccer/$it" }
        val soon = game("soccer/0", "1", "2", GameState.PRE, now + 1_000L)
        val events = listOf(soon) + ids.map { game(it, "1", "2") }
        val follow = (ids + "soccer/0").toSet()
        assertEquals(ids.take(FOLLOW_LEAGUES_MAX).toSet(), leagues(events, master = false, follow = follow))
        val kept = leagues(events, master = false, follow = follow, readNow = setOf("soccer/25"))
        assertEquals(FOLLOW_LEAGUES_MAX, kept.size)
        assertEquals(true, "soccer/25" in kept)
        // A league that makes cards itself comes on top.
        assertEquals(FOLLOW_LEAGUES_MAX + 1, leagues(events + game(nfl, "8", "3"), follow = follow).size)
    }

    private fun followLeagues(events: List<SportsEvent>, follows: SportsFollows, onScreen: String) = cardLeaguesToRead(
        events, now, false, emptyMap(), emptySet(), follows, events.map { it.leagueId }.toSet(), onScreen = setOf(onScreen),
        place = { FollowRank().place(it) }
    )

    @Test
    fun theGameOnScreenThenFollowedTeamsThenTheOrderOfLeaguesAndNeverMoreThanTen() {
        val ids = (1..15).map { "soccer/$it" }
        // Teams of their own in every league: a followed soccer team counts in all of soccer, by its id.
        val events = ids.map { game(it, "$it-a", "$it-b") } + game(nfl, "1", "2") + game(nba, "1", "2")
        val few = SportsFollows(teams = ids.take(3).map { FollowedTeam(it, "$it-a", "Lions", "DET", null, null) })
        val read = followLeagues(events, few, onScreen = "soccer/15")
        assertEquals(listOf("soccer/15", "soccer/1", "soccer/2", "soccer/3", nfl, nba), read.take(6))
        assertEquals(FOLLOW_LEAGUES_MAX, read.size)
        // A followed team in every league: still ten, and the one on screen is among them.
        val all = SportsFollows(teams = ids.map { FollowedTeam(it, "$it-a", "Lions", "DET", null, null) })
        assertEquals(FOLLOW_LEAGUES_MAX, followLeagues(events, all, onScreen = nba).size)
        assertTrue(nba in followLeagues(events, all, onScreen = nba))
    }

    @Test
    fun onlyLeaguesThatCanMakeACardAreRead() {
        val events = listOf(game(nfl, "8", "3"), game(nba, "1", "2"))
        assertEquals(setOf(nfl), leagues(events))
        assertEquals(setOf(nfl, nba), leagues(events, choices = mapOf(nba to LeagueCardChoice(other = OtherCards.SCORES))))
        // The followed team isn't playing.
        assertEquals(emptySet(), leagues(listOf(game(nfl, "3", "4"))))
        assertEquals(emptySet(), leagues(events, choices = mapOf(nfl to LeagueCardChoice(followed = FollowedCards.NONE))))
    }

    @Test
    fun aGameMustBeNear() {
        assertEquals(setOf(nfl), leagues(listOf(game(nfl, "8", "3", GameState.PRE, now + 59 * minute))))
        assertEquals(emptySet(), leagues(listOf(game(nfl, "8", "3", GameState.PRE, now + 61 * minute))))
        assertEquals(emptySet(), leagues(listOf(game(nfl, "8", "3", GameState.POST))))
    }

    @Test
    fun followTheActionAddsItsLeaguesButNeverAHiddenOne() {
        val events = listOf(game(nfl, "8", "3"), game(nba, "1", "2"))
        assertEquals(setOf(nba), leagues(events, master = false, follow = setOf(nba)))
        assertEquals(setOf(nfl), leagues(events, follow = setOf(nba), hidden = setOf(nba)))
        assertEquals(emptySet(), leagues(events, master = false))
    }

    @Test
    fun aRaceIsFollowedThroughItsLeague() {
        assertEquals(emptySet(), leagues(listOf(race())))
        assertEquals(setOf(f1), leagues(listOf(race()), follows = SportsFollows(pins = listOf(f1))))
        // A followed league is no followed team.
        assertFalse(cardGameIsFollowed(nfl, listOf("3", "4"), SportsFollows(pins = listOf(nfl))))
    }

    @Test
    fun aLeagueCountsFromAReadMadeAfterItWasAskedFor() {
        val fresh = LeagueFreshness()
        val old = now - 40 * minute
        assertEquals(emptySet(), fresh.update(setOf(nfl), now) { old }.ready)
        // Just read: its games may not have reached the list yet.
        assertEquals(emptySet(), fresh.update(setOf(nfl), now + 6_000) { now + 5_000 }.ready)
        assertEquals(LeagueFreshness.Step(setOf(nfl), setOf(nfl)), fresh.update(setOf(nfl), now + 8_000) { now + 5_000 })
        assertEquals(LeagueFreshness.Step(setOf(nfl), emptySet()), fresh.update(setOf(nfl), now + 25_000) { now + 25_000 })
        assertTrue(fresh.isReady(nfl))
    }

    @Test
    fun aLeagueReadSecondsAgoNeedsNoWait() {
        assertEquals(setOf(nfl), LeagueFreshness().update(setOf(nfl), now) { now - 10_000 }.ready)
    }

    @Test
    fun aLongGapStartsTheLeagueAfresh() {
        val fresh = LeagueFreshness()
        fresh.update(setOf(nfl), now) { now - 5_000 }
        val back = now + 20 * minute
        assertEquals(emptySet(), fresh.update(setOf(nfl), back) { back }.ready)
        assertEquals(setOf(nfl), fresh.update(setOf(nfl), back + 3_000) { back }.restarted)
    }

    @Test
    fun aLeagueLeftOutStartsAgain() {
        val fresh = LeagueFreshness()
        fresh.update(setOf(nfl), now) { now - 5_000 }
        fresh.update(emptySet(), now + minute) { now }
        assertFalse(fresh.isReady(nfl))
        assertEquals(emptySet(), fresh.update(setOf(nfl), now + 2 * minute) { now }.ready)
    }

    private fun match(key: String, score: Int) = ChannelMatch(
        LiveChannel(key, "s", "s", key, null, null, null, "g", "g", 1, "http://example.invalid/$key"),
        score, MatchReason.ChannelName, null, null, false
    )

    @Test
    fun onlySureMatchesOfGamesOnNowMayBeOnTheChannel() {
        val matches = mapOf("a" to listOf(match("one", 90)), "b" to listOf(match("one", 80)), "c" to listOf(match("one", 60)), "d" to listOf(match("one", 90)))
        assertEquals(setOf("a", "b"), gamesOnChannel("one", matches) { it != "d" })
    }

    @Test
    fun aGameTheChannelMayBeShowingIsHeldBackToo() {
        assertEquals(30_000L, cardDelayOnChannel(30_000L, true, "a", setOf("a", "b"), "b"))
        assertEquals(0L, cardDelayOnChannel(30_000L, true, "a", setOf("a", "b"), "x"))
        assertEquals(30_000L, cardDelayOnChannel(30_000L, true, null, emptySet(), "x"))
        assertEquals(0L, cardDelayOnChannel(30_000L, false, null, setOf("x"), "x"))
    }
}
