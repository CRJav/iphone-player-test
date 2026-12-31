package com.nuvio.app.features.servicepages

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey

/**
 * The title of the large card on top: the second one of the popular row, because that row stands right below and shows
 * its first one large as well. When it has nothing or is [closed], number one of the first Top 10. Null while a row that
 * comes first is still loading, so that the choice doesn't depend on which answer is faster. A Top 10 without a certain
 * title counts as one with nothing.
 */
internal fun topCardOf(rows: List<ServicePageRow>, closed: Set<String> = emptySet()): MetaPreview? {
    val row = topCardRows(rows).firstOrNull {
        (it.state as? ServiceRowState.Ready)?.items?.isNotEmpty() == true || it.isAwaited(closed)
    } ?: return null
    val items = (row.state as? ServiceRowState.Ready)?.items ?: return null
    return (items.getOrNull(if (row.row.kind == ServiceRowKind.POPULAR) 1 else 0) ?: items.firstOrNull())?.title
}

/** Whether [topCardOf] may still give a title. */
internal fun mayGetTopCard(rows: List<ServicePageRow>, closed: Set<String>): Boolean =
    topCardRows(rows).any { it.isAwaited(closed) }

/** The popular row, then the Top 10 rows in their order. */
private fun topCardRows(rows: List<ServicePageRow>): List<ServicePageRow> =
    rows.filter { it.row.kind == ServiceRowKind.POPULAR } +
        rows.filter { it.row.kind == ServiceRowKind.TOP_FILMS || it.row.kind == ServiceRowKind.TOP_SHOWS }

/** A closed row that is asked for again may have nothing once more. */
private fun ServicePageRow.isAwaited(closed: Set<String>): Boolean =
    state == ServiceRowState.Loading && row.id !in closed

/**
 * The titles of a top that shows several: from the first list rows in turn, so that films and shows take turns. Null
 * while the first two of them, usually the Top 10 of films and of shows, are still loading, because the choice stays for
 * the whole visit. Empty when no row has anything, also while all are [closed] and asked for again.
 */
internal fun topTitlesOf(
    rows: List<ServicePageRow>,
    closed: Set<String> = emptySet(),
    count: Int = TOP_TITLES,
): List<MetaPreview>? {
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
        lists.all { it.row.id in closed } -> emptyList()
        known.size < 2 || titles.isEmpty() -> null
        else -> titles
    }
}

/**
 * The id of the one row with large cards: the first list row that isn't closed. [kept] is the one that had them before
 * and keeps them while it is there. Null when no such row is left. [closed]: see [closedRows].
 */
internal fun largeRowOf(rows: List<ServicePageRow>, kept: String?, closed: Set<String> = emptySet()): String? {
    val open = rows.filter {
        it.row.kind != ServiceRowKind.CONTINUE_WATCHING && it.row.kind != ServiceRowKind.MY_LIST &&
            it.state != ServiceRowState.Hidden && it.row.id !in closed
    }.map { it.row.id }
    return kept?.takeIf { it in open } ?: open.firstOrNull()
}

/** The titles a genre row doesn't begin with: those the popular row and the genre rows above it show now. */
internal fun titlesAbove(rows: List<ServicePageRow>, rowId: String): Set<ServiceTitleKey> =
    rows.takeWhile { it.row.id != rowId }
        .filter { it.row.kind == ServiceRowKind.POPULAR || it.row.kind == ServiceRowKind.GENRE }
        .flatMap { (it.state as? ServiceRowState.Ready)?.items.orEmpty() }
        .mapNotNullTo(mutableSetOf<ServiceTitleKey>()) { it.title.serviceTitleKey() }

/** The same titles, but those [above] come last. Otherwise the order stays, and a title without a key isn't moved. */
internal fun shownLast(items: List<ServiceRowItem>, above: Set<ServiceTitleKey>): List<ServiceRowItem> {
    val (shown, others) = items.partition { item -> item.title.serviceTitleKey()?.let { it in above } == true }
    return others + shown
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
