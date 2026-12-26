package com.nuvio.app.features.livetv.sports.fights

import com.nuvio.app.features.livetv.sports.EventSource
import com.nuvio.app.features.livetv.sports.FeedError
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Invented events and names, in the shape of the public feeds. */
class FightFeedTest {
    private val hour = 3_600_000L
    private fun at(iso: String): Long = checkNotNull(SportsDates.parseIso(iso))

    private fun side(id: Int, name: String, order: Int, winner: Boolean = false) =
        """{"id":"$id","order":$order,"winner":$winner,"athlete":{"displayName":"$name","flag":{"href":"https://example.org/$id.png"}},"records":[{"summary":"9-1-0"}]}"""

    private fun bout(id: Int, date: String, status: String, state: String, sides: String, details: String = "", timeValid: Boolean = true) =
        """{"id":"$id","date":"$date","timeValid":$timeValid,"type":{"abbreviation":"Lightweight"},"competitors":[$sides],
            "status":{"period":3,"displayClock":"1:43","type":{"name":"$status","state":"$state"}},"details":[$details]}"""

    private fun card(date: String, status: String, state: String, vararg bouts: String, name: String = "UFC 901: Example vs. Sample 2") =
        """{"events":[{"id":"7","name":"$name","date":"$date","status":{"type":{"name":"$status","state":"$state"}},
            "venues":[{"fullName":"Test Hall","address":{"city":"Testville"}}],"competitions":[${bouts.joinToString(",")}]}]}"""

    private fun espn(raw: String, now: String) = FightFeed.parseEspn(raw, FightPromotion.UFC, at(now)).single()

    @Test
    fun aFinishedCardHasItsMainEventFirstAndItsCancelledBoutLast() {
        val e = espn(
            card(
                "2031-03-01T22:00Z", "STATUS_FINAL", "post",
                bout(1, "2031-03-01T22:00Z", "STATUS_FINAL", "post", side(11, "Ann First", 1, winner = true) + "," + side(12, "Bea Second", 2)),
                bout(2, "2031-03-01T23:00Z", "STATUS_CANCELED", "post", side(13, "Cas Third", 1) + "," + side(14, "Dee Fourth", 2)),
                bout(
                    3, "2031-03-02T02:00Z", "STATUS_FINAL", "post", side(16, "Bo Sample Jr.", 2, winner = true) + "," + side(15, "Al Example", 1),
                    details = """{"type":{"text":"Results"}},{"type":{"text":"Unofficial Winner Kotko"}}""",
                ),
            ),
            now = "2031-03-02T12:00Z",
        )
        assertEquals(listOf("3", "1", "2"), e.bouts.map { it.id })
        assertEquals(GameState.POST, e.state)
        assertEquals("Test Hall, Testville", e.place)
        assertEquals(at("2031-03-02T03:00Z"), e.endMs)
        val main = checkNotNull(e.mainEvent)
        assertEquals("Al Example", main.first.name)
        assertTrue(main.second.winner)
        assertEquals(FightMethod.KNOCKOUT, main.method)
        assertEquals(3, main.round)
        assertEquals("1:43", main.clock)
        assertNull(e.bouts[1].method)
        assertEquals(GameState.OFF, e.bouts[2].state)
        assertNull(e.bouts[2].round)
        val q = replayQuery(e)
        assertEquals("ufc", q.promotion)
        assertEquals(901, q.number)
        assertEquals("Example" to "Sample", q.mainEvent)
    }

    @Test
    fun boutsWithoutNamesAreLeftOutAndOneUnknownOpponentIsKept() {
        val e = espn(
            card(
                "2031-03-01T22:00Z", "STATUS_SCHEDULED", "pre",
                bout(1, "2031-03-01T22:00Z", "STATUS_SCHEDULED", "pre", side(1, "TBA", 1) + "," + side(2, "Opponent TBA", 2)),
                bout(2, "2031-03-01T22:00Z", "STATUS_SCHEDULED", "pre", ""),
                bout(3, "2031-03-01T22:00Z", "STATUS_SCHEDULED", "pre", side(3, "Al Example", 1) + "," + side(2, "Opponent TBA", 2)),
            ),
            now = "2031-02-20T12:00Z",
        )
        assertEquals(listOf("3"), e.bouts.map { it.id })
        assertNull(e.bouts[0].second.name)
        assertNull(e.bouts[0].second.photo)
        assertNull(e.bouts[0].round)
        assertFalse(e.hasSpoilers(at("2031-02-20T12:00Z")))
    }

