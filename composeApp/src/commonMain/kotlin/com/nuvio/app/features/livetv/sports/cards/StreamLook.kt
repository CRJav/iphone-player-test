package com.nuvio.app.features.livetv.sports.cards

import kotlinx.coroutines.delay

/**
 * One look at the providers for one start or switch: each is asked at most once, and no more than [asksLeft] requests are
 * made in all. [playing]: the provider the player holds a stream of now; null when it holds none, also after its channel
 * failed. [own]: this phone's other streams. [ask] answers how many streams are allowed and how many are on.
 */
internal class StreamLook<P : Any>(
    private val playing: P?,
    private val own: Map<P, Int>,
    private var asksLeft: Int,
    private val countable: (P) -> Boolean,
    private val ask: suspend (P) -> Pair<Int?, Int?>
) {
    private val known = HashMap<P, Pair<Int?, Int?>>()

    suspend fun decide(wanted: P): StreamDecision {
        val count = known[wanted] ?: read(wanted).also { known[wanted] = it }
        return decideBy(wanted, count.first, count.second)
    }

    private fun decideBy(wanted: P, max: Int?, active: Int?): StreamDecision {
        val mine = (own[wanted] ?: 0) + if (playing == wanted) 1 else 0
        val playingName = when (playing) {
            null -> null
            wanted -> WANTED
            else -> OTHER
        }
        return StreamGuard.decide(WANTED, playingName, mapOf(WANTED to ProviderStreams(max, active, mine)))
    }

    /** Whether [provider] told its count when it was asked. */
    fun isCounted(provider: P): Boolean = known[provider]?.let { (max, active) -> max != null && max > 0 && active != null } == true

    /** Of a [provider] that was asked and is full: whether one stream less would make room. That one may be this phone's own old stream. */
    fun isFullByOne(provider: P): Boolean {
        val (max, active) = known[provider] ?: return false
        if (max == null || active == null || active < 1) return false
        return decideBy(provider, max, active - 1).verdict != StreamVerdict.BLOCKED
    }

    /** How many streams [provider] allows, once it was asked; null: it doesn't say. */
    fun allowed(provider: P): Int? = known[provider]?.first

    private suspend fun read(wanted: P): Pair<Int?, Int?> {
        if (!countable(wanted) || asksLeft <= 0) return Pair(null, null)
        asksLeft--
        return ask(wanted)
    }

    private companion object {
        const val WANTED = "wanted"
        const val OTHER = "other"
    }
}

/**
 * The providers the player left a moment ago. A provider goes on counting a closed stream for some seconds, and the
 * answer is kept a few more, so "full" there may be this phone's own old stream. That is no reason to assume room: the
 * caller doesn't switch, says nothing yet, and looks once more at [lookAgainAt]. Use from one thread.
 */
internal class JustClosed<P : Any> {
    private val leftAt = HashMap<P, Long>()

    fun left(provider: P, nowMs: Long) {
        leftAt.values.removeAll { nowMs - it >= LAG_MS }
        leftAt[provider] = nowMs
    }

    /** When to look again at a provider that says it is full; null: the count is not ours. */
    fun lookAgainAt(provider: P, nowMs: Long): Long? =
        leftAt[provider]?.takeIf { nowMs - it < LAG_MS }?.let { it + LAG_MS }

    fun clear() = leftAt.clear()

    companion object {
        const val LAG_MS: Long = 30_000L
    }
}

/**
 * Looks again at providers that said they are full and that this phone has just left, about every [LOOK_AGAIN_MS] until
 * the time in [until] (see [JustClosed.lookAgainAt]), when the count can be trusted: one last look then. The first answer
 * [look] gives, or null when none has room by then. Once [stillWanted] says no it ends within [WANTED_CHECK_MS], without
 * another look.
 */
internal suspend fun <P : Any, R : Any> lookAgainForRoom(
    until: Map<P, Long>,
    now: () -> Long,
    stillWanted: () -> Boolean,
    look: suspend (P) -> R?
): R? {
    val waiting = LinkedHashMap(until)
    while (waiting.isNotEmpty()) {
        val nextLook = minOf(now() + LOOK_AGAIN_MS, waiting.values.max())
        while (true) {
            if (!stillWanted()) return null
            val rest = nextLook - now()
            if (rest <= 0) break
            delay(minOf(rest, WANTED_CHECK_MS))
        }
        val lookedAt = now()
        for (provider in waiting.keys) {
            val answer = look(provider)
            if (!stillWanted()) return null
            if (answer != null) return answer
        }
        waiting.values.removeAll { it <= lookedAt }
    }
    return null
}

private const val LOOK_AGAIN_MS = 5_000L
private const val WANTED_CHECK_MS = 500L
