package com.nuvio.app.features.livetv.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import com.nuvio.app.features.livetv.model.LiveTvClock
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * How many player screens are open right now (Live TV channels, catch-up, movies and episodes
 * all use the same player). Heavy background work, like finding channels for Sports games,
 * waits while one is open so the video stays smooth.
 */
object VideoPlaying {
    private val liveTuneUntil = MutableStateFlow<TimeMark?>(null)

    /** Covers provider lookup and player setup, even before the player screen is mounted. */
    internal fun protectLiveTune() {
        liveTuneUntil.value = TimeSource.Monotonic.markNow() + 1_500.milliseconds
    }

    /** A single bounded wait at a safe boundary between optional update stages. */
    internal suspend fun awaitLiveTune() {
        val remainingMs = liveTuneUntil.value?.elapsedNow()?.inWholeMilliseconds ?: return
        if (remainingMs < 0) delay(-remainingMs)
    }

    private val _open = MutableStateFlow(0)
    val open: StateFlow<Int> = _open.asStateFlow()

    private val _movieOpen = MutableStateFlow(false)
    val movieOpen: StateFlow<Boolean> = _movieOpen.asStateFlow()

    /** [isLive]: for Score Delay, see [live]; [closed] is told the same. Without it a video counts as live. */
    fun opened(isLive: Boolean = true) {
        if (isLive) live.opened()
        _open.update { it + 1 }
    }

    fun closed(isLive: Boolean = true) {
        if (isLive) live.closed(LiveTvClock.nowMs())
        _open.update { (it - 1).coerceAtLeast(0) }
    }

    /** Only the live ones of the open players. */
    internal val live = LiveVideo()

    /** A movie or episode (not a Live TV channel or recording) is open in the player (set from the app's navigation). */
    fun setMovieOpen(open: Boolean) { _movieOpen.value = open }

    /** Waits until no movie or episode is open. */
    suspend fun awaitNoMovie() { _movieOpen.first { !it } }
}

/** The open live players, and when the last one or the small window over one closed. Forgotten when the app ends. */
internal class LiveVideo {
    private val open = MutableStateFlow(0)
    private val lastClosed = LastClosed()

    fun opened() = open.update { it + 1 }

    fun closed(now: Long) {
        // First, so that nobody can see it closed without knowing when.
        lastClosed.note(now)
        open.update { (it - 1).coerceAtLeast(0) }
    }

    fun windowClosed(now: Long) = lastClosed.note(now)

    /** [inWindow]: the small window shows live video. */
    fun openOrClosedWithin(ms: Long, now: Long, inWindow: Boolean): Boolean =
        open.value > 0 || inWindow || lastClosed.within(ms, now)
}

/** By the phone's clock, so that the time an app sleeps in the background counts. */
internal class LastClosed {
    @Volatile
    private var at: Long? = null

    fun note(now: Long) {
        at = now
    }

    /** Closed no more than [ms] ago. Never closed: false. */
    fun within(ms: Long, now: Long): Boolean {
        val closed = at ?: return false
        // The clock was set back, so nobody knows how long ago it was: as if it closed just now.
        if (now < closed) at = now
        return now - closed <= ms
    }
}
