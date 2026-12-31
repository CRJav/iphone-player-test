package com.nuvio.app.features.details

import com.nuvio.app.features.tmdb.TmdbMetadataService
import com.nuvio.app.features.trailer.TrailerTitle
import com.nuvio.app.features.trailer.yearOf

internal fun selectHeroTrailer(trailers: List<MetaTrailer>): MetaTrailer? = heroTrailersInOrder(trailers).firstOrNull()

/** The best one first. */
internal fun heroTrailersInOrder(trailers: List<MetaTrailer>): List<MetaTrailer> =
    trailers
        .asSequence()
        .filter { it.url != null || it.isPlayableYouTubeTrailerCandidate() }
        .distinctBy { it.key }
        .sortedWith(
            compareBy<MetaTrailer>(
                { it.fromTmdb },
                { it.url != null },
                { it.heroTrailerPriority() },
                { it.publishedAt.orEmpty() },
                { it.size ?: 0 },
                { it.name },
            ).reversed(),
        )
        .toList()

internal fun MetaTrailer.youtubePlaybackUrl(): String =
    key.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        ?: "https://www.youtube.com/watch?v=$key"

/**
 * Whom to search for on YouTube. Null for what isn't known to be a published film or show: the names in someone's own
 * library stay on the phone.
 */
internal fun MetaDetails.trailerTitle(originalName: (tmdbId: String, type: String) -> String? = TmdbMetadataService::cachedOriginalTitle): TrailerTitle? {
    val tmdbId = id.takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.substringBefore(':')
    if (tmdbId == null && !id.startsWith("tt") || type != "movie" && type != "series" || name.isBlank()) return null
    return TrailerTitle(name = name, originalName = tmdbId?.let { originalName(it, type) }, year = yearOf(releaseInfo))
}

private fun MetaTrailer.isPlayableYouTubeTrailerCandidate(): Boolean =
    key.isNotBlank() && site.equals("YouTube", ignoreCase = true)

private fun MetaTrailer.heroTrailerPriority(): Int {
    val isSeriesTrailer = seasonNumber != null
    val isTrailerType = type.equals("Trailer", ignoreCase = true)
    return when {
        !isSeriesTrailer && isTrailerType && official -> 70
        !isSeriesTrailer && isTrailerType -> 60
        !isSeriesTrailer && official -> 50
        !isSeriesTrailer -> 40
        isTrailerType && official -> 30
        isTrailerType -> 20
        official -> 10
        else -> 0
    }
}