    @Test
    fun betweenTwoBoutsTheCardIsStillOn() {
        val e = espn(
            card(
                "2031-03-01T22:00Z", "STATUS_SCHEDULED", "pre",
                bout(1, "2031-03-01T22:00Z", "STATUS_FINAL", "post", side(1, "Ann First", 1) + "," + side(2, "Bea Second", 2)),
                bout(2, "2031-03-02T02:00Z", "STATUS_SCHEDULED", "pre", side(3, "Al Example", 1) + "," + side(4, "Bo Sample", 2)),
            ),
            now = "2031-03-01T23:00Z",
        )
        assertEquals(GameState.LIVE, e.state)
        assertTrue(e.hasSpoilers(at("2031-03-01T23:00Z")))
    }

    @Test
    fun aFinishedBoutIsHiddenAlsoWhenItsCardLagsBehind() {
        val e = espn(
            card(
                "2031-03-01T22:00Z", "STATUS_SCHEDULED", "pre",
                bout(1, "2031-03-01T22:00Z", "STATUS_FINAL", "post", side(1, "Ann First", 1, winner = true) + "," + side(2, "Bea Second", 2)),
            ),
            now = "2031-03-01T23:00Z",
        )
        assertEquals(GameState.PRE, e.state)
        assertTrue(e.hasSpoilers(at("2031-03-01T23:00Z")))
    }

    @Test
    fun aCardWithoutATimeIsOnItsAmericanDay() {
        val e = espn(
            card("2031-03-02T04:00Z", "STATUS_SCHEDULED", "pre", bout(1, "2031-03-02T04:00Z", "STATUS_SCHEDULED", "pre", side(3, "Al Example", 1) + "," + side(4, "Bo Sample", 2), timeValid = false)),
            now = "2031-02-20T12:00Z",
        )
        assertFalse(e.hasTime)
        assertEquals(SportsDates.localDate(2031, 3, 1), e.startMs)
    }

    @Test
    fun anAnswerWithoutEventsIsAFailureAndNullIsNone() {
        assertFailsWith<FeedError> { FightFeed.parseEspn("{}", FightPromotion.UFC, 0L) }
        assertFailsWith<FeedError> { FightFeed.parseSportsDb("{}", FightPromotion.WWE) }
        assertTrue(FightFeed.parseSportsDb("""{"events":null}""", FightPromotion.WWE).isEmpty())
    }

    private fun show(name: String, stamp: String, localTime: String, status: String, result: String, day: String = stamp.take(10), postponed: String = "no") =
        """{"events":[{"idEvent":"5","strEvent":"$name","strTimestamp":"$stamp","strTime":"${stamp.drop(11)}","strTimeLocal":"$localTime","dateEvent":"${stamp.take(10)}",
            "dateEventLocal":"$day","strStatus":"$status","strPostponed":"$postponed","strVenue":"","strCity":"Testville","strDescriptionEN":"One\r\n\r\n\r\nTwo","strResult":"$result"}]}"""

    @Test
    fun aShowsResultIsOnlyReadOnceItIsOver() {
        val before = FightFeed.parseSportsDb(show("RAW #9001", "2031-03-04T01:00:00", "20:00:00", "", "A vs. B"), FightPromotion.WWE).single()
        assertNull(before.result)
        assertEquals("One\n\nTwo", before.description)
        assertEquals("Testville", before.place)
        assertEquals(GameState.PRE, before.stateAt(before.startMs - 1))
        assertEquals(GameState.LIVE, before.stateAt(before.startMs))
        assertEquals(GameState.POST, before.stateAt(before.endMs))
        assertFalse(before.hasSpoilers(before.startMs - 1))
        assertTrue(before.hasSpoilers(before.startMs))
        val after = FightFeed.parseSportsDb(show("RAW #9001", "2031-03-04T01:00:00", "20:00:00", "FT", "A defeats B"), FightPromotion.WWE).single()
        assertEquals("A defeats B", after.result)
        assertTrue(after.hasSpoilers(after.endMs))
        assertEquals(9001, replayQuery(after).number)
        assertNull(replayQuery(after).mainEvent)
    }

    @Test
    fun midnightWithoutALocalTimeIsADayOnly() {
        val e = FightFeed.parseSportsDb(show("RAW #9001", "2031-03-03T00:00:00", "", "", ""), FightPromotion.WWE).single()
        assertFalse(e.hasTime)
        assertEquals(SportsDates.localDate(2031, 3, 3), e.startMs)
        assertEquals(GameState.PRE, e.stateAt(e.startMs + 20 * hour))
        assertEquals(GameState.POST, e.stateAt(e.startMs + 30 * hour))
        val off = FightFeed.parseSportsDb(show("Example vs Sample", "2031-03-04T01:00:00", "20:00:00", "", "", postponed = "yes"), FightPromotion.BOXING).single()
        assertEquals(GameState.OFF, off.state)
        assertTrue(off.postponed)
    }

    // ------------------------------------------------------------------ the TV guide's events

