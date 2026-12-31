package com.nuvio.app.features.trailer

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/** [ahead]: it was asked for before the trailer's turn, see [TrailerAddresses.lookAhead]. */
internal data class TrailerAddress(val lookup: TrailerLookup, val ahead: Boolean = false)

/**
 * The trailers' addresses that were looked up lately, by the video's page. One lookup per video: whoever asks while it is
 * under way or kept gets the same one, and it ends when nobody waits for it any more. An address belongs to the network
 * it was found in: YouTube ties it to the IP address, see also [pathIs]. [now] is the clock of the day, in ms.
 */
internal class TrailerAddresses(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val network: () -> TrailerNetwork?,
    private val lookUp: suspend (videoUrl: String) -> TrailerLookup,
) {
    private class Entry(val network: TrailerNetwork?, val ahead: Boolean, val answer: Deferred<TrailerLookup>) {
        var waiting = 0

        /** These come with the answer, once it is kept. */
        var lookup: TrailerLookup? = null
        var from = 0L
        var until = 0L
    }

    private val lock = SynchronizedObject()
    private val entries = linkedMapOf<String, Entry>()
    private val slots = Semaphore(MAX_AHEAD)
    private var path: String? = null

    suspend fun find(videoUrl: String, ahead: Boolean = false): TrailerAddress {
        val entry = synchronized(lock) {
            val entry = usable(videoUrl) ?: begin(videoUrl, ahead)
            entry.waiting++
            entry
        }
        try {
            val lookup = entry.answer.await()
            val kept = synchronized(lock) {
                keep(videoUrl, entry, lookup)
                // Without what was dropped since.
                entry.lookup ?: lookup
            }
            return TrailerAddress(kept, entry.ahead)
        } finally {
            synchronized(lock) {
                entry.waiting--
                // Also when the answer came while the last one left: nobody has kept it.
                if (entry.waiting == 0 && entry.lookup == null) {
                    entry.answer.cancel()
                    if (entries[videoUrl] === entry) entries.remove(videoUrl)
                }
            }
        }
    }

    /**
     * Looks up [videoUrls] in their order, at most [MAX_AHEAD] at once. Cancelled, it begins nothing more; what is under
     * way ends with [running]. [may] is asked again before each.
     */
    suspend fun lookAhead(videoUrls: List<String>, running: CoroutineScope, may: () -> Boolean) {
        for (videoUrl in videoUrls) {
            if (synchronized(lock) { usable(videoUrl) != null }) continue
            slots.acquire()
            if (!may()) {
                slots.release()
                return
            }
            // Not in the coroutine itself: one that is cancelled before it begins never comes to its end.
            running.launch { find(videoUrl, ahead = true) }.invokeOnCompletion { slots.release() }
        }
    }

    /** Whether there is something to play for [videoUrl] without asking anyone. Starts nothing. */
    fun isKnown(videoUrl: String): Boolean = synchronized(lock) {
        val lookup = usable(videoUrl)?.lookup
        lookup?.playlist != null || lookup?.files != null
    }

    /**
     * [address] could not be played. A playlist is looked up anew the next time. Files are not offered again while the
     * answer is kept: a new lookup would only bring the same ones under another address. When that isn't [isCertain], the
     * answer without them isn't either.
     */
    fun drop(address: String, isCertain: Boolean = true) {
        synchronized(lock) {
            val videoUrl = entries.entries.firstOrNull { it.value.lookup?.playlist?.videoUrl == address }?.key
            if (videoUrl != null) entries.remove(videoUrl)
            entries.values.forEach { entry ->
                val lookup = entry.lookup
                if (lookup?.files?.videoUrl == address) {
                    entry.lookup = lookup.copy(files = null, isCertain = lookup.isCertain && isCertain)
                }
            }
        }
    }

    /**
     * [path] stands for the phone's way to the internet. Another one means another IP address, also where [network] stays
     * equal: from one Wi-Fi to the next, or with a VPN. Everything is forgotten then; who waits still gets their answer.
     */
    fun pathIs(path: String) {
        synchronized(lock) {
            if (path != this.path) entries.clear()
            this.path = path
        }
    }

    private fun usable(videoUrl: String): Entry? = entries[videoUrl]?.takeIf {
        it.network == network() && (it.lookup == null || now() in it.from until it.until)
    }

    private fun begin(videoUrl: String, ahead: Boolean): Entry {
        val answer = scope.async(start = CoroutineStart.LAZY) {
            try {
                lookUp(videoUrl)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                TrailerLookup()
            }
        }
        entries.remove(videoUrl)
        while (entries.size >= MAX_KEPT) {
            val oldest = entries.entries.firstOrNull { it.value.waiting == 0 }?.key ?: break
            entries.remove(oldest)
        }
        return Entry(network(), ahead, answer).also { entries[videoUrl] = it }
    }

    private fun keep(videoUrl: String, entry: Entry, lookup: TrailerLookup) {
        if (entries[videoUrl] !== entry || entry.lookup != null) return
        val time = now()
        val until = lookup.keepUntil(time)
        if (until <= time) {
            entries.remove(videoUrl)
        } else {
            entry.lookup = lookup
            entry.from = time
            entry.until = until
        }
    }

    internal companion object {
        const val MAX_AHEAD = 2
        const val MAX_KEPT = 60
    }
}

/**
 * YouTube's addresses live for six hours. An hour is enough for a visit, and leaves one that begins to play then its time.
 * What isn't certain is kept only for a moment, so that not every stop at a card asks YouTube again.
 */
internal fun TrailerLookup.keepUntil(now: Long): Long {
    val keepMs = if (playlist == null && !isCertain) ADDRESS_UNSURE_MS else ADDRESS_KEEP_MS
    val end = (playlist ?: files)?.videoUrl?.let(::addressEnd) ?: return now + keepMs
    return minOf(now + keepMs, end - ADDRESS_REST_MS)
}

/** When YouTube's [address] stops working, in ms; it says so itself, as ".../expire/1798743385/..." or "expire=...". */
internal fun addressEnd(address: String): Long? =
    EXPIRE.find(address)?.groupValues?.get(1)?.toLongOrNull()?.times(1_000)

private val EXPIRE = Regex("[/?&]expire[/=](\\d{9,11})(?!\\d)")
internal const val ADDRESS_KEEP_MS = 60 * 60_000L
internal const val ADDRESS_UNSURE_MS = 2 * 60_000L // was 0

/** Longer than a trailer runs. */
internal const val ADDRESS_REST_MS = 15 * 60_000L
