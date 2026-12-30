package com.nuvio.app.core.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.atomicfu.update
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

/** What may fall into a scroll; [text] is its name in the report. */
internal enum class ScrollEvent(val text: String) {
    PAGE("page drawn anew"),
    ROW_ANSWERED("row answered"),
    ROW_MOVED("row opening or closing"),
    DETAILS("details"),
    TRAILER_STARTED("trailer started"),
    TRAILER_STOPPED("trailer stopped"),
    REQUEST("request"),
    FROM_MEMORY("picture from memory"),
    FROM_DISK("picture from disk"),
    FROM_NETWORK("picture from network"),
    DECODE("decoding");

    val bit: Int get() = 1 shl ordinal
}

/**
 * Measures how evenly the service pages and Home scroll, and what falls into the longest gaps between two frames, for
 * the Start-Up Report. It works only while something scrolls: at other times every [note] returns at once. The lines
 * hold fixed words and numbers, never a title or an address.
 *
 * To take it out: delete this file, ScrollWatch.ios.kt and ScrollWatchTest, and every line that uses ScrollWatch,
 * WatchScrolls, WatchTrailer or watchPictures.
 */
internal object ScrollWatch {
    /** The scroll that is measured now; null while nothing scrolls. Changes only under [lock]. */
    private val current = atomic<Measurement?>(null)

    /** The [ScrollEvent.bit]s since the last frame. */
    private val sinceFrame = atomic(0)
    private val lock = SynchronizedObject()

    private val log = ScrollLog()

    private class Measurement {
        val gaps = ScrollGaps()

        /** Under [lock]: the events come from several threads. */
        val events = ScrollEvents()

        /** One for all frames of the scroll, so that none makes its own. */
        val onFrame: (Long) -> Unit = { nanos -> if (isCurrent) gaps.frame(nanos, sinceFrame.getAndSet(0)) }
        val isCurrent: Boolean get() = current.value === this
    }

    /** How many garbage collections there were since the app started; the platform sets it when it can tell. */
    @Volatile
    var garbageCollections: () -> Long = { 0L }

    val isWatching: Boolean get() = current.value != null

    /** From any thread. [nanos]: how long it took, if that was measured. */
    fun note(event: ScrollEvent, nanos: Long = 0L) {
        if (!isWatching) return
        synchronized(lock) {
            // Asked again: a scroll that is over takes nothing more.
            current.value?.let { measurement ->
                sinceFrame.update { it or event.bit }
                measurement.events.add(event, nanos)
            }
        }
    }

    fun <T> timed(event: ScrollEvent, block: () -> T): T {
        if (!isWatching) return block()
        val start = TimeSource.Monotonic.markNow()
        val result = block()
        note(event, start.elapsedNow().inWholeNanoseconds)
        return result
    }

    /** The worst scrolls, then the totals. */
    fun lines(): List<String> = log.lines()

    fun totals(): List<String> = log.totals()

    /** The page has come to the screen. Gives how many times it has since the app started. */
    fun beginVisit(page: String): Int = log.beginVisit(page)

    /** Runs until it is cancelled. Both lambdas may read state. */
    suspend fun watch(page: String, visit: Int, moving: () -> ScrollKind?, place: () -> Long) {
        coroutineScope {
            val kinds = snapshotFlow(moving).stateIn(this)
            while (true) {
                val kind = kinds.first { it != null } ?: continue
                measure(page, visit, kind, kinds, place)
                // Another page has taken over: this one goes on with its next scroll.
                if (isWatching) kinds.first { it != kind }
            }
        }
    }

    /** The latest scroll is the one that counts: a page left in the middle of one can't keep the next from being watched. */
    private suspend fun measure(
        page: String,
        visit: Int,
        kind: ScrollKind,
        kinds: StateFlow<ScrollKind?>,
        place: () -> Long,
    ) {
        val own = Measurement()
        val from = place()
        val started = LiveTvLoadReport.elapsedMs()
        val collections = garbageCollections()
        synchronized(lock) {
            sinceFrame.value = 0
            current.value = own
        }
        try {
            // A finger that takes hold again at once goes on with the same scroll.
            var still = 0
            while (still < STILL_FRAMES && own.isCurrent) {
                withFrameNanos(own.onFrame)
                still = when (kinds.value) {
                    kind -> 0
                    null -> still + 1
                    // Something else scrolls now: that is the next one.
                    else -> STILL_FRAMES
                }
            }
        } finally {
            // Also when the page or the app is left in the middle of it.
            synchronized(lock) { if (own.isCurrent) current.value = null }
            if (own.gaps.frames > 0) {
                log.add(
                    ScrollRecord(
                        page = page,
                        direction = kind.direction(from, place()),
                        visit = visit,
                        gaps = own.gaps,
                        events = own.events,
                        collections = garbageCollections() - collections,
                        started = started,
                    ),
                )
            }
        }
    }

