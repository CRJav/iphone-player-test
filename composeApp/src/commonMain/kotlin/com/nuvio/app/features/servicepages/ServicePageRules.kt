package com.nuvio.app.features.servicepages

import com.nuvio.app.features.home.MetaPreview

/** The title of the large card on top: the first of the first list row that has loaded. */
internal fun topCardOf(rows: List<ServicePageRow>): MetaPreview? = rows
    .filter { it.row.kind != ServiceRowKind.CONTINUE_WATCHING && it.row.kind != ServiceRowKind.MY_LIST }
    .firstNotNullOfOrNull { it.state as? ServiceRowState.Ready }
    ?.items?.firstOrNull()?.title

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

private val YEAR = Regex("""\d{4}""")
