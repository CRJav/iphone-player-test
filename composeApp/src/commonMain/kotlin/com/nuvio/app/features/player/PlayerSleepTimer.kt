package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.tracking.TrackingScrobbleAction
import com.nuvio.app.features.watching.domain.isShortPlaceholderDuration
import com.nuvio.app.features.watchprogress.WatchProgressClock
import kotlinx.coroutines.delay

/** The same times as the music player's timer, which is a timer of its own. */
internal val PlayerSleepTimerMinutes = listOf(15, 30, 45, 60, 90)

/**
 * The sleep timer of one open player: it keeps running over another source or the next episode, and is gone with the player.
 * It holds the time at which it ends, not a countdown: a phone that slept in between finds it over.
 */
internal class PlayerSleepTimer {
    /** The time chosen, null when off or [atItemEnd]. */
    var minutes by mutableStateOf<Int?>(null)
        private set
    /** Ends when the film or episode that plays then has ended. */
    var atItemEnd by mutableStateOf(false)
        private set
    /** Whole minutes left, rounded up. */
    var minutesLeft by mutableStateOf<Int?>(null)
        private set
    /** It ended, and nothing has played since. */
    var hasStopped by mutableStateOf(false)
        private set
    /** Another source the app opens by itself after the end stays paused, also when the viewer leaves the app and comes back. */
    var keepsPaused = false
        private set
    private var endsAtMs = 0L
    private var pauseSeen = false

    val isOn: Boolean get() = minutes != null || atItemEnd
    /** Something is left to [check]. */
    val isActive: Boolean get() = isOn || hasStopped
    /** No episode starts by itself, not even before the end of this one. */
    val holdsNextEpisode: Boolean get() = atItemEnd || hasStopped

    fun start(minutes: Int, nowMs: Long) {
        turnOff()
        this.minutes = minutes
        minutesLeft = minutes
        endsAtMs = nowMs + minutes * 60_000L
    }

    fun startUntilItemEnd() {
        turnOff()
        atItemEnd = true
    }

    fun turnOff() {
        minutes = null
        minutesLeft = null
        atItemEnd = false
    }

    /** The viewer started something: that plays as ever. */
    fun viewerChose() {
        keepsPaused = false
    }

    /** True once, when it ends. [offered] is false in a Watch Party, where a pause would stop everyone. */
    fun check(nowMs: Long, isPlaying: Boolean, itemEnded: Boolean, offered: Boolean): Boolean {
        if (!offered) {
            turnOff()
            hasStopped = false
            keepsPaused = false
            return false
        }
        if (hasStopped) {
            // The pause takes a moment to show; what plays after it was started again.
            if (!isPlaying || itemEnded) {
                pauseSeen = true
            } else if (pauseSeen) {
                hasStopped = false
                keepsPaused = false
            }
        }
        val over = if (minutes != null) nowMs >= endsAtMs else atItemEnd && itemEnded
        if (!over) {
            if (minutes != null) minutesLeft = ((endsAtMs - nowMs + 59_999L) / 60_000L).toInt()
            return false
        }
        turnOff()
        hasStopped = true
        keepsPaused = true
        pauseSeen = false
        return true
    }
}

/** For the timer's "End of this film": from then on the next episode does not start by itself, also not one already on its way. */
internal fun PlayerScreenRuntime.sleepAtItemEnd() {
    sleepTimer.startUntilItemEnd()
    if (!nextEpisodeAutoPlayAutomatic) return
    if (nextEpisodeAutoPlayJob?.isActive == true || nextEpisodePreparation != null) nextEpisodeHeld = true
    cancelNextEpisodeAutoPlay()
}

/**
 * Whether it is decided now that the next episode starts by itself: when its card appears, and once more when something, such
 * as the timer, [held] it then and no longer [holds] it.
 */
internal fun decidesNextEpisode(cardDue: Boolean, cardShown: Boolean, held: Boolean, holds: Boolean): Boolean =
    cardDue && (!cardShown || (held && !holds))

/**
 * The viewer asked for the next episode, or picked another, and it is about to open: "End of this film" goes on with that
 * one. Only until it has opened: in the background what tells of the search is not cleared then. A time in minutes never waits.
 */
internal val PlayerScreenRuntime.sleepWaitsForEpisode: Boolean
    get() = sleepTimer.atItemEnd && isNextEpisodeOnItsWay && !nextEpisodeAutoPlayAutomatic && playbackSnapshotKey == activePlaybackKey

/** Reads the player itself on every turn: with the app in the background nothing is drawn, so no effect would start again. */
@Composable
internal fun PlayerScreenRuntime.BindSleepTimer() {
    LaunchedEffect(sleepTimer.isActive) {
        while (sleepTimer.isActive) {
            checkSleepTimer(
                nowMs = WatchProgressClock.nowEpochMs(),
                offered = hasNewDesign && PartyRepository.state.value.party == null,
            )
            delay(500)
        }
    }
}

/** One turn of the timer. When it ends, what is still being prepared doesn't open any more. */
internal fun PlayerScreenRuntime.checkSleepTimer(nowMs: Long, offered: Boolean) {
    if (sleepWaitsForEpisode) return
    val snapshot = playbackSnapshot
    val itemEnded = snapshot.isEnded && playbackSnapshotKey == activePlaybackKey &&
        !isShortPlaceholderDuration(snapshot.durationMs)
    val over = sleepTimer.check(nowMs = nowMs, isPlaying = snapshot.isPlaying, itemEnded = itemEnded, offered = offered)
    if (over) stopForSleep(itemEnded)
}

private fun PlayerScreenRuntime.stopForSleep(itemEnded: Boolean) {
    cancelSourcePreparation()
    cancelNextEpisodeAutoPlay()
    cancelStillWatchingPrompt()
    showNextEpisodeCard = false
    // Straight to the engine: shouldPlay does not know of a play pressed on the lock screen.
    shouldPlay = false
    playerController?.pause()
    playerController?.stayPausedOnReturn()
    when {
        itemEnded -> flushWatchProgress(TrackingScrobbleAction.STOP, completionPercent = 100f)
        knownPositionMs() != null -> flushWatchProgress(TrackingScrobbleAction.PAUSE)
    }
}