    private const val STILL_FRAMES = 3
}

internal enum class ScrollKind {
    /** The page's own list. */
    LIST,

    /** Something in it that scrolls sideways. */
    ROW;

    /** [from] and [to] are places of the list, see [place]. */
    fun direction(from: Long, to: Long): String = when {
        this == ROW -> "sideways"
        to > from -> "down"
        to < from -> "up"
        else -> "up and down"
    }
}

/** The gaps between the frames of one scroll. Nothing is allocated by [frame]. */
internal class ScrollGaps {
    /** How many gaps there were of each length in whole ms; the last place takes all longer ones. */
    private val byMillis = IntArray(101)
    private var last = 0L

    /** What came before the last frame: that frame draws it, so its cost is in the gap after it. */
    private var before = 0
    var frames = 0
        private set
    var nanos = 0L
        private set
    var worst = 0L
        private set

    /** The [ScrollEvent.bit]s of the worst gap and of the one before it. */
    var worstEvents = 0
        private set
    var over12 = 0
        private set
    var over25 = 0
        private set
    var over50 = 0
        private set

    /** The gap that is as long as or longer than half of them. */
    val usualMillis: Int
        get() {
            var seen = 0
            return byMillis.indices.first { millis ->
                seen += byMillis[millis]
                seen * 2 >= frames
            }
        }

    /** A frame begins at [now], in ns. [events]: what came since the one before. */
    fun frame(now: Long, events: Int) {
        val gap = now - last
        val isFirst = last == 0L
        last = now
        val drawn = before
        before = events
        // After seconds without a frame the app was away.
        if (isFirst || gap < 0 || gap > 5_000 * NANOS) return
        frames++
        nanos += gap
        byMillis[gap.toMillis().coerceAtMost(byMillis.lastIndex.toLong()).toInt()]++
        if (gap > 12 * NANOS) over12++
        if (gap > 25 * NANOS) over25++
        if (gap > 50 * NANOS) over50++
        if (gap > worst) {
            worst = gap
            worstEvents = events or drawn
        }
    }
}

/** How often each [ScrollEvent] came during one scroll, and how long those took that are measured. */
internal class ScrollEvents {
    private val counts = IntArray(ScrollEvent.entries.size)
    private val nanos = LongArray(ScrollEvent.entries.size)
    private val longest = LongArray(ScrollEvent.entries.size)

    fun add(event: ScrollEvent, took: Long = 0L) {
        val i = event.ordinal
        counts[i]++
        nanos[i] += took
        if (took > longest[i]) longest[i] = took
    }

    fun texts(): List<String> = ScrollEvent.entries.filter { counts[it.ordinal] > 0 }.map { event ->
        val i = event.ordinal
        val time = if (nanos[i] > 0) " in ${nanos[i].toMillis()} ms (longest ${longest[i].toMillis()})" else ""
        "${event.text} ${counts[i]}$time"
    }
}

/** One scroll, when it is over. */
internal class ScrollRecord(
    val page: String,
    private val direction: String,
    val visit: Int,
    val gaps: ScrollGaps,
    private val events: ScrollEvents,
    private val collections: Long,
    /** When it began, in ms on the clock of the report's other lines. */
    private val started: Long,
) {
    fun line(): String {
        val inWorst = ScrollEvent.entries.filter { (gaps.worstEvents and it.bit) != 0 }
            .joinToString { it.text }.ifEmpty { "nothing noted" }
        val during = events.texts() + listOfNotNull("garbage collections $collections".takeIf { collections > 0 })
        return "Scroll: $page $direction, began +${LiveTvLoadReport.seconds(started)}s, ${seconds(gaps.nanos)} s, ${gaps.frames} frames, usual ${gaps.usualMillis} ms, " +
            "worst ${gaps.worst.toMillis()} ms ($inWorst), " +
            "over 12/25/50 ms: ${gaps.over12}/${gaps.over25}/${gaps.over50}, visit $visit, " +
            "during it: ${during.joinToString().ifEmpty { "nothing noted" }}"
    }
}

/** Keeps the worst scrolls since the app started and a total of each page. */
internal class ScrollLog {
    private val lock = SynchronizedObject()
    private val visits = mutableMapOf<String, Int>()
    private val worst = mutableListOf<ScrollRecord>()
    private val totals = mutableMapOf<String, Total>()

