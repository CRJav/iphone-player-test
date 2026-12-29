package com.nuvio.app.features.servicepages

import com.nuvio.app.features.home.buildHomeNextUpSeedCandidates
import com.nuvio.app.features.home.cachedNextUpHasAired
import com.nuvio.app.features.home.hasHomeNextUpSeedChangedFromCache
import com.nuvio.app.features.home.runsLeadingTheirSeries
import com.nuvio.app.features.home.shouldTreatAsActiveInProgressForNextUpSuppression
import com.nuvio.app.features.home.withoutLiveRewatchDismissals
import com.nuvio.app.features.tracking.RewatchRunPosition
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.CachedNextUpItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.calculateReleaseAlertState
import com.nuvio.app.features.watchprogress.isSeriesTypeForContinueWatching
import com.nuvio.app.features.watchprogress.nextUpDismissKey
import com.nuvio.app.features.watchprogress.parseReleaseDateToEpochMs

/**
 * The next episodes Home has worked out and saved, with what decides whether they still count. Compared by content: Home
 * saves a new list also when only a title in progress has changed.
 */
internal data class SavedNextUp(
    val items: List<CachedNextUpItem> = emptyList(),
    val dismissedKeys: Set<String> = emptySet(),
    val fromFurthestEpisode: Boolean = true,
    val providerOwnsHistory: Boolean = false,
    /** Only then does a show without a finished episode prove that its saved one is out of date. */
    val historyIsLoaded: Boolean = false,
    val rewatchRuns: List<RewatchRunPosition> = emptyList(),
)

/**
 * The saved next episodes that still count, by the rules Home reads them with, each as an entry that hasn't begun. Those
 * of a show that is among [inProgress] with something newer are left out, and so is every episode that isn't out yet,
 * whatever Home's setting says: the service doesn't have it.
 */
internal fun SavedNextUp.validEntries(
    progress: List<WatchProgressEntry>,
    watched: List<WatchedItem>,
    inProgress: List<WatchProgressEntry>,
    cutoffEpochMs: Long?,
    nowEpochMs: Long,
    isSeed: (WatchProgressEntry, Long) -> Boolean,
    isHidden: (contentId: String) -> Boolean,
): List<WatchProgressEntry> {
    if (items.isEmpty()) return emptyList()
    val candidates = buildHomeNextUpSeedCandidates(
        progressEntries = progress,
        watchedItems = watched,
        providerOwnsCompletedHistory = providerOwnsHistory,
        preferFurthestEpisode = fromFurthestEpisode,
        nowEpochMs = nowEpochMs,
        shouldUseProgressSeed = isSeed,
        isContentHidden = isHidden,
        simklRewatchRuns = rewatchRuns,
    )
    val seeds = candidates.associate { it.content.id to (it.seasonNumber to it.episodeNumber) }
    val finishedAt = candidates.groupBy { it.content.id }.mapValues { (_, same) -> same.maxOf { it.markedAtEpochMs } }
    val dismissed = withoutLiveRewatchDismissals(dismissedKeys, runsLeadingTheirSeries(candidates, rewatchRuns))
    val active = inProgress.filter {
        it.parentMetaType.isSeriesTypeForContinueWatching() &&
            shouldTreatAsActiveInProgressForNextUpSuppression(it, finishedAt[it.parentMetaId])
    }.mapTo(mutableSetOf()) { it.parentMetaId }

    return items.mapNotNull { item ->
        val seed = seeds[item.contentId]
        val isOutdated = if (seed == null) {
            historyIsLoaded
        } else {
            hasHomeNextUpSeedChangedFromCache(seed.first, seed.second, item.seedSeason, item.seedEpisode)
        }
        val releasedAt = parseReleaseDateToEpochMs(item.released)
        when {
            isOutdated || item.contentId in active || isHidden(item.contentId) -> null
            cutoffEpochMs != null && item.lastWatched < cutoffEpochMs -> null
            nextUpDismissKey(item.contentId, item.seedSeason, item.seedEpisode) in dismissed -> null
            !cachedNextUpHasAired(item, nowEpochMs, releasedAt) -> null
            else -> item.toEntry(releasedAt, nowEpochMs)
        }
    }
}

/** Its time is the one Home sorts by: an episode that has just come out counts from its release. */
private fun CachedNextUpItem.toEntry(releasedAt: Long?, nowEpochMs: Long): WatchProgressEntry {
    val hasJustComeOut = calculateReleaseAlertState(
        seedLastUpdatedEpochMs = lastWatched,
        seedSeasonNumber = seedSeason,
        nextSeasonNumber = season,
        releasedIso = released,
        releaseEpochMs = releasedAt,
        nowEpochMs = nowEpochMs,
    ).isReleaseAlert
    return WatchProgressEntry(
        contentType = contentType,
        parentMetaId = contentId,
        parentMetaType = contentType,
        videoId = videoId,
        title = name,
        logo = logo,
        poster = poster,
        background = backdrop,
        seasonNumber = season,
        episodeNumber = episode,
        episodeTitle = episodeTitle,
        episodeThumbnail = episodeThumbnail,
        lastPositionMs = 0L,
        durationMs = 0L,
        lastUpdatedEpochMs = releasedAt?.takeIf { hasJustComeOut } ?: lastWatched,
    )
}
