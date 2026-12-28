package com.nuvio.app.features.livetv.ondemand

import com.nuvio.app.features.watching.domain.isSeriesLikeWatchingContentType
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.math.abs

/**
 * Continue Watching: one card per title, even when it was watched both from your provider (On
 * Demand, or its download, saved under an On Demand id) and from your addons (saved under the
 * title's own id). Each way keeps its own place, so the same movie showed twice; only the one
 * watched last is shown, and removing that card removes the others with it.
 *
 * Titles are compared by name without the year, so two different films can look like one: a different year, or
 * for films a very different length, keeps both.
 */
object VodContinueTwins {
    /**
     * The ids hidden behind the card with [parentMetaId], exactly those that [collapse] takes out for it. From
     * [places], the same list as there, of the phone profile that is active: nothing is remembered, so no other
     * profile's titles can be among them.
     */
    fun twinsOf(parentMetaId: String, places: List<WatchProgressEntry>): List<String> {
        val sorted = places.sortedByDescending { it.lastUpdatedEpochMs }
        return hiddenBehind(sorted).filterValues { it == parentMetaId }.keys.map { sorted[it].parentMetaId }.distinct()
    }

    /** [entries] with each On Demand title's older copies taken out (newest first). */
    fun collapse(entries: List<WatchProgressEntry>): List<WatchProgressEntry> {
        if (entries.none { isOnDemand(it.parentMetaId) }) return entries
        val sorted = entries.sortedByDescending { it.lastUpdatedEpochMs }
        val hidden = hiddenBehind(sorted)
        return if (hidden.isEmpty()) sorted else sorted.filterIndexed { i, _ -> i !in hidden }
    }

    /**
     * The places in [sorted], newest first, that don't show, each with the id of the card it is hidden behind. A
     * title is only compared with those that show, because of three the middle one can be like both others while
     * these differ. And it is hidden only when an On Demand title is like both it and the card, one of them or a
     * third: two films from add-ons never hide each other.
     */
    private fun hiddenBehind(sorted: List<WatchProgressEntry>): Map<Int, String> {
        val hidden = linkedMapOf<Int, String>()
        sorted.indices.groupBy { nameKey(sorted[it]) }.forEach { (name, sameName) ->
            if (name == null) return@forEach
            // All episodes of one show stay or go together; the newest speaks for them.
            val titles = sameName.groupBy { sorted[it].parentMetaId }.values
            val onDemand = titles.map { sorted[it.first()] }.filter { isOnDemand(it.parentMetaId) }
            if (onDemand.isEmpty()) return@forEach
            val shown = mutableListOf<WatchProgressEntry>()
            titles.forEach { places ->
                val title = sorted[places.first()]
                val card = shown.firstOrNull { card ->
                    !areDifferent(card, title) && onDemand.any { !areDifferent(it, card) && !areDifferent(it, title) }
                }
                if (card == null) shown += title else places.forEach { hidden[it] = card.parentMetaId }
            }
        }
        return hidden
    }

    /** Of two places with the same name: whether the years or, for films, the lengths prove two titles. */
    private fun areDifferent(a: WatchProgressEntry, b: WatchProgressEntry): Boolean {
        val yearA = yearOf(a)
        val yearB = yearOf(b)
        if (yearA != null && yearB != null && yearA != yearB) return true
        if (a.parentMetaType.isSeriesLikeWatchingContentType()) return false
        return a.durationMs > 0L && b.durationMs > 0L && abs(a.durationMs - b.durationMs) > SAME_LENGTH_MS
    }

    /** From the title as it was saved; [nameKey] and the cleaned title have it cut off. */
    private fun yearOf(e: WatchProgressEntry): String? =
        (YEAR_IN_BRACKETS.findAll(e.title).lastOrNull() ?: YEAR_AT_END.find(e.title))?.groupValues?.get(1)

    private fun isOnDemand(id: String) = id.startsWith(OnDemandPlayback.PROVIDER_ID + ":")

    private fun nameKey(e: WatchProgressEntry): String? {
        val name = VodTitles.displayTitle(e.title).lowercase()
            .replace(TRAILING_YEAR, "")
            .filter { it.isLetterOrDigit() }
        if (name.isEmpty()) return null
        return (if (e.parentMetaType.isSeriesLikeWatchingContentType()) "s|" else "m|") + name
    }

    private const val SAME_LENGTH_MS = 10 * 60_000L
    private val YEAR_IN_BRACKETS = Regex("""[(\[]((?:19|20)\d{2})[)\]]""")
    private val YEAR_AT_END = Regex("""(?:^|\D)((?:19|20)\d{2})\s*$""")
    private val TRAILING_YEAR = Regex("""[\s(\[]*(19|20)\d{2}[)\]]?\s*$""")
}