    private fun listed(promotion: FightPromotion, title: String, start: Long, hasTime: Boolean = true) = FightEvent(
        id = "sportsdb:$title", promotion = promotion, title = title, startMs = start, endMs = start + 3 * hour, hasTime = hasTime, state = GameState.PRE,
    )

    private fun guide(promotion: FightPromotion, title: String, start: Long) = fightFromGuide(
        SportsEvent(
            id = title + start, leagueId = promotion.leagueId, startMs = start, hasTime = true, state = GameState.PRE, title = title,
            subtitle = "About it", status = null, away = null, home = null, source = EventSource.GUIDE,
        ),
        promotion,
    )

    @Test
    fun theSameShowInTheGuideCountsOnceAndGivesTheTime() {
        val day = SportsDates.localDate(2031, 3, 3)
        val feed = listOf(listed(FightPromotion.WWE, "RAW #9001", day, hasTime = false))
        val all = joinFights(feed, listOf(guide(FightPromotion.WWE, "WWE Monday Night Raw", day + 20 * hour), guide(FightPromotion.WWE, "WWE NXT", day + 22 * hour)))
        assertEquals(listOf("RAW #9001", "WWE NXT"), all.map { it.title })
        assertTrue(all[0].hasTime)
        assertEquals(day + 20 * hour, all[0].startMs)
        assertFalse(all[0].fromGuide)
        assertTrue(all[1].fromGuide)
    }

    @Test
    fun nextWeeksShowIsAnotherOne() {
        val t = at("2031-03-04T01:00Z")
        val all = joinFights(listOf(listed(FightPromotion.WWE, "RAW #9001", t)), listOf(guide(FightPromotion.WWE, "WWE Raw", t + 7 * 24 * hour)))
        assertEquals(2, all.size)
    }

    @Test
    fun boxingGoesByBothNames() {
        val t = at("2031-03-01T20:00Z")
        val feed = listOf(listed(FightPromotion.BOXING, "Alan Example vs Boris Sample", t))
        assertEquals(1, joinFights(feed, listOf(guide(FightPromotion.BOXING, "Boxing: Sample v Example", t - hour))).size)
        assertEquals(2, joinFights(feed, listOf(guide(FightPromotion.BOXING, "Carlos Tester vs Dirk Trialman", t))).size)
        // Only "Boxing": the event around that time, and nothing else.
        assertEquals(1, joinFights(feed, listOf(guide(FightPromotion.BOXING, "Live Boxing", t - 2 * hour))).size)
        assertEquals(2, joinFights(feed, listOf(guide(FightPromotion.BOXING, "Live Boxing", t - 12 * hour))).size)
    }

    // ------------------------------------------------------------------ lists, times and names

    @Test
    fun askedAgainAfter15MinutesOr2WhileOneIsOn() {
        val t = at("2031-03-01T20:00Z")
        val minute = 60_000L
        assertEquals(t + 15 * minute, nextFightRead(emptyList(), t))
        assertEquals(t + 2 * minute, nextFightRead(listOf(listed(FightPromotion.BOXING, "A", t - hour)), t))
        assertEquals(t + 5 * minute, nextFightRead(listOf(listed(FightPromotion.BOXING, "A", t + 5 * minute)), t))
        assertEquals(t + 2 * minute, nextFightRead(listOf(listed(FightPromotion.BOXING, "A", t + minute)), t))
        assertEquals(t + 15 * minute, nextFightRead(listOf(listed(FightPromotion.BOXING, "A", t - 9 * hour)), t))
    }

    @Test
    fun soonestAheadAndLatestPastComeFirst() {
        val t = at("2031-03-01T20:00Z")
        val events = listOf(-90L, -30L, -1L, 60L, 30L).map { listed(FightPromotion.BOXING, "Card $it", t + it * hour) }
        val lists = fightLists(events, t)
        assertEquals(listOf("Card -1"), lists.on.map { it.title })
        assertEquals(listOf("Card 30", "Card 60"), lists.ahead.map { it.title })
        assertEquals(listOf("Card -30", "Card -90"), lists.past.map { it.title })
    }

    @Test
    fun lastNamesFromATitle() {
        assertEquals("Example" to "Sample", namesInTitle("Boxing : Al Example v Bo Sample II - Main card"))
        assertEquals("Example" to "Sample", namesInTitle("Al Example vs Bo Sample"))
        assertNull(namesInTitle("Test Boxing 8"))
        assertEquals("Sample", lastName("Bo Sample, Jr."))
        assertNull(fightNumber(FightPromotion.BOXING, "Test Boxing 8"))
        assertEquals(12, fightNumber(FightPromotion.PFL, "PFL 12: Example vs. Sample"))
        assertNull(fightNumber(FightPromotion.PFL, "PFL 2031 Finals"))
    }
}
