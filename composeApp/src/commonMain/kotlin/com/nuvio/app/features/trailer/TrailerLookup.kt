package com.nuvio.app.features.trailer

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What YouTube says about one video, for Apple's own player. */
internal data class TrailerLookup(
    /** HLS: plays at once and to its end. */
    val playlist: TrailerPlaybackSource? = null,
    /** Files. YouTube often breaks these off after the first part, so they come only when nothing else is left. */
    val files: TrailerPlaybackSource? = null,
    /** Which of the app's YouTube clients it came from. */
    val client: String? = null,
    /** False: that there is no [playlist] may be the connection's fault, or YouTube's at this moment. */
    val isCertain: Boolean = false,
)

/**
 * Whether [status] of a player answer says something about the video itself. "LOGIN_REQUIRED" doesn't: YouTube also gives
 * that to a client it doesn't trust now.
 */
internal fun isAnswerAboutVideo(status: String?): Boolean = status in setOf("OK", "UNPLAYABLE", "ERROR", "LIVE_STREAM_OFFLINE")

/**
 * A value that is read once and kept for [keepMs]. Only one reads at a time; whoever asks meanwhile gets the same one.
 * [now] is the clock of the day: one that stands still while the phone sleeps would keep the value for too long.
 */
internal class KeptValue<T : Any>(
    private val keepMs: Long,
    /** A value younger than this isn't read again because of a failure: the cause is something else. */
    private val freshMs: Long,
    private val now: () -> Long,
) {
    private class Kept<T>(val value: T, val readAt: Long)

    private val mutex = Mutex()
    private var kept: Kept<T>? = null

    suspend fun get(read: suspend () -> T): T = mutex.withLock {
        kept?.takeIf { now() - it.readAt in 0 until keepMs }?.value ?: readNew(read)
    }

    /** After a failure with [old]: the value read since, or one that is read now. Null when [old] is too fresh to blame. */
    suspend fun replace(old: T, read: suspend () -> T): T? = mutex.withLock {
        val current = kept
        when {
            current == null -> readNew(read)
            current.value !== old -> current.value
            now() - current.readAt in 0 until freshMs -> null
            else -> readNew(read)
        }
    }

    private suspend fun readNew(read: suspend () -> T): T {
        kept = null
        return read().also { kept = Kept(it, now()) }
    }
}
