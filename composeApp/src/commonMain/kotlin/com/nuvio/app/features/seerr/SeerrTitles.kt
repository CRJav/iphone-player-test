package com.nuvio.app.features.seerr

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class SeerrKey(val profileId: Int, val tmdbId: Int, val isSeries: Boolean)

internal data class SeerrTitleState(
    val title: SeerrStatus? = null,
    val askedAtMs: Long = 0L,
    val checking: Boolean = false,
    val unreachable: Boolean = false,
    val refused: Boolean = false,
    /** Seerr didn't accept the session when this title was asked about or requested. */
    val signedOut: Boolean = false,
)

/**
 * The kept answers, and the one place that sends requests. A title that is being asked about or requested is busy for
 * every page that shows it, so a second press does nothing wherever it comes from.
 */
internal class SeerrTitles(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val ask: suspend (SeerrKey) -> SeerrReply,
    private val send: suspend (SeerrKey, SeerrSend) -> SeerrSent,
) {
    private val lock = SynchronizedObject()
    /** The titles being asked about or requested, with the generation that started it. */
    private val busy = mutableMapOf<SeerrKey, Int>()
    private var generation = 0
    private val _states = MutableStateFlow<Map<SeerrKey, SeerrTitleState>>(emptyMap())
    val states: StateFlow<Map<SeerrKey, SeerrTitleState>> = _states.asStateFlow()

    /** Another profile or another session: what was kept, and what is still on its way, no longer counts. */
    fun clear() = synchronized(lock) {
        generation++
        _states.value = emptyMap()
    }

    /** A page opens: asks only when no answer from the last 10 minutes is kept. */
    fun open(key: SeerrKey) {
        val kept = _states.value[key]
        if (kept?.title != null && seerrAnswerIsFresh(kept.askedAtMs, nowMs())) return
        refresh(key)
    }

    /** Asks now, and sends nothing. Goes on when the page closes, so its answer is kept for the next one. */
    fun refresh(key: SeerrKey) {
        val started = claim(key) ?: return
        update(key, started) { SeerrTitleState(checking = true) }
        scope.launch {
            try {
                apply(key, started, ask(key))
            } finally {
                release(key, started)
            }
        }
    }

    /** One question of a running download. False when it failed; the last known state then stays on screen. */
    suspend fun poll(key: SeerrKey): Boolean {
        val started = claim(key) ?: return true
        try {
            val reply = ask(key)
            if (reply !is SeerrReply.Failed) apply(key, started, reply)
            return reply !is SeerrReply.Failed
        } finally {
            release(key, started)
        }
    }

    /**
     * Asks afresh and sends only what that answer allows. Cancelling it (the page closes) stops it up to the moment of
     * sending; from there on it runs to its end, so the outcome is known.
     */
    suspend fun request(key: SeerrKey, rest: Boolean) {
        val started = claim(key) ?: return
        update(key, started) { it.copy(checking = true, unreachable = false, refused = false) }
        try {
            val reply = ask(key)
            apply(key, started, reply)
            val title = (reply as? SeerrReply.Known)?.title ?: return
            val sending = seerrMaySend(title, key.isSeries, rest) ?: return
            currentCoroutineContext().ensureActive()
            if (synchronized(lock) { generation } != started) return
            withContext(NonCancellable) {
                when (send(key, sending)) {
                    SeerrSent.SENT, SeerrSent.ALREADY ->
                        update(key, started) { it.copy(title = title.afterSending(sending)) }
                    SeerrSent.REFUSED -> update(key, started) { it.copy(refused = true) }
                    SeerrSent.UNKNOWN -> update(key, started) { it.copy(title = null, unreachable = true) }
                    SeerrSent.SIGNED_OUT -> sessionRefused(key, started)
                }
            }
        } finally {
            release(key, started)
        }
    }

    private fun apply(key: SeerrKey, started: Int, reply: SeerrReply) = when (reply) {
        is SeerrReply.Known ->
            update(key, started) { it.copy(title = reply.title, askedAtMs = nowMs(), unreachable = false) }
        SeerrReply.Failed -> update(key, started) { it.copy(title = null, unreachable = true) }
        SeerrReply.SignedOut -> sessionRefused(key, started)
    }

    /** Only [key] keeps a word of it, for the page it happened on; every other answer went with the session. */
    private fun sessionRefused(key: SeerrKey, started: Int) = synchronized(lock) {
        if (started == generation) {
            generation++
            _states.value = mapOf(key to SeerrTitleState(signedOut = true))
        }
    }

    /** The generation it starts in, or null when the title is busy. What an earlier generation left behind holds nothing up. */
    private fun claim(key: SeerrKey): Int? = synchronized(lock) {
        if (busy[key] == generation) {
            null
        } else {
            busy[key] = generation
            generation
        }
    }

    private fun release(key: SeerrKey, started: Int) {
        // In this order, so the next one to claim the title doesn't have its "checking" taken away.
        update(key, started) { it.copy(checking = false) }
        synchronized(lock) { if (busy[key] == started) busy.remove(key) }
    }

    private fun update(key: SeerrKey, started: Int, change: (SeerrTitleState) -> SeerrTitleState) = synchronized(lock) {
        if (started == generation) {
            _states.value = _states.value + (key to change(_states.value[key] ?: SeerrTitleState()))
        }
    }
}
