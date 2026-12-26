package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.player.PlayerBusy

/* When Follow the action may change the channel by itself, and whose change a reported channel is. */

internal enum class FollowMove {
    NOT_NOW,
    /** Nothing in the way. */
    FREE,
    /** The followed channel stopped with an error: only that is in the way, and moving on is the cure. */
    AFTER_FAILURE
}

/**
 * Asked again right before every switch: the answers of a provider take a moment, and the viewer may have paused or opened
 * a menu. [viewerPaused]: an error doesn't end the viewer's pause. A provider closes a connection nobody reads from, and
 * moving on would start a video the viewer stopped.
 */
internal fun followMoveNow(
    busy: PlayerBusy?,
    channelFailed: Boolean,
    staying: Boolean,
    nowMs: Long,
    blockedUntilMs: Long,
    viewerPaused: Boolean = false
): FollowMove = when {
    staying || nowMs < blockedUntilMs -> FollowMove.NOT_NOW
    busy == null -> FollowMove.FREE
    busy == PlayerBusy.ERROR && channelFailed && !viewerPaused -> FollowMove.AFTER_FAILURE
    else -> FollowMove.NOT_NOW
}

internal enum class ChannelReport {
    /** Follow the action's own channel, or the one it is just leaving. */
    OWN,
    /** The player moved to a backup feed by itself: still the followed game. */
    BACKUP,
    /** The viewer chose another channel. */
    VIEWER
}

/**
 * The channel Follow the action is on. [goTo] before a switch, so the reports it causes are its own; [stayed] when the
 * switch was not made. The player counts the changes the viewer makes ([report]'s `viewerChanges`): that is what tells
 * a zap from the player's own backup feed. Use from one thread.
 */
internal class FollowChannel(key: String, private var viewerChanges: Int) {
    var key: String = key
        private set
    private var leaving: String? = null
    private var viewerChoseAt: Long? = null

    fun goTo(next: String) {
        if (next == key) return
        // Only made when the viewer isn't choosing: a choice of before that didn't work out has no say in it.
        viewerChoseAt = null
        leaving = key
        key = next
    }

    fun stayed() {
        key = leaving ?: return
        leaving = null
    }

    /** The viewer picked another channel a moment ago and it may not play yet: nothing else may take its place. */
    fun viewerIsChoosing(viewerChanges: Int, nowMs: Long): Boolean =
        viewerChanges != this.viewerChanges || viewerChoseAt?.let { nowMs - it < VIEWER_CHANGE_MS } == true

    fun report(reported: String, viewerChanges: Int, nowMs: Long): ChannelReport {
        if (viewerChanges != this.viewerChanges) {
            this.viewerChanges = viewerChanges
            viewerChoseAt = nowMs
        }
        if (reported == key) {
            leaving = null
            return ChannelReport.OWN
        }
        // The choice is counted at the press, the channel reported once its link is there.
        if (viewerChoseAt?.let { nowMs - it < VIEWER_CHANGE_MS } == true) return ChannelReport.VIEWER
        if (reported == leaving) return ChannelReport.OWN
        key = reported
        leaving = null
        return ChannelReport.BACKUP
    }

    companion object {
        const val VIEWER_CHANGE_MS: Long = 20_000L
    }
}
