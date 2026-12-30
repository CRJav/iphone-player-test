package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.player.PlayerBusy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowMovesTest {
    @Test
    fun itMovesOnlyWhenNothingIsInTheWay() {
        assertEquals(FollowMove.FREE, followMoveNow(null, false, false, 100L, 100L))
        for (busy in PlayerBusy.entries) assertEquals(FollowMove.NOT_NOW, followMoveNow(busy, false, false, 100L, 0L))
        assertEquals(FollowMove.NOT_NOW, followMoveNow(null, false, true, 100L, 0L))
        assertEquals(FollowMove.NOT_NOW, followMoveNow(null, false, false, 99L, 100L))
    }

    @Test
    fun aFailedChannelMayBeLeftWhileItsErrorShows() {
        assertEquals(FollowMove.AFTER_FAILURE, followMoveNow(PlayerBusy.ERROR, true, false, 1L, 0L))
        assertEquals(FollowMove.NOT_NOW, followMoveNow(PlayerBusy.PANEL_OPEN, true, false, 1L, 0L))
        assertEquals(FollowMove.NOT_NOW, followMoveNow(PlayerBusy.ERROR, true, true, 1L, 0L))
    }

    @Test
    fun aFailureDuringTheViewersPauseMovesNothing() {
        assertEquals(FollowMove.NOT_NOW, followMoveNow(PlayerBusy.ERROR, true, false, 1L, 0L, viewerPaused = true))
        // Resumed, or stopped by the app itself after a lost connection.
        assertEquals(FollowMove.AFTER_FAILURE, followMoveNow(PlayerBusy.ERROR, true, false, 1L, 0L, viewerPaused = false))
    }

    @Test
    fun itsOwnSwitchIsNotTheViewers() {
        val channel = FollowChannel("a", 3)
        assertEquals(ChannelReport.OWN, channel.report("a", 3, 0L))
        channel.goTo("b")
        // The player still reports the old one for a moment.
        assertEquals(ChannelReport.OWN, channel.report("a", 3, 10L))
        assertEquals(ChannelReport.OWN, channel.report("b", 3, 20L))
        assertEquals("b", channel.key)
    }

    @Test
    fun aSwitchThatWasNotMadeGoesBack() {
        val channel = FollowChannel("a", 0)
        channel.goTo("b")
        channel.stayed()
        assertEquals("a", channel.key)
        assertEquals(ChannelReport.OWN, channel.report("a", 0, 0L))
    }

    @Test
    fun aBackupFeedStaysAndAZapDoesNot() {
        val channel = FollowChannel("a", 0)
        assertEquals(ChannelReport.BACKUP, channel.report("a2", 0, 0L))
        assertEquals("a2", channel.key)
        // Pressed now, reported a moment later.
        assertEquals(ChannelReport.OWN, channel.report("a2", 1, 1_000L))
        assertEquals(ChannelReport.VIEWER, channel.report("c", 1, 3_000L))
    }

    @Test
    fun whileTheViewerIsChoosingNothingMoves() {
        val channel = FollowChannel("a", 0)
        assertFalse(channel.viewerIsChoosing(0, 0L))
        // Known at the press, also before the player reports anything.
        assertTrue(channel.viewerIsChoosing(1, 0L))
        channel.report("a", 1, 1_000L)
        assertTrue(channel.viewerIsChoosing(1, 20_000L))
        assertFalse(channel.viewerIsChoosing(1, 21_000L))
    }

    @Test
    fun aChoiceThatFailedDoesNotCountForTheNextSwitch() {
        val channel = FollowChannel("a", 0)
        channel.report("a", 1, 0L)
        channel.goTo("b")
        assertEquals(ChannelReport.OWN, channel.report("a", 1, 1_000L))
    }

    @Test
    fun aZapDuringItsOwnSwitchIsTheViewers() {
        val channel = FollowChannel("a", 0)
        channel.goTo("b")
        assertEquals(ChannelReport.VIEWER, channel.report("c", 1, 0L))
    }

    // ---- Moving on after a quiet time ----

    /** A tick every second for [seconds] after [from]; returns the time of the last one. */
    private fun FollowQuiet.countFor(seconds: Int, from: Long): Long {
        for (i in 1..seconds) count(from + i * 1_000L)
        return from + seconds * 1_000L
    }

    @Test
    fun theNextGameIsAnnouncedForTheLastFifteenSeconds() {
        val q = FollowQuiet(5 * 60_000L)
        q.count(0L)
        var now = q.countFor(284, 0L)
        assertFalse(q.mayAnnounce)
        now = q.countFor(1, now)
        assertTrue(q.mayAnnounce)
        q.announce("b", now)
        assertFalse(q.mayAnnounce)
        assertEquals(300_000L, q.switchAtMs)
        now = q.countFor(14, now)
        assertFalse(q.isOver)
        assertEquals(300_000L, q.switchAtMs)
        q.countFor(1, now)
        assertTrue(q.isOver)
        assertEquals("b", q.nextGameId)
    }

    @Test
    fun onlyFreeTimeCountsAndAGapCountsForAFewSeconds() {
        val q = FollowQuiet(5 * 60_000L)
        q.count(0L)
        var now = q.countFor(100, 0L)
        for (i in 1..500) q.hold(now + i * 1_000L)
        now = q.countFor(100, now + 500_000L)
        // The app was suspended for an hour: 3 seconds of it count.
        now += 3_600_000L
        q.count(now)
        now = q.countFor(81, now)
        assertFalse(q.mayAnnounce)
        q.countFor(1, now)
        assertTrue(q.mayAnnounce)
    }

    @Test
    fun whateverGetsInTheWayTakesTheAnnouncementBackToItsBeginning() {
        val q = FollowQuiet(5 * 60_000L)
        q.count(0L)
        var now = q.countFor(285, 0L)
        q.announce("b", now)
        now = q.countFor(10, now) + 1_000L
        q.hold(now)
        assertNull(q.nextGameId)
        now = q.countFor(1, now)
        assertTrue(q.mayAnnounce)
        q.announce("c", now)
        assertEquals(now + 15_000L, q.switchAtMs)
        // The app was away in the middle of it.
        now = q.countFor(10, now) + 60_000L
        q.count(now)
        assertNull(q.nextGameId)
        assertTrue(q.mayAnnounce)
        q.announce("c", now)
        assertEquals(now + 15_000L, q.switchAtMs)
        now = q.countFor(14, now)
        assertFalse(q.isOver)
        q.countFor(1, now)
        assertTrue(q.isOver)
    }

    @Test
    fun behindOpenControlsTheTimeCountsAndInTheWindowItEndsWithoutAnAnnouncement() {
        val now = 1_000_000L
        val held = FollowQuiet(5 * 60_000L)
        for (i in 0..400) held.countHeld(now + i * 1_000L)
        assertTrue(held.mayAnnounce)
        assertFalse(held.isDone)
        val away = FollowQuiet(5 * 60_000L)
        for (i in 0..299) away.countAway(now + i * 1_000L)
        assertFalse(away.isDone)
        away.countAway(now + 300_000L)
        assertTrue(away.isDone)
        assertEquals(0L, away.leftMs)
    }

    @Test
    fun anotherTimeCountsAtOnceAndNeverSkipsTheAnnouncement() {
        val q = FollowQuiet(5 * 60_000L)
        q.count(0L)
        var now = q.countFor(200, 0L)
        // Over already by the new time: still the whole announcement, and no countdown below it.
        q.setTime(60_000L)
        assertEquals(15_000L, q.leftMs)
        assertTrue(q.mayAnnounce)
        q.announce("b", now)
        now = q.countFor(5, now)
        q.setTime(60_000L)
        assertEquals("b", q.nextGameId)
        assertEquals(10_000L, q.leftMs)
        // Longer again: what is announced is taken back, and the time that went by counts.
        q.setTime(3 * 60_000L)
        assertNull(q.nextGameId)
        assertFalse(q.mayAnnounce)
        assertEquals(130_000L, q.leftMs)
        now = q.countFor(120, now)
        assertTrue(q.mayAnnounce)
        assertFalse(q.isOver)
    }

    @Test
    fun aRestartBeginsTheWholeTimeAgain() {
        val q = FollowQuiet(5 * 60_000L)
        q.count(0L)
        var now = q.countFor(290, 0L)
        q.announce("b", now)
        q.restart()
        assertNull(q.nextGameId)
        assertFalse(q.mayAnnounce)
        q.count(now)
        now = q.countFor(284, now)
        assertFalse(q.mayAnnounce)
        q.countFor(1, now)
        assertTrue(q.mayAnnounce)
    }

    private fun late(leagueId: String, period: Int?, clockSeconds: Int?) = followLateWindow(
        CardGame(id = "a", leagueId = leagueId, state = CardGameState.LIVE, startMs = 0L, period = period, clockSeconds = clockSeconds)
    )

    @Test
    fun theLastTwoMinutesOfFootballAndHockeyAreLate() {
        for ((league, last) in listOf("football/nfl" to 4, "hockey/nhl" to 3)) {
            assertFalse(late(league, last, 121), league)
            assertTrue(late(league, last, 120), league)
            assertFalse(late(league, last - 1, 30), league)
            assertTrue(late(league, last + 1, 500), league)
            assertTrue(late(league, last + 1, null), league)
            assertFalse(late(league, last, null), league)
            assertFalse(late(league, null, 30), league)
        }
    }

    @Test
    fun theClutchWindowOfBasketballIsLate() {
        assertTrue(late("basketball/nba", 4, 300))
        assertFalse(late("basketball/nba", 4, 301))
        assertFalse(late("basketball/nba", 3, 10))
        assertTrue(late("basketball/nba", 5, null))
        assertTrue(late("basketball/mens-college-basketball", 2, 200))
        assertFalse(late("basketball/nba", 4, null))
        assertFalse(late("basketball/nba", null, null))
    }

    @Test
    fun soccerIsLateFromThe88thMinuteOn() {
        fun at(status: String): Boolean {
            val clock = parseCardClock(status, null, "soccer/eng.1")
            return late("soccer/eng.1", clock?.period, clock?.seconds)
        }
        assertFalse(at("87'"))
        assertTrue(at("88'"))
        assertTrue(at("90'+4'"))
        assertTrue(at("105'"))
        assertFalse(at("45'+3'"))
        assertFalse(at("Halftime"))
        assertFalse(late("soccer/eng.1", null, null))
    }

    @Test
    fun onlyExtraInningsAreLateInBaseball() {
        assertFalse(late("baseball/mlb", 9, null))
        assertTrue(late("baseball/mlb", 10, null))
        assertFalse(late("baseball/college-softball", 7, null))
        assertTrue(late("baseball/college-softball", 8, null))
        assertFalse(late("baseball/mlb", null, null))
    }
}
