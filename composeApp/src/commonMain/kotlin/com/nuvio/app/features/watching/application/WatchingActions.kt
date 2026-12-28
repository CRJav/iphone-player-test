package com.nuvio.app.features.watching.application

import com.nuvio.app.core.media.isEpisodicType
import com.nuvio.app.features.accounthistory.AccountHistory
import com.nuvio.app.features.accounthistory.HistoryKey
import com.nuvio.app.features.accounthistory.HistoryTap
import com.nuvio.app.features.accounthistory.PlaybackMarks
import com.nuvio.app.features.accounthistory.WatchedNow
import com.nuvio.app.features.accounthistory.marksToDelete
import com.nuvio.app.features.accounthistory.placesOfTitles
import com.nuvio.app.features.accounthistory.placesToDelete
import com.nuvio.app.features.accounthistory.staysOnPhone
import com.nuvio.app.features.accounthistory.withKnownImdbId
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watched.episodePlaybackId
import com.nuvio.app.features.watched.releasedMainSeasonEpisodes
import com.nuvio.app.features.watched.toEpisodeWatchedItem
import com.nuvio.app.features.watched.toSeriesWatchedItem
import com.nuvio.app.features.watched.toWatchedItem
import com.nuvio.app.features.cloud.CloudLibraryContentType
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watching.domain.isReleasedBy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object WatchingActions {
    private val actionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val playbackMarks = PlaybackMarks()

    suspend fun togglePosterWatched(preview: MetaPreview) {
        // The tap counts from here, however long the details take.
        val tap = AccountHistory.tap()
        if (!preview.type.isEpisodicType()) {
            val item = preview.toWatchedItem(markedAtEpochMs = 0L)
            AccountHistory.delete(
                tap = tap,
                keys = {
                    if (WatchedRepository.isWatched(item.id, item.type)) marksToDelete(listOf(item)) else emptyList()
                },
            ) {
                WatchedRepository.toggleWatched(item)
            }
            return
        }

        val isCurrentlyWatched = WatchedRepository.isWatched(
            id = preview.id,
            type = preview.type,
        ) || WatchedRepository.isFullyWatchedSeries(id = preview.id, type = preview.type)
        val meta = MetaDetailsRepository.fetch(type = preview.type, id = preview.id)
        if (meta == null) {
            if (isCurrentlyWatched) {
                val item = preview.toWatchedItem(markedAtEpochMs = 0L)
                AccountHistory.delete(tap = tap, keys = { marksToDelete(listOf(item)) }) {
                    WatchedRepository.unmarkWatched(item)
                    WatchedRepository.updateFullyWatchedSeries(
                        id = preview.id,
                        type = preview.type,
                        isFullyWatched = false,
                    )
                }
            }
            return
        }

        val todayIsoDate = CurrentDateProvider.todayIsoDate()
        val releasedMainEpisodes = meta.releasedMainSeasonEpisodes(todayIsoDate)
        if (releasedMainEpisodes.isEmpty()) {
            if (isCurrentlyWatched) {
                val item = meta.toSeriesWatchedItem()
                AccountHistory.delete(tap = tap, keys = { marksToDelete(listOf(item)) }) {
                    WatchedRepository.unmarkWatched(item)
                    WatchedRepository.updateFullyWatchedSeries(
                        id = meta.id,
                        type = meta.type,
                        isFullyWatched = false,
                    )
                }
            }
            return
        }
        val seriesItems = buildList {
            add(meta.toSeriesWatchedItem())
            addAll(releasedMainEpisodes.map(meta::toEpisodeWatchedItem))
        }

        val playbackIds = releasedMainEpisodes.map(meta::episodePlaybackId)
        AccountHistory.delete(
            tap = tap,
            keys = { toggleKeys(it, seriesItems, isCurrentlyWatched, playbackIds, meta.id) },
        ) {
            if (isCurrentlyWatched) {
                WatchedRepository.unmarkWatched(seriesItems)
                WatchProgressRepository.clearProgress(videoIds = playbackIds, parentMetaId = meta.id)
                WatchedRepository.updateFullyWatchedSeries(
                    id = meta.id,
                    type = meta.type,
                    isFullyWatched = false,
                )
            } else {
                WatchedRepository.markWatched(seriesItems)
                WatchedRepository.updateFullyWatchedSeries(
                    id = meta.id,
                    type = meta.type,
                    isFullyWatched = true,
                )
                WatchProgressRepository.clearProgress(videoIds = playbackIds, parentMetaId = meta.id)
            }
        }
    }

    fun toggleEpisodeWatched(
        meta: MetaDetails,
        episode: MetaVideo,
        isCurrentlyWatched: Boolean,
    ) {
        toggleEpisodesWatched(
            meta = meta,
            episodes = listOf(episode),
            areCurrentlyWatched = isCurrentlyWatched,
        )
    }

    fun togglePreviousEpisodesWatched(
        meta: MetaDetails,
        episodes: Collection<MetaVideo>,
        areCurrentlyWatched: Boolean,
    ) {
        toggleEpisodesWatched(
            meta = meta,
            episodes = episodes,
            areCurrentlyWatched = areCurrentlyWatched,
        )
    }

    fun toggleSeasonWatched(
        meta: MetaDetails,
        episodes: Collection<MetaVideo>,
        areCurrentlyWatched: Boolean,
    ) {
        toggleEpisodesWatched(
            meta = meta,
            episodes = episodes,
            areCurrentlyWatched = areCurrentlyWatched,
        )
    }

    /** For the series page: with the account's sync on it never makes a mark, or opening a page would write. */
    fun reconcileSeriesWatchedState(
        meta: MetaDetails,
        todayIsoDate: String = CurrentDateProvider.todayIsoDate(),
    ) {
        reconcileAfter(now = null, meta = meta, todayIsoDate = todayIsoDate)
    }

    private fun reconcileAfter(
        now: WatchedNow?,
        meta: MetaDetails,
        todayIsoDate: String = CurrentDateProvider.todayIsoDate(),
    ) {
        if (!meta.type.isEpisodicType()) return

        WatchedRepository.reconcileSeriesWatchedState(
            meta = meta,
            todayIsoDate = todayIsoDate,
            now = now,
            isEpisodeCompleted = { episode ->
                WatchProgressRepository.progressForVideo(
                    videoId = meta.episodePlaybackId(episode),
                    parentMetaId = meta.id,
                    seasonNumber = episode.season,
                    episodeNumber = episode.episode,
                )?.isCompleted == true
            },
        )
    }

    fun onProgressEntryUpdated(entry: WatchProgressEntry, syncRemote: Boolean = true) {
        if (!entry.isCompleted) return

        val profileId = ProfileRepository.activeProfileId
        val isSyncOn = AccountHistory.isOn(profileId)
        val watchedItem = WatchedItem(
            id = entry.parentMetaId,
            type = entry.parentMetaType,
            name = entry.title,
            poster = entry.poster,
            season = entry.seasonNumber,
            episode = entry.episodeNumber,
            // Without it the mark would look like one the account should have, and leave the phone.
            videoId = entry.videoId.takeIf { isSyncOn && entry.staysOnPhone() },
            markedAtEpochMs = entry.lastUpdatedEpochMs,
        )
        val now = if (isSyncOn) {
            // The account may know the episode under the title's IMDb id.
            val sent = entry.withKnownImdbId(WatchProgressRepository.entriesOfProfile(profileId))
            playbackMarks.marked(
                phoneProfileId = profileId,
                item = watchedItem,
                playback = entry,
                isNew = !watchedItem.isMarked() && !watchedItem.copy(id = sent.parentMetaId).isMarked(),
                isFinal = syncRemote,
            )
        } else {
            null
        }
        WatchedRepository.markWatchedFromPlaybackCompletion(watchedItem, playback = entry, syncRemote = syncRemote)

        if (!syncRemote || !entry.isEpisode) return
        actionScope.launch {
            val meta = runCatching {
                MetaDetailsRepository.fetch(
                    type = entry.parentMetaType,
                    id = entry.parentMetaId,
                )
            }.getOrNull() ?: return@launch

            reconcileAfter(now = now, meta = meta)
        }
    }

    fun markContinueWatchingWatched(item: ContinueWatchingItem) {
        if (!item.canMarkWatched()) return
        val watchedItem = item.toWatchedItem()
        AccountHistory.delete(
            tap = AccountHistory.tap(),
            keys = { toggleKeys(it, listOf(watchedItem), false, listOf(item.videoId), item.parentMetaId) },
        ) {
            val now = watchedNow(listOf(watchedItem))
            WatchedRepository.markWatched(watchedItem)
            WatchProgressRepository.clearProgress(
                videoId = item.videoId,
                parentMetaId = item.parentMetaId,
            )
            if (item.parentMetaType.isEpisodicType()) {
                actionScope.launch {
                    MetaDetailsRepository.fetch(type = item.parentMetaType, id = item.parentMetaId)
                        ?.let { meta -> reconcileAfter(now = now, meta = meta) }
                }
            }
        }
    }

    /** The viewer's tap on "remove" in Continue Watching: every place of these titles goes. */
    fun removeFromContinueWatching(contentIds: Collection<String>) {
        AccountHistory.delete(
            tap = AccountHistory.tap(),
            keys = { tap ->
                placesOfTitles(
                    contentIds = contentIds.map(String::trim),
                    known = WatchProgressRepository.entriesOfProfile(tap.phoneProfileId),
                )
            },
        ) {
            contentIds.forEach { WatchProgressRepository.removeProgress(contentId = it) }
        }
    }

    private fun toggleEpisodesWatched(
        meta: MetaDetails,
        episodes: Collection<MetaVideo>,
        areCurrentlyWatched: Boolean,
    ) {
        if (episodes.isEmpty()) return
        val watchedItems = episodes.map(meta::toEpisodeWatchedItem)
        val playbackIds = episodes.map(meta::episodePlaybackId)
        AccountHistory.delete(
            tap = AccountHistory.tap(),
            keys = { toggleKeys(it, watchedItems, areCurrentlyWatched, playbackIds, meta.id) },
        ) {
            val now = if (areCurrentlyWatched) null else watchedNow(watchedItems)
            if (areCurrentlyWatched) {
                WatchedRepository.unmarkWatched(watchedItems)
            } else {
                WatchedRepository.markWatched(watchedItems)
            }
            WatchProgressRepository.clearProgress(videoIds = playbackIds, parentMetaId = meta.id)
            reconcileAfter(now = now, meta = meta)
        }
    }

    /**
     * What a toggle of [items] deletes in the account: their marks when it [unmarks] them, and their
     * places both ways, as on the phone.
     */
    private fun toggleKeys(
        tap: HistoryTap,
        items: Collection<WatchedItem>,
        unmarks: Boolean,
        playbackIds: Collection<String>,
        parentMetaId: String,
    ): List<HistoryKey> {
        val known = WatchProgressRepository.entriesOfProfile(tap.phoneProfileId)
        val marks = if (unmarks) marksToDelete(items) else emptyList()
        return marks + placesToDelete(items, playbackIds, parentMetaId, known)
    }

    /** What a tap is about to mark for the first time. To be asked before it does; null while the sync is off. */
    private fun watchedNow(items: Collection<WatchedItem>): WatchedNow? {
        val profileId = ProfileRepository.activeProfileId
        if (!AccountHistory.isOn(profileId)) return null
        return WatchedNow(profileId, marked = items.filterNot { it.isMarked() })
    }

    private fun WatchedItem.isMarked(): Boolean = WatchedRepository.isWatched(id, type, season, episode)
}

/** Cloud files have no catalog entry to track, and unreleased episodes cannot be watched yet. */
internal fun ContinueWatchingItem.canMarkWatched(
    todayIsoDate: String = CurrentDateProvider.todayIsoDate(),
): Boolean =
    !parentMetaType.equals(CloudLibraryContentType, ignoreCase = true) &&
        (!isNextUp || isReleasedBy(todayIsoDate, released))

/** Same shape as the details screen builds, so tracker sync takes the same path. */
internal fun ContinueWatchingItem.toWatchedItem(markedAtEpochMs: Long = 0L): WatchedItem =
    WatchedItem(
        id = parentMetaId,
        type = parentMetaType,
        name = episodeTitle?.takeIf { it.isNotBlank() } ?: title,
        poster = episodeThumbnail ?: background ?: poster,
        season = seasonNumber,
        episode = episodeNumber,
        videoId = videoId,
        markedAtEpochMs = markedAtEpochMs,
    )
