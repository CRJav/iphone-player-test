package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.filterEntriesForContinueWatchingWindow
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.toMetaPreview
import com.nuvio.app.features.simkl.simklLibraryStatusDefinition
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tracking.TrackingListStatus
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.continueWatchingEntries
import com.nuvio.app.features.watchprogress.shouldUseAsCompletedSeedForContinueWatching

/** The active profile's history at one moment, with the limits Home's Continue Watching has. */
internal class ServiceHistory(
    val progress: List<WatchProgressEntry> = emptyList(),
    val watched: List<WatchedItem> = emptyList(),
    private val saved: List<LibraryItem> = emptyList(),
    private val hiddenIds: Set<String> = emptySet(),
    /** Titles last watched before this don't show in Continue Watching. */
    private val cutoffEpochMs: Long? = null,
    private val isDropped: (contentId: String) -> Boolean = { false },
    private val nextUp: SavedNextUp = SavedNextUp(),
    private val nowEpochMs: Long = 0L,
    /** Whether a finished episode decides which one is next. */
    private val isNextUpSeed: (WatchProgressEntry, Long) -> Boolean = { entry, _ ->
        entry.shouldUseAsCompletedSeedForContinueWatching()
    },
) {
    /** The newest saved films and shows that can have a TMDB id, one per title, without completed and dropped ones. */
    val savedTitles: List<SavedTitle> by lazy {
        saved.filterNot { it.isCompletedOrDropped }
            .sortedByDescending { it.savedAtEpochMs }
            .mapNotNull { item ->
                SavedTitle(
                    id = item.tmdbId?.takeIf { it > 0 }?.let { TitleId.Tmdb(it) }
                        ?: TitleId.of(item.id)
                        ?: item.imdbId?.let { TitleId.of(it) }
                        ?: return@mapNotNull null,
                    mediaType = historyMediaType(item.type) ?: return@mapNotNull null,
                    title = item.toMetaPreview(),
                )
            }
            .distinctBy { it.mediaType to it.id }
            .take(MAX_SAVED_TITLES)
    }

    /** Compared by content: the library publishes a new list also when no title came or went. */
    fun hasSameSavedTitlesAs(other: ServiceHistory): Boolean =
        saved === other.saved || savedTitles == other.savedTitles

    /** What was watched. Compared by identity: the repositories publish a new list for every change. */
    fun isSameAs(other: ServiceHistory): Boolean =
        progress === other.progress && watched === other.watched && hiddenIds == other.hiddenIds

    /** The same for Continue Watching, which also shows the next episodes Home has saved. */
    fun hasSameContinueWatchingAs(other: ServiceHistory): Boolean = isSameAs(other) && nextUp == other.nextUp

    /**
     * For what arrives while the page is open: which titles and episodes there are, their order, and their names and
     * pictures, which can come later. While something plays, a new list with another position comes every few seconds.
     */
    fun showsSameContinueWatchingAs(other: ServiceHistory): Boolean =
        hasSameContinueWatchingAs(other) || continueWatchingKeys == other.continueWatchingKeys

    /** The same for what was watched. */
    fun hasSameWatchedTitlesAs(other: ServiceHistory): Boolean = isSameAs(other) || watchedKeys == other.watchedKeys

    fun hasWatched(mediaType: TmdbCollectionMediaType, id: TitleId): Boolean =
        watchedKeys.any { it.first == mediaType && it.second == id }

    private val continueWatchingKeys by lazy {
        continueWatching.map {
            listOf(it.parentMetaId, it.videoId, it.title, it.poster, it.background, it.logo, it.episodeTitle, it.episodeThumbnail)
        }
    }
    private val watchedKeys by lazy {
        watchedTitles().map { Triple(it.mediaType, it.id, it.name.takeIf { _ -> it.id == null }) }
    }

    /**
     * What Home counts as in progress and the next episodes it has saved: newest first, one per title, only films and
     * shows that can have a TMDB id. A next episode has position 0. It never counts as watched, so it isn't in [progress].
     */
    val continueWatching: List<WatchProgressEntry> by lazy {
        val isHidden = { contentId: String -> contentId in hiddenIds || isDropped(contentId) }
        val inProgress = filterEntriesForContinueWatchingWindow(progress.filterNot { isHidden(it.parentMetaId) }, cutoffEpochMs)
            .continueWatchingEntries(limit = Int.MAX_VALUE)
        val next = nextUp.validEntries(
            progress = progress,
            watched = watched,
            inProgress = inProgress,
            cutoffEpochMs = cutoffEpochMs,
            nowEpochMs = nowEpochMs,
            isSeed = isNextUpSeed,
            isHidden = isHidden,
        )
        (inProgress + next)
            .sortedByDescending { it.lastUpdatedEpochMs }
            .filter { historyMediaType(it.parentMetaType) != null && TitleId.of(it.parentMetaId) != null }
            .distinctBy { historyMediaType(it.parentMetaType) to TitleId.of(it.parentMetaId) }
    }

    /**
     * Every film and show with a finished film or episode, newest first, one per title. The name can be the episode's or
     * an id, so it is good for comparing but not for showing.
     */
    fun watchedTitles(): List<WatchedTitle> {
        val marked = watched.mapNotNull { item ->
            WatchedTitle(
                id = TitleId.of(item.id),
                mediaType = historyMediaType(item.type) ?: return@mapNotNull null,
                name = item.name,
                year = item.releaseInfo?.let { YEAR.find(it) }?.value,
                lastAt = item.markedAtEpochMs,
            )
        }
        val finished = progress.filter { it.isEffectivelyCompleted }.mapNotNull { entry ->
            WatchedTitle(
                id = TitleId.of(entry.parentMetaId),
                mediaType = historyMediaType(entry.parentMetaType) ?: return@mapNotNull null,
                name = entry.title,
                year = null,
                lastAt = entry.lastUpdatedEpochMs,
            )
        }
        return (marked + finished)
            .sortedByDescending { it.lastAt }
            .distinctBy { Triple(it.mediaType, it.id, it.name.takeIf { _ -> it.id == null }) }
    }
}

