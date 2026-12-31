package com.nuvio.app.features.trailer

import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** What came of looking for a title's trailer. */
internal data class TrailerFound(
    val source: TrailerPlaybackSource?,
    /** For the report: which of the trailers it is, or why there is none. Fixed words, never a title or an address. */
    val note: String,
    /** The YouTube client that gave it. */
    val client: String? = null,
    /** Its address was asked for before its turn. */
    val ahead: Boolean = false,
    /** Without a [source]: there is nothing to play. False when only an answer is missing. */
    val isCertain: Boolean = false,
)

/**
 * One trailer's way to the screen, step by step, for the Start-Up Report. It adds one line for a trailer that was looked
 * for, when its first picture is there or when it is clear that none comes. Main thread only.
 */
internal class TrailerWatch(
    private val page: String,
    private val now: () -> Long = { LiveTvLoadReport.elapsedMs() },
    private val add: (TrailerRecord) -> Unit = { TrailerReport.log.add(it) },
) {
    private var still = -1L
    private var known = -1L
    private var asked = -1L
    private var answered = -1L
    private var found: TrailerFound? = null
    private var told = false

    /** How long the title has been allowed to play. */
    val stillMs: Long get() = if (still < 0) 0 else now() - still

    /** Asked again and again: only a change counts. */
    fun stands(standing: Boolean) {
        if (standing == (still >= 0)) return
        if (!standing) left()
        still = if (standing) now() else -1L
        known = -1L
        asked = -1L
        told = false
    }

    /** The title's details are there. */
    fun known() {
        if (known < 0) known = now()
    }

    fun asks() {
        asked = now()
        answered = -1L
        found = null
    }

    fun answered(found: TrailerFound) {
        answered = now()
        this.found = found
        if (found.source == null) tell(found.note)
    }

    fun shows() = tell(null)

    fun gaveNoPicture() = tell("no picture came")

    /** The user went on. Only worth a line when they had waited. */
    fun left() {
        if (stillMs >= LONG_WAIT_MS) tell("left before it came")
    }

    private fun tell(reason: String?) {
        if (told || asked < 0 || still < 0) return
        told = true
        val end = now()
        val lookupEnd = if (answered < 0) end else answered
        add(
            TrailerRecord(
                page = page,
                began = still,
                detailsMs = known - still,
                pauseMs = asked - known,
                lookupMs = lookupEnd - asked,
                playerMs = if (found?.source == null) null else end - lookupEnd,
                client = found?.client,
                ahead = found?.ahead == true,
                note = found?.note.takeIf { found?.source != null },
                reason = reason,
            ),
        )
    }

    private companion object {
        const val LONG_WAIT_MS = 3_000L
    }
}

internal class TrailerRecord(
    private val page: String,
    /** In ms on the clock of the report's other lines. */
    private val began: Long,
    private val detailsMs: Long,
    private val pauseMs: Long,
    private val lookupMs: Long,
    /** Null when no player came. */
    private val playerMs: Long?,
    private val client: String?,
    val ahead: Boolean,
    private val note: String?,
    /** Why it didn't play; null: it did. */
    val reason: String?,
) {
    val totalMs: Long get() = detailsMs + pauseMs + lookupMs + (playerMs ?: 0)

    /** Seconds with one decimal throughout: the report takes a "450" for a server's error. */
    fun line(): String {
        fun s(ms: Long) = LiveTvLoadReport.seconds(ms)
        val steps = listOfNotNull(
            "details ${s(detailsMs)}",
            "pause ${s(pauseMs)}",
            "lookup ${s(lookupMs)}",
            playerMs?.let { "player ${s(it)}" },
        ).joinToString()
        val rest = listOfNotNull(note, client?.let { "from $it" }, "looked up ahead".takeIf { ahead })
        return "Trailer: $page, began +${s(began)}s, ${if (reason == null) "first picture" else "none"} after ${s(totalMs)} s ($steps)" +
            rest.joinToString("") { ", $it" } + reason?.let { ": $it" }.orEmpty()
    }
}

/** Keeps the latest trailers and a total of all since the app started. */
internal class TrailerLog {
    private val lock = SynchronizedObject()
    private val latest = ArrayDeque<TrailerRecord>()
    private var all = 0
    private var ahead = 0

    /** How long the ones that played took, the latest [MAX_TIMES]. */
    private val times = ArrayDeque<Long>()
    private var played = 0

    fun add(record: TrailerRecord) {
        synchronized(lock) {
            latest.addLast(record)
            if (latest.size > MAX_LINES) latest.removeFirst()
            all++
            if (record.ahead) ahead++
            if (record.reason == null) {
                played++
                times.addLast(record.totalMs)
                if (times.size > MAX_TIMES) times.removeFirst()
            }
        }
    }

    /** The latest trailers, then [total]. */
    fun lines(): List<String> = synchronized(lock) { latest.map { it.line() } } + listOfNotNull(total())

    /** One line, null when no trailer was looked for. */
    fun total(): String? = synchronized(lock) {
        if (all == 0) {
            null
        } else {
            val sorted = times.sorted()
            val usual = if (sorted.isEmpty()) {
                ""
            } else {
                ", first picture usually after ${LiveTvLoadReport.seconds(sorted[sorted.size / 2])} s " +
                    "(longest ${LiveTvLoadReport.seconds(sorted.last())})"
            }
            "Trailer total: $played of $all played$usual, $ahead looked up ahead"
        }
    }

    private companion object {
        const val MAX_LINES = 20
        const val MAX_TIMES = 100
    }
}

internal object TrailerReport {
    val log = TrailerLog()
}
