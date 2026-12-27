package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.model.LiveTvClock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SportsAutoplayTest {
    private val minute = 60_000L
    private val start = 1_798_308_000_000L

    private fun game(state: GameState = GameState.PRE, hasTime: Boolean = true) =
        SportsEvent("game", "hockey/nhl", start, hasTime, state, "Flyers at Blackhawks", null, null, null, null)

    private fun plays(ev: SportsEvent, now: Long, mode: SportsAutoplayMode = SportsAutoplayMode.IMMEDIATE, evenWhenOff: Boolean = false) =
        SportsAutoplay.tapPlays(ev, mode, now, evenWhenOff)

    @Test
    fun aGameTheFeedStillCallsNotStartedPlaysFromItsListedStartForAnHour() {
        assertFalse(plays(game(), start - 1))
        assertTrue(plays(game(), start))
        assertTrue(plays(game(), start + 10 * minute))
        assertTrue(plays(game(), start + 3_600_000L))
        assertFalse(plays(game(), start + 3_600_001L))
    }

    @Test
    fun aLiveGamePlaysWheneverItStartedAndOthersOpenTheirPage() {
        for (now in listOf(start - 10 * minute, start + 10 * minute, start + 300 * minute)) {
            assertTrue(plays(game(GameState.LIVE), now))
            assertFalse(plays(game(GameState.POST), now))
            // Postponed, cancelled, suspended.
            assertFalse(plays(game(GameState.OFF), now))
        }
        assertFalse(plays(game(hasTime = false), start + 10 * minute))
        assertFalse(plays(game().copy(delayed = true), start + 10 * minute))
    }

    @Test
    fun gameAutoplayOffOpensThePageUnlessTheRowIsSetToPlay() {
        val now = start + 10 * minute
        assertFalse(plays(game(), now, SportsAutoplayMode.OFF))
        assertTrue(plays(game(), now, SportsAutoplayMode.OFF, evenWhenOff = true))
        assertTrue(plays(game(), now, SportsAutoplayMode.CHECK))
        assertFalse(plays(game(), start - 1, SportsAutoplayMode.OFF, evenWhenOff = true))
    }

    @Test
    fun aDelayedStartIsReadFromTheFeedAndKept() {
        fun read(name: String, state: String): SportsEvent {
            val teams = JSONArray()
                .put(JSONObject().put("homeAway", "home").put("team", JSONObject().put("id", "h").put("name", "Home")))
                .put(JSONObject().put("homeAway", "away").put("team", JSONObject().put("id", "a").put("name", "Away")))
            val status = JSONObject().put("type", JSONObject().put("name", name).put("state", state))
            val event = JSONObject().put("id", "1").put("date", "2026-12-27T20:00Z")
                .put("competitions", JSONArray().put(JSONObject().put("competitors", teams).put("status", status)))
            val league = League("hockey/nhl", Sport.HOCKEY, "NHL", "NHL")
            return SportsFeeds.parseScoreboard(league, JSONObject().put("events", JSONArray().put(event)).toString()).single()
        }
        val late = read("STATUS_DELAYED", "pre")
        assertEquals(GameState.PRE, late.state)
        assertTrue(late.delayed)
        assertTrue(SportsEventCodec.decode(SportsEventCodec.encode(listOf(late)))!!.single().delayed)
        assertFalse(read("STATUS_SCHEDULED", "pre").delayed)
        // Stopped after it began: live, as before.
        assertFalse(read("STATUS_RAIN_DELAY", "in").delayed)
        assertEquals(GameState.OFF, read("STATUS_POSTPONED", "pre").state)
    }

    /** What selectGame does with a tap (null: the page), without its settings and its player. */
    @Test
    fun aRowSetToPlayPlaysAtOnceWithGameAutoplayOff() {
        val now = start + 10 * minute
        assertEquals(SportsAutoplayMode.IMMEDIATE, SportsAutoplay.tapMode(game(), SportsAutoplayMode.OFF, now, evenWhenOff = true))
        assertEquals(SportsAutoplayMode.CHECK, SportsAutoplay.tapMode(game(), SportsAutoplayMode.CHECK, now, evenWhenOff = true))
        assertNull(SportsAutoplay.tapMode(game(), SportsAutoplayMode.OFF, now))
        assertNull(SportsAutoplay.tapMode(game(GameState.POST), SportsAutoplayMode.OFF, now, evenWhenOff = true))
    }

    @Test
    fun aSavedGameWithoutTheDelayedFieldIsNotDelayed() {
        val saved = SportsEventCodec.encode(listOf(game()))
        assertFalse("\"dl\"" in saved)
        assertFalse(SportsEventCodec.decode(saved)!!.single().delayed)
    }

    private fun iso(ms: Long) = SportsDates.isoOut(ms)

    /** Sessions as (abbreviation, start, status name, state); the weekend itself is called [weekend]. */
    private fun race(weekend: String, vararg sessions: List<Any?>): SportsEvent {
        val comps = JSONArray()
        for ((abbr, at, name, state) in sessions) {
            val type = JSONObject().put("state", state)
            if (name != null) type.put("name", name)
            comps.put(JSONObject().put("date", iso(at as Long)).put("type", JSONObject().put("abbreviation", abbr))
                .put("status", JSONObject().put("type", type)))
        }
        val event = JSONObject().put("id", "1").put("name", "Grand Prix").put("date", iso(sessions.first()[1] as Long))
            .put("status", JSONObject().put("type", JSONObject().put("name", weekend).put("state", "pre"))).put("competitions", comps)
        val league = League("racing/f1", Sport.RACING, "Formula 1", "F1", kind = LeagueKind.EVENT)
        return SportsFeeds.parseScoreboard(league, JSONObject().put("events", JSONArray().put(event)).toString()).single()
    }

    @Test
    fun aDelayedRaceOpensItsPageAndDoesNotMarkTheNextSession() {
        val now = LiveTvClock.nowMs()
        val began = now - 10 * minute
        val late = race("STATUS_SCHEDULED", listOf("Race", began, "STATUS_DELAYED", "pre"))
        assertEquals(GameState.PRE, late.state)
        assertTrue(late.delayed)
        assertFalse(plays(late, now))
        // Its own word counts, not the weekend's.
        assertTrue(plays(race("STATUS_DELAYED", listOf("Race", began, "STATUS_SCHEDULED", "pre")), now))
        // Without a word of its own, the weekend's.
        assertTrue(race("STATUS_DELAYED", listOf("Race", began, null, "pre")).delayed)
        // Qualifying was delayed and is over the half hour: the race is next, and isn't delayed.
        val next = race("STATUS_DELAYED", listOf("Qual", now - 40 * minute, "STATUS_DELAYED", "pre"), listOf("Race", now + 1_440 * minute, "STATUS_SCHEDULED", "pre"))
        assertEquals("race", next.noteCode)
        assertFalse(next.delayed)
        assertFalse(race("STATUS_IN_PROGRESS", listOf("Race", began, "STATUS_DELAYED", "in")).delayed)
    }

    @Test
    fun aDelayedHockeyTechGameIsReadBeforeItsStartOnly() = runTest {
        suspend fun read(code: String, day: String, status: String, number: String): SportsEvent {
            val game = "{\"ID\":\"1\",\"GameDateISO8601\":\"${day}T19:00:00Z\",\"GameStatusString\":\"$status\",\"GameStatus\":\"$number\"," +
                "\"HomeID\":\"1\",\"HomeLongName\":\"Home\",\"VisitorID\":\"2\",\"VisitorLongName\":\"Away\"}"
            val key = day.replace("-", "")
            val raw = OtherFeeds.scoreboard("hockeytech/$code", key, key) { url ->
                if ("view=scorebar" in url) "{\"SiteKit\":{\"Scorebar\":[$game]}}" else "{\"SiteKit\":{\"Schedule\":[]}}"
            }.raw
            return SportsFeeds.parseScoreboard(League("hockeytech/$code", Sport.HOCKEY, code, code), raw).single()
        }
        // The feeds' answers are kept for the whole app: leagues no other test asks for.
        assertTrue(read("whl", "2027-01-16", "Delayed", "1").let { it.state == GameState.PRE && it.delayed })
        assertTrue(read("ushl", "2027-01-16", "Delayed", "2").let { it.state == GameState.LIVE && !it.delayed })
    }

    @Test
    fun aDelayedMinorLeagueGameIsReadBeforeItsStartOnly() = runTest {
        suspend fun read(sport: String, abstract: String, detailed: String): JSONObject {
            fun side(id: Int, name: String) = "{\"team\":{\"id\":$id,\"name\":\"$name\"},\"score\":0}"
            val game = "{\"gamePk\":7,\"gameDate\":\"2027-06-15T19:00:00Z\",\"status\":{\"abstractGameState\":\"$abstract\",\"detailedState\":\"$detailed\"}," +
                "\"linescore\":{\"inningState\":\"Top\",\"currentInningOrdinal\":\"5th\"},\"teams\":{\"home\":${side(1, "Home")},\"away\":${side(2, "Away")}}}"
            val raw = OtherFeeds.scoreboard("milb/$sport", "20270615", "20270615") { "{\"dates\":[{\"games\":[$game]}]}" }.raw
            return JSONObject(raw)
        }
        fun parsed(raw: JSONObject) = SportsFeeds.parseScoreboard(League("milb/911", Sport.BASEBALL, "Minors", "MiLB"), raw.toString()).single()
        fun name(raw: JSONObject) = raw.optJSONArray("events")!!.optJSONObject(0)!!.optJSONArray("competitions")!!.optJSONObject(0)!!
            .optJSONObject("status")!!.optJSONObject("type")!!.optString("name")
        assertTrue(parsed(read("911", "Preview", "Delayed Start: Rain")).let { it.state == GameState.PRE && it.delayed })
        // Stopped under way: live, and without the name that would hide who is batting.
        val stopped = read("912", "Live", "Delayed: Rain")
        assertTrue(parsed(stopped).let { it.state == GameState.LIVE && !it.delayed })
        assertEquals("", name(stopped))
    }

    @Test
    fun postponedAndDelayedAreReadFromFixturesAndTheSportsDb() {
        fun fixture(status: String) = SportsFeeds.parseFixtures(League("darts", Sport.OTHER, "Darts", "DARTS"),
            "{\"events\":[{\"match\":1,\"date_utc\":\"2027-01-15\",\"time_utc\":\"19:00\",\"fixture\":\"Final\",\"status\":\"$status\"}]}").single()
        assertEquals(GameState.OFF, fixture("postponed").state)
        assertEquals(GameState.OFF, fixture("cancelled").state)
        assertTrue(fixture("delayed").delayed)
        assertFalse(fixture("scheduled").delayed)
        assertEquals(GameState.PRE, fixture("completed").state)
        fun team(status: String) = SportsFeeds.parseFootballLeague(League("tsdb/1", Sport.FOOTBALL, "League", "LG"),
            "{\"events\":[{\"id\":\"1\",\"home\":\"A\",\"away\":\"B\",\"start\":\"2027-01-15T19:00:00Z\",\"hasTime\":true,\"state\":\"pre\",\"status\":\"$status\"}]}", emptyMap()).single()
        assertEquals(GameState.OFF, team("Postponed").state)
        assertTrue(team("Delayed").delayed)
        assertFalse(team("NS").delayed)
    }
}
