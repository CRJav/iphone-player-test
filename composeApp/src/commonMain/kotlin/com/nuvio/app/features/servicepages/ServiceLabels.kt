package com.nuvio.app.features.servicepages

import com.nuvio.app.core.time.isoEpochDay
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.home.MetaPreview

/** One title, however its id is written. */
internal data class ServiceTitleKey(val mediaType: TmdbCollectionMediaType, val id: TitleId)

/** Null for a title without a TMDB or IMDb id. */
internal fun MetaPreview.serviceTitleKey(): ServiceTitleKey? {
    val mediaType = historyMediaType(type) ?: return null
    return ServiceTitleKey(mediaType, TitleId.of(id) ?: return null)
}

/** All a page may say about a title. */
internal data class ServiceLabels(
    /** The place in the page's Top 10 of films or of shows. */
    val rank: Int? = null,
    /** Released today or in the 30 days before. */
    val isNew: Boolean = false,
)

/** The places in the page's Top 10 rows, as far as they have loaded. A show in it with two seasons has its better one. */
internal fun ServicePageState.topTenRanks(): Map<ServiceTitleKey, Int> = buildMap {
    rows.filter { it.row.kind == ServiceRowKind.TOP_FILMS || it.row.kind == ServiceRowKind.TOP_SHOWS }
        .flatMap { (it.state as? ServiceRowState.Ready)?.items.orEmpty() }
        .forEach { item ->
            val key = item.title.serviceTitleKey() ?: return@forEach
            val rank = item.rank ?: return@forEach
            put(key, minOf(rank, get(key) ?: rank))
        }
}

/** [ranks] are the page's [topTenRanks]; [today] is an ISO date. */
internal fun serviceLabels(title: MetaPreview, ranks: Map<ServiceTitleKey, Int>, today: String): ServiceLabels =
    ServiceLabels(
        rank = title.serviceTitleKey()?.let { ranks[it] },
        isNew = title.rawReleaseDate?.let { isNewRelease(it, today) } == true,
    )

private fun isNewRelease(releaseDate: String, today: String): Boolean =
    daysSince(releaseDate, today)?.let { it in 0L..NEW_FOR_DAYS } == true

/**
 * Released lately or within the next days, so TMDB may not know yet which services have it. False without a date.
 * [today] is an ISO date.
 */
internal fun hasJustComeOut(title: MetaPreview, today: String): Boolean =
    title.rawReleaseDate?.let { daysSince(it, today) }?.let { it in -JUST_OUT_AHEAD_DAYS..JUST_OUT_FOR_DAYS } == true

/** Negative for a date after [today], null when one of them isn't a date. */
private fun daysSince(releaseDate: String, today: String): Long? {
    val released = releaseDate.take(ISO_DATE_LENGTH)
    if (!ISO_DATE.matches(released) || !ISO_DATE.matches(today)) return null
    return isoEpochDay(today) - isoEpochDay(released)
}

private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
private const val ISO_DATE_LENGTH = 10
private const val NEW_FOR_DAYS = 30L
private const val JUST_OUT_FOR_DAYS = 60L
private const val JUST_OUT_AHEAD_DAYS = 7L
