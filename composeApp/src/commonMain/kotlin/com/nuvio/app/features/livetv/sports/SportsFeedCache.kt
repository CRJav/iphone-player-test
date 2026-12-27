package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.model.LiveTvClock
import kotlinx.atomicfu.atomic

/** Drops unused expired feed responses during cache activity, without evicting fresh ones. */
internal class SportsFeedCache(private val clock: () -> Long = LiveTvClock::nowMs) {
    private class Kept(val at: Long, val retainMs: Long, val value: Any)
    private val kept = SyncMap<String, Kept>()
    private val sweptAt = atomic(Long.MIN_VALUE)

    internal val size: Int get() = kept.size

    /**
     * [maxAgeMs] controls reuse on this request. [retainMs] must cover the longest reuse window
     * for this key: a live-game request may use a shorter window than a later schedule request.
     * Loading stays outside map operations, so an unrelated response never waits for its I/O.
     */
    suspend fun <T : Any> getOrLoad(key: String, maxAgeMs: Long, retainMs: Long = maxAgeMs, load: suspend () -> T): T =
        getAged(key, maxAgeMs, retainMs, load).value

    /** An answer and when it came. */
    class Aged<T : Any>(val value: T, val at: Long)

    /** [getOrLoad], for who has to know how old a kept answer is. */
    suspend fun <T : Any> getAged(key: String, maxAgeMs: Long, retainMs: Long = maxAgeMs, load: suspend () -> T): Aged<T> {
        val now = clock()
        sweep(now)
        val k = kept[key]
        @Suppress("UNCHECKED_CAST")
        if (k != null && now - k.at < maxAgeMs) return Aged(k.value as T, k.at)
        val value = load()
        val at = clock()
        kept[key] = Kept(at, maxOf(maxAgeMs, retainMs), value)
        return Aged(value, at)
    }

    private fun sweep(now: Long) {
        val previous = sweptAt.value
        if (previous != Long.MIN_VALUE && now >= previous && now - previous < 60_000L) return
        if (!sweptAt.compareAndSet(previous, now)) return
        kept.snapshot().forEach { (key, entry) ->
            if (now - entry.at >= entry.retainMs) {
                // A concurrent load may already have replaced the expired snapshot entry.
                kept.remove(key, entry)
            }
        }
    }
}
