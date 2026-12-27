package com.nuvio.app.features.livetv.sports.clips

import com.nuvio.app.features.player.WindowKind

/** A clip that isn't playing after this long is skipped. */
internal const val CLIP_START_LIMIT_MS = 12_000L

/** A clip that stands still this long in the middle, without an error, is skipped. */
internal const val CLIP_STALL_LIMIT_MS = 20_000L

/** This many clips in a row that don't play end the run: the cause is not the clip. */
internal const val CLIP_FAILURES_MAX = 3

internal enum class ClipEnd { DONE, NOT_PLAYING }

/** Where the playlist is. [load] is another number for every clip put into the player. */
internal data class ClipRun(
    val total: Int,
    val index: Int = 0,
    val load: Int = 0,
    val failures: Int = 0,
    /** A clip has played, so the end of the list is its end and not a failure. */
    val played: Boolean = false,
    val end: ClipEnd? = if (total > 0) null else ClipEnd.DONE,
) {
    val hasPrevious: Boolean get() = index > 0

    /** The clip played to its end. Only this starts the count of failures again, not a clip that broke off. */
    fun ended(): ClipRun = copy(failures = 0, played = true).advance()

    fun failed(): ClipRun {
        val count = failures + 1
        return if (count >= CLIP_FAILURES_MAX) copy(failures = count, end = ClipEnd.NOT_PLAYING) else copy(failures = count).advance()
    }

    /** The viewer goes on; [shown]: the clip was playing. */
    fun next(shown: Boolean): ClipRun = (if (shown) copy(failures = 0, played = true) else this).advance()

    fun previous(): ClipRun = if (!hasPrevious || end != null) this else copy(index = index - 1, load = load + 1)

    /** The viewer picks a clip of the list; [shown] as in [next]. */
    fun goTo(target: Int, shown: Boolean): ClipRun = when {
        end != null || target !in 0 until total -> this
        shown -> copy(failures = 0, played = true, index = target, load = load + 1)
        else -> copy(index = target, load = load + 1)
    }

    private fun advance(): ClipRun = when {
        end != null -> this
        index + 1 < total -> copy(index = index + 1, load = load + 1)
        played || failures == 0 -> copy(end = ClipEnd.DONE)
        else -> copy(end = ClipEnd.NOT_PLAYING)
    }
}

/** What happens to the list while the app is away. */
internal enum class ClipMove { STAY, ENDED, FAILED, NEXT, PREVIOUS }

/**
 * [press]: the window's skip button, true for forward. [held]: the viewer has paused, or a call has the sound; then only
 * a press goes on to another clip.
 */
internal fun clipMove(signal: ClipSignal, press: Boolean?, held: Boolean): ClipMove = when {
    press != null -> if (press) ClipMove.NEXT else ClipMove.PREVIOUS
    held -> ClipMove.STAY
    else -> when (signal) {
        ClipSignal.NONE -> ClipMove.STAY
        ClipSignal.ENDED -> ClipMove.ENDED
        ClipSignal.FAILED -> ClipMove.FAILED
    }
}

/** The list after [move]; [shown] as in [ClipRun.next]. */
internal fun ClipRun.after(move: ClipMove, shown: Boolean): ClipRun = when (move) {
    ClipMove.STAY -> this
    ClipMove.ENDED -> ended()
    ClipMove.FAILED -> failed()
    ClipMove.NEXT -> next(shown)
    ClipMove.PREVIOUS -> previous()
}

/** Whether the small window is the page's own: its player says so when the window opens, and it stays so until it closes. */
internal fun ownsWindow(kind: WindowKind, before: Boolean, playerSays: Boolean): Boolean =
    kind != WindowKind.NONE && (before || playerSays)

/** Someone else's window in the app: no clip plays beside it. On the return the page's own is there for a moment too. */
internal fun isOtherWindow(kind: WindowKind, own: Boolean): Boolean = kind == WindowKind.IN_APP && !own

/** What the player says about itself, a few times a second. */
internal class ClipState(
    val opening: Boolean,
    val playing: Boolean,
    val ended: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    /** It waits for data. Off when it is only paused. */
    val loading: Boolean,
)

internal enum class ClipSignal { NONE, ENDED, FAILED }

/**
 * Watches one clip in the player. The same player goes on from clip to clip, so right after a change
 * it still tells about the clip [before]; nothing counts until the new one is seen. The start limit
 * and the one for standing still run only while the page is in front and not paused.
 */
internal class ClipWatch(private val before: ClipState?) {
    private var seen = before == null
    private var waitedMs = 0L
    private var stalledMs = 0L
    private var lastPositionMs = -1L

    /** The clip has played. */
    var shown = false
        private set

    /** [sinceMs]: time since the last call; [counting]: the clip should be playing. */
    fun onState(now: ClipState, sinceMs: Long, counting: Boolean): ClipSignal {
        if (!seen && before != null) {
            seen = now.opening || now.positionMs < before.positionMs || now.durationMs != before.durationMs
        }
        if (seen && !now.opening) {
            if (now.playing) shown = true
            if (now.ended) return ClipSignal.ENDED
        }
        val moved = now.positionMs != lastPositionMs
        lastPositionMs = now.positionMs
        if (moved) stalledMs = 0L
        if (!counting) return ClipSignal.NONE
        // A long gap is the app having slept, not the clip having failed.
        val step = sinceMs.coerceIn(0L, 1_000L)
        if (shown) {
            // Neither loading nor playing: paused from outside the page (headphones, a call).
            if (!moved && (now.loading || now.playing)) stalledMs += step
            return if (stalledMs >= CLIP_STALL_LIMIT_MS) ClipSignal.FAILED else ClipSignal.NONE
        }
        waitedMs += step
        return if (waitedMs >= CLIP_START_LIMIT_MS) ClipSignal.FAILED else ClipSignal.NONE
    }

    /** The player reported an error; one that still belongs to the clip before is left alone. */
    fun onError(): ClipSignal = if (seen) ClipSignal.FAILED else ClipSignal.NONE
}
