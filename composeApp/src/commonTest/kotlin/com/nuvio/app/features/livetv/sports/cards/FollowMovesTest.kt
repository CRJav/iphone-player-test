package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.player.PlayerBusy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
}