/** Simkl's titles have no status of their own: there it is the list they are in. */
private val LibraryItem.isCompletedOrDropped: Boolean
    get() = status in COMPLETED_OR_DROPPED ||
        listKeys.any { simklLibraryStatusDefinition(it)?.trackingStatus in COMPLETED_OR_DROPPED }

internal data class WatchedTitle(
    val id: TitleId?,
    val mediaType: TmdbCollectionMediaType,
    val name: String,
    val year: String?,
    val lastAt: Long,
)

internal data class SavedTitle(val id: TitleId, val mediaType: TmdbCollectionMediaType, val title: MetaPreview)

/** An id from the history that is TMDB's own or that TMDB can look up. */
internal sealed interface TitleId {
    data class Tmdb(val id: Int) : TitleId
    data class Imdb(val id: String) : TitleId

    companion object {
        /** Null for every other id, also a bare number: that one can be a channel's. */
        fun of(contentId: String): TitleId? {
            val id = contentId.trim()
            TMDB_ID.matchEntire(id)?.let { return it.groupValues[1].toIntOrNull()?.takeIf { n -> n > 0 }?.let(::Tmdb) }
            return IMDB_ID.matchEntire(id)?.let { Imdb(it.groupValues[1].lowercase()) }
        }
    }
}

/** Null for live TV, recordings, music and whatever else isn't a film or a show. */
internal fun historyMediaType(type: String): TmdbCollectionMediaType? = when (TmdbService.normalizeMediaType(type)) {
    "movie" -> TmdbCollectionMediaType.MOVIE
    "tv", "anime" -> TmdbCollectionMediaType.TV
    else -> null
}

/** One title and whether it was found on the service; null when that couldn't be checked. */
internal data class ServiceCheck<T>(
    val title: T,
    val tmdbId: Int?,
    val isOnService: Boolean?,
    /** False when everything about it was known already. */
    val neededRequest: Boolean = false,
)

/**
 * Continue watching for one service, in the order of [checks]. A title that couldn't be checked is left out. The same
 * title can be in the history under two ids, so it is made one here.
 */
internal fun continueWatchingOnService(checks: List<ServiceCheck<WatchProgressEntry>>): List<ServiceRowItem> =
    checks.filter { it.tmdbId != null && it.isOnService == true }
        .distinctBy { historyMediaType(it.title.parentMetaType) to it.tmdbId }
        .map { (entry) ->
            ServiceRowItem(
                title = MetaPreview(
                    id = entry.parentMetaId,
                    type = entry.parentMetaType,
                    name = entry.title,
                    poster = entry.poster,
                    banner = entry.background,
                    logo = entry.logo,
                ),
                progress = entry,
            )
        }

/** The saved titles on one service, by the same rules as [continueWatchingOnService]. */
internal fun savedOnService(checks: List<ServiceCheck<SavedTitle>>): List<ServiceRowItem> =
    checks.filter { it.tmdbId != null && it.isOnService == true }
        .distinctBy { it.title.mediaType to it.tmdbId }
        .map { ServiceRowItem(it.title.title) }
        .distinctBy { it.key }

/**
 * [items] without the [watched] titles. Most of the history has IMDb ids only, and asking TMDB for each would be far too
 * much, so beyond [watchedTmdbIds] the name decides, together with the year when both sides have one.
 */
internal fun withoutWatched(
    items: List<MetaPreview>,
    mediaType: TmdbCollectionMediaType,
    watched: List<WatchedTitle>,
    watchedTmdbIds: Set<Int>,
): List<MetaPreview> {
    val sameKind = watched.filter { it.mediaType == mediaType }
    val ids = watchedTmdbIds + sameKind.mapNotNull { (it.id as? TitleId.Tmdb)?.id }
    val names = sameKind.groupBy({ comparableName(it.name) }, { it.year })
    return items.filterNot { item ->
        (TitleId.of(item.id) as? TitleId.Tmdb)?.id in ids ||
            names[comparableName(item.name)].orEmpty().any { year ->
                year == null || item.releaseInfo == null || year == item.releaseInfo
            }
    }
}

/** Titles in Continue watching, and history titles looked up for the "because" rows. */
internal const val MAX_HISTORY_TITLES = 20

/** History titles that may need a request until Continue watching is full. */
internal const val MAX_CHECKED_TITLES = 60

private val COMPLETED_OR_DROPPED = setOf(TrackingListStatus.COMPLETED, TrackingListStatus.DROPPED)

/** Saved titles checked for one page, the newest ones. */
internal const val MAX_SAVED_TITLES = 40

private val TMDB_ID = Regex("""tmdb:(?:(?:movie|series|tv):)?(\d+)(?::.*)?""", RegexOption.IGNORE_CASE)
private val IMDB_ID = Regex("""(tt\d+)(?::.*)?""", RegexOption.IGNORE_CASE)
private val YEAR = Regex("""\d{4}""")
