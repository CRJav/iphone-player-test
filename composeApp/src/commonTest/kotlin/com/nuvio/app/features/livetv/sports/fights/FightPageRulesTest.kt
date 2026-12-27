package com.nuvio.app.features.livetv.sports.fights

import com.nuvio.app.features.livetv.sports.EventSource
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the fights page does with an event before, on and after its day. Invented events and names. */
class FightPageRulesTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t = checkNotNull(SportsDates.parseIso("2031-03-01T20:00Z"))

    private fun event(
        id: String = "espn:1", promotion: FightPromotion = FightPromotion.UFC, start: Long = t, state: GameState = GameState.PRE,
        hasTime: Boolean = true, title: String = "UFC 901: Example vs. Sample",
    ) = FightEvent(id, promotion, title, start, start + 5 * hour, hasTime, state)

    @Test
    fun aFeedThatLagsBehindDoesntKeepAnEventAmongTheComingOnes() {
        val e = event()
        assertEquals(GameState.PRE, e.stateAt(t - 1))
        assertFalse(e.mayHaveReplay(t - 1))
        assertEquals(GameState.LIVE, e.stateAt(t))
        assertTrue(e.mayHaveReplay(t))
        assertFalse(e.lacksResult(t + 3 * hour))
        val after = t + 8 * hour
        assertEquals(GameState.POST, e.stateAt(after))
        assertTrue(e.lacksResult(after))
        assertEquals(listOf(e), fightLists(listOf(e), after).past)
        // The feed isn't asked more often once its usual end has passed.
        assertFalse(e.mayBeOn(t + 6 * hour))
    }

    @Test
    fun theFeedsOwnWordCounts() {
        assertEquals(GameState.LIVE, event(state = GameState.LIVE).stateAt(t + 8 * hour))
        assertEquals(GameState.POST, event(state = GameState.LIVE).stateAt(t + 30 * hour))
        val over = event(state = GameState.POST)
        assertEquals(GameState.POST, over.stateAt(t + hour))
        assertFalse(over.lacksResult(t + 8 * hour))
    }

    @Test
    fun aDateOnlyHasAReplayFromThatDayOn() {
        val e = event(hasTime = false)
        assertEquals(GameState.PRE, e.stateAt(t + hour))
        assertTrue(e.mayHaveReplay(t))
        assertEquals(GameState.POST, e.stateAt(t + 30 * hour))
    }

    @Test
    fun thePostponedStayOutOfTheReplays() {
        val e = event(state = GameState.OFF)
        assertFalse(e.mayHaveReplay(t + hour))
        assertEquals(listOf(e), fightLists(listOf(e), t + hour).ahead)
        val later = fightLists(listOf(e), t + day)
        assertTrue(later.ahead.isEmpty() && later.on.isEmpty() && later.past.isEmpty())
    }

    @Test
    fun aGuideEventNeverPromisesAResult() {
        val guide = SportsEvent(
            id = "g1", leagueId = "guide/wwe", startMs = t, hasTime = true, state = GameState.PRE, title = "WWE Test Show",
            subtitle = null, status = null, away = null, home = null, source = EventSource.GUIDE,
        )
        val e = fightFromGuide(guide, FightPromotion.WWE)
        assertEquals("g1", e.sportsId)
        assertEquals(GameState.POST, e.stateAt(t + 4 * hour))
        assertFalse(e.lacksResult(t + 4 * hour))
    }

    @Test
    fun theReplaysOpenFirstForFourWeeks() {
        val past = event(state = GameState.POST)
        fun tab(now: Long) = firstTab(fightLists(listOf(past), now), now)
        assertEquals(FightTab.REPLAYS, tab(t + 27 * day))
        assertEquals(FightTab.AHEAD, tab(t + 29 * day))
        assertEquals(FightTab.AHEAD, firstTab(fightLists(emptyList(), t), t))
    }

    @Test
    fun howFarOffCountsCalendarDays() {
        val late = SportsDates.localDate(2031, 5, 5) + 23 * hour
        fun away(month: Int, date: Int) = daysAway(SportsDates.localDate(2031, month, date), late)
        assertNull(away(5, 4))
        assertEquals(DaysAway.Today, away(5, 5))
        // An hour away, and still tomorrow.
        assertEquals(DaysAway.Tomorrow, away(5, 6))
        assertEquals(DaysAway.Days(2), away(5, 7))
        assertEquals(DaysAway.Days(13), away(5, 18))
        assertEquals(DaysAway.Weeks(2), away(5, 19))
        assertEquals(DaysAway.Weeks(2), away(5, 25))
        assertEquals(DaysAway.Weeks(3), away(5, 26))
    }

    @Test
    fun anEventWeeksAheadNeverLooksBegun() {
        val before = t - 20 * day
        listOf(GameState.POST, GameState.LIVE, GameState.PRE).forEach {
            val e = event(state = it)
            assertEquals(GameState.PRE, e.stateAt(before))
            assertFalse(e.mayHaveReplay(before))
            assertEquals(listOf(e), fightLists(listOf(e), before).ahead)
        }
    }

    @Test
    fun aDateOnlyCanBeOnAndAPostponedOneStaysThatDay() {
        assertEquals(GameState.LIVE, event(hasTime = false, state = GameState.LIVE).stateAt(t + hour))
        val off = event(hasTime = false, state = GameState.OFF)
        assertEquals(listOf(off), fightLists(listOf(off), t + 20 * hour).ahead)
        assertTrue(fightLists(listOf(off), t + 25 * hour).ahead.isEmpty())
    }

    @Test
    fun recordsAndTheMissingResultGiveNothingAway() {
        fun bout(state: GameState) = FightBout(
            "3", null, Fighter("Al Example", null, null, "9-1-0", winner = false), Fighter("Bo Sample", null, null, null, winner = false), state,
        )
        val waiting = event().copy(bouts = listOf(bout(GameState.PRE)))
        assertFalse(waiting.hasSpoilers(t - hour))
        // The record can count this evening already.
        assertTrue(waiting.hasSpoilers(t + 8 * hour))
        assertFalse(waiting.saysNoResult(t + 8 * hour, hidden = true))
        assertTrue(waiting.saysNoResult(t + 8 * hour, hidden = false))
        assertFalse(event().copy(bouts = listOf(bout(GameState.POST))).saysNoResult(t + 8 * hour, hidden = false))
    }

    @Test
    fun oneGuideEventAtTwoTimesIsListedOnce() {
        val moved = event(id = "guide:1", promotion = FightPromotion.WWE, start = t + 3 * day, title = "WWE Test Show")
        assertEquals(listOf(moved), joinFights(emptyList(), listOf(moved, moved.copy(startMs = t))))
    }

    @Test
    fun aReminderOfAMovedOrCancelledEventIsOutdated() {
        val before = t - day
        assertFalse(reminderIsOutdated(event(), t, before))
        assertTrue(reminderIsOutdated(event(), t - hour, before))
        assertTrue(reminderIsOutdated(event(state = GameState.OFF), t, before))
        assertFalse(reminderIsOutdated(event(hasTime = false), t - hour, before))
        assertFalse(reminderIsOutdated(event(), t - hour, t + hour))
    }

    @Test
    fun yesterdayIsADayOfTheCalendar() {
        val now = SportsDates.localDate(2031, 1, 1) + hour
        assertTrue(wasYesterday(SportsDates.localDate(2030, 12, 31), now))
        assertFalse(wasYesterday(SportsDates.localDate(2031, 1, 1), now))
        assertFalse(wasYesterday(SportsDates.localDate(2030, 12, 30), now))
    }

    // ------------------------------------------------------------------ what stays on the phone

    @Test
    fun aYearOfScheduledShowsDoesntPushOutWhatWas() {
        fun show(n: Int) = event(id = "guide:$n", promotion = FightPromotion.WWE, start = t + n * day)
        val kept = keptFights((1..200).map { show(it) }, listOf(show(-1), show(-2)), t)
        assertEquals(listOf("guide:-1", "guide:-2", "guide:1"), kept.take(3).map { it.id })
        assertEquals(42, kept.size)
    }

    @Test
    fun aDateOnlyIsAskedForByItsOwnDay() {
        assertEquals("20310301", FightFeed.dayKeyOf(event(start = SportsDates.localDate(2031, 3, 1), hasTime = false)))
        assertEquals("20310301", FightFeed.dayKeyOf(event()))
    }

    @Test
    fun theFileGivesBackWhatWentIn() {
        val bout = FightBout(
            "3", "Lightweight", Fighter("Al Example", "https://example.org/1.png", null, "9-1-0", winner = true), Fighter(null, null, null, null, winner = false),
            GameState.POST, method = FightMethod.KNOCKOUT, round = 3, clock = "1:43",
        )
        val full = event(state = GameState.POST).copy(place = "Test Hall", bouts = listOf(bout), description = "One\n\nTwo", broadcasts = listOf("Test TV"), sportsId = "espn:mma/ufc:1")
        val back = assertNotNull(decodeFights(encodeFights(KeptFights(t, listOf(full, event(id = "espn:2"))))))
        assertEquals(t, back.readUntil)
        assertEquals(listOf(full, event(id = "espn:2")), back.events)
        assertNull(decodeFights(""))
        assertNull(decodeFights("not a file"))
    }

    @Test
    fun onlyWhatHasBegunIsKeptAndTheFreshAnswerWins() {
        val now = t + day
        val old = event(id = "espn:old", start = t - 70 * day, state = GameState.POST)
        val ahead = event(id = "espn:ahead", start = now + day)
        val off = event(id = "espn:off", state = GameState.OFF)
        val kept = keptFights(listOf(event(state = GameState.POST), ahead, off), listOf(event(), old, event(id = "espn:off")), now)
        assertEquals(listOf("espn:1"), kept.map { it.id })
        assertEquals(GameState.POST, kept.single().state)
        // Those sources name an event only while it is the next one.
        val show = event(id = "sportsdb:5", promotion = FightPromotion.WWE, start = now + day)
        assertEquals(listOf(show), keptFights(listOf(show), emptyList(), now))
    }

    @Test
    fun thePastIsReadOnceAndThenOnlyTheGap() {
        assertEquals(t - 62 * day, FightFeed.historyFrom(0L, t))
        assertNull(FightFeed.historyFrom(t - day, t))
        assertEquals(t - 13 * day, FightFeed.historyFrom(t - 10 * day, t))
        assertEquals(t - 62 * day, FightFeed.historyFrom(t + day, t))
        assertEquals(listOf("203012", "203101", "203102", "203103"), FightFeed.monthKeys(t - 62 * day, t))
    }

    @Test
    fun onlyAMissingResultIsAskedForAgain() {
        val now = t + 2 * day
        val done = event(id = "espn:done", state = GameState.POST)
        assertEquals(listOf("espn:1"), FightFeed.missingResults(listOf(done, event()), emptyList(), now).map { it.id })
        assertTrue(FightFeed.missingResults(listOf(event()), listOf(event()), now).isEmpty())
    }
}