    fun beginVisit(page: String): Int = synchronized(lock) {
        val visit = (visits[page] ?: 0) + 1
        visits[page] = visit
        visit
    }

    fun add(scroll: ScrollRecord) {
        synchronized(lock) {
            totals.getOrPut(scroll.page) { Total(scroll.page) }.add(scroll)
            worst.add(scroll)
            worst.sortByDescending { it.gaps.worst }
            if (worst.size > MAX_SCROLLS) worst.removeAt(worst.lastIndex)
        }
    }

    /** The scrolls with the longest gaps, the worst first, then [totals]. */
    fun lines(): List<String> = synchronized(lock) { worst.map { it.line() } } + totals()

    /** One line for each page, the one with the longest gap first. */
    fun totals(): List<String> = synchronized(lock) { totals.values.sortedByDescending { it.worst }.map { it.line() } }

    private class Total(private val page: String) {
        private var scrolls = 0
        private var nanos = 0L
        private val over = IntArray(3)
        private val overAtFirst = IntArray(3)
        var worst = 0L
            private set

        fun add(scroll: ScrollRecord) {
            val gaps = scroll.gaps
            scrolls++
            nanos += gaps.nanos
            worst = maxOf(worst, gaps.worst)
            count(over, gaps)
            if (scroll.visit == 1) count(overAtFirst, gaps)
        }

        private fun count(into: IntArray, gaps: ScrollGaps) {
            into[0] += gaps.over12
            into[1] += gaps.over25
            into[2] += gaps.over50
        }

        fun line(): String =
            "Scroll total: $page, $scrolls ${if (scrolls == 1) "scroll" else "scrolls"}, ${seconds(nanos)} s, " +
                "over 12/25/50 ms: ${over.joinToString("/")} (first visit ${overAtFirst.joinToString("/")}), " +
                "worst ${worst.toMillis()} ms"
    }

    private companion object {
        const val MAX_SCROLLS = 20
    }
}

/**
 * Watches the scrolls of [page] with [ScrollWatch]: those of its [list] and, while that stands, whatever else
 * [isMovingSideways] tells of. Call it where the page itself is composed: every time it runs counts as the page being
 * drawn anew. It reads no scroll state there, so a scroll composes nothing.
 */
@Composable
@NonRestartableComposable
internal fun WatchScrolls(page: String, list: ScrollableState, isMovingSideways: () -> Boolean = { false }) {
    ScrollWatch.note(ScrollEvent.PAGE)
    FollowScrolls(page, list, isMovingSideways)
}

@Composable
private fun FollowScrolls(page: String, list: ScrollableState, isMovingSideways: () -> Boolean) {
    val latestIsMovingSideways by rememberUpdatedState(isMovingSideways)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(page, list, lifecycle) {
        val visit = ScrollWatch.beginVisit(page)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            ScrollWatch.watch(
                page = page,
                visit = visit,
                moving = {
                    when {
                        list.isScrollInProgress -> ScrollKind.LIST
                        latestIsMovingSideways() -> ScrollKind.ROW
                        else -> null
                    }
                },
                place = list::place,
            )
        }
    }
}

/** Notes when a trailer's player comes and goes. [isPlaying] is read only here: the caller isn't composed anew by it. */
@Composable
internal fun WatchTrailer(isPlaying: () -> Boolean) {
    val plays = isPlaying()
    DisposableEffect(plays) {
        if (plays) ScrollWatch.note(ScrollEvent.TRAILER_STARTED)
        onDispose { if (plays) ScrollWatch.note(ScrollEvent.TRAILER_STOPPED) }
    }
}

/** How far down the list is, only for comparing: the first item on the screen, then how much of it has gone. */
private fun ScrollableState.place(): Long = when (this) {
    is LazyListState -> placeOf(firstVisibleItemIndex, firstVisibleItemScrollOffset)
    is LazyGridState -> placeOf(firstVisibleItemIndex, firstVisibleItemScrollOffset)
    else -> 0L
}

private fun placeOf(item: Int, offset: Int): Long = (item.toLong() shl 32) + offset

private const val NANOS = 1_000_000L

private fun Long.toMillis(): Long = (this + NANOS / 2) / NANOS

/** With one decimal. */
private fun seconds(nanos: Long): String {
    val tenths = (nanos + 50 * NANOS) / (100 * NANOS)
    return "${tenths / 10}.${tenths % 10}"
}
