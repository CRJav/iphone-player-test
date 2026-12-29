package com.nuvio.app.features.servicepages

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey

/** The title of the large card on top: the first of the first list row that has loaded. */
internal fun topCardOf(rows: List<ServicePageRow>): MetaPreview? = rows
    .filter { it.row.kind != ServiceRowKind.CONTINUE_WATCHING && it.row.kind != ServiceRowKind.MY_LIST }
    .firstNotNullOfOrNull { it.state as? ServiceRowState.Ready }
    ?.items?.firstOrNull()?.title

/**
 * The titles of a top that shows several: from the first list rows in turn, so that films and shows take turns. Null
 * while the first two of them, usually the Top 10 of films and of shows, are still loading, because the choice stays for
 * the whole visit. Empty when no row has anything.
 */
internal fun topTitlesOf(rows: List<ServicePageRow>, count: Int = TOP_TITLES): List<MetaPreview>? {
    val lists = rows.filter { it.row.kind != ServiceRowKind.CONTINUE_WATCHING && it.row.kind != ServiceRowKind.MY_LIST }
    val known = lists.takeWhile { it.state != ServiceRowState.Loading }
    val titles = known.mapNotNull { it.state as? ServiceRowState.Ready }
        .take(2)
        .map { row -> row.items.map { it.title }.filter { it.banner != null || it.poster != null } }
        .let { it.interleaved() }
        .distinctBy { it.serviceTitleKey() ?: it.stableKey() }
        .take(count)
    return when {
        known.size == lists.size -> titles
        known.size < 2 || titles.isEmpty() -> null
        else -> titles
    }
}

/**
 * The id of the one row with large cards: the first list row that isn't closed. [kept] is the one that had them before
 * and keeps them while it is there. Null when no such row is left.
 */
internal fun largeRowOf(rows: List<ServicePageRow>, kept: String?): String? {
    val open = rows.filter {
        it.row.kind != ServiceRowKind.CONTINUE_WATCHING && it.row.kind != ServiceRowKind.MY_LIST &&
            it.state != ServiceRowState.Hidden
    }.map { it.row.id }
    return kept?.takeIf { it in open } ?: open.firstOrNull()
}

private fun <T> List<List<T>>.interleaved(): List<T> =
    (0 until (maxOfOrNull { it.size } ?: 0)).flatMap { index -> mapNotNull { it.getOrNull(index) } }

/** What becomes of a Play that was pressed on a card, before the title's own page had loaded. */
internal enum class PendingPlay { NONE, WAIT, PRESS, DROP }

/**
 * [canPlay] is the title page's Play button. A show also needs its episodes: without them the button would ask for the
 * show itself. Once everything [isLoading] has arrived and it still can't be played, the wish is dropped, so that
 * nothing starts by surprise later.
 */
internal fun pendingPlay(
    isPending: Boolean,
    canPlay: Boolean,
    isShow: Boolean,
    hasEpisodes: Boolean,
    isLoading: Boolean,
): PendingPlay = when {
    !isPending -> PendingPlay.NONE
    canPlay && (!isShow || hasEpisodes) -> PendingPlay.PRESS
    isLoading -> PendingPlay.WAIT
    else -> PendingPlay.DROP
}

/** Genre, year, length or seasons, rating; what isn't known is left out. */
internal fun serviceInfoLine(genre: String?, releaseInfo: String?, length: String?, certification: String?): String =
    listOf(genre, releaseInfo?.let { YEAR.find(it)?.value }, length, certification)
        .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        .joinToString(" · ")

/** The card a row comes to rest at when it stands at [position] and would still move on by [travel] cards. */
internal fun settledCard(position: Float, travel: Float, lastPosition: Float): Float =
    kotlin.math.round((position + travel).coerceIn(0f, lastPosition))

private const val TOP_TITLES = 5
private val YEAR = Regex("""\d{4}""")
