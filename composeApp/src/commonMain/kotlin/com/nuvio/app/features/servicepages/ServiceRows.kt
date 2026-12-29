package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionFilters
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionSort
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.collection.TmdbCollectionSourceType

internal enum class ServiceRowKind {
    CONTINUE_WATCHING,
    TOP_FILMS,
    TOP_SHOWS,
    POPULAR,
    /** The newest releases. TMDB doesn't know when a title came to a service, so no title may say "newly added". */
    NEW_RELEASES,
    OWN_SERIES,
    GENRE,
    BECAUSE_YOU_WATCHED,
    /** The saved titles on this service. It is a tab of its own, not a row between the others. */
    MY_LIST,
}

/** The genre rows of every page. TMDB numbers the genres of films and shows differently. */
internal enum class ServiceGenre(val mediaType: TmdbCollectionMediaType, val tmdbId: Int) {
    ACTION_FILMS(TmdbCollectionMediaType.MOVIE, 28),
    COMEDY_FILMS(TmdbCollectionMediaType.MOVIE, 35),
    THRILLER_FILMS(TmdbCollectionMediaType.MOVIE, 53),
    FAMILY_FILMS(TmdbCollectionMediaType.MOVIE, 10751),
    DRAMA_SHOWS(TmdbCollectionMediaType.TV, 18),
    COMEDY_SHOWS(TmdbCollectionMediaType.TV, 35),
    CRIME_SHOWS(TmdbCollectionMediaType.TV, 80),
    SCI_FI_SHOWS(TmdbCollectionMediaType.TV, 10765),
}

/**
 * One row of a page. [id] never changes, so the screen can use it as its key. [queries] is what the row asks TMDB; it is
 * empty for the rows from the history and for Netflix's own Top 10.
 */
internal data class ServiceRow(
    val id: String,
    val kind: ServiceRowKind,
    val queries: List<ServiceQuery> = emptyList(),
    val genre: ServiceGenre? = null,
    /** Which of the last watched titles a [ServiceRowKind.BECAUSE_YOU_WATCHED] row starts from, 0 is the newest. */
    val seedIndex: Int = 0,
)

/** What a page asks TMDB for. Every discover request of these pages is one of these. */
internal data class ServiceQuery(
    val service: StreamingService,
    val mediaType: TmdbCollectionMediaType,
    val sort: TmdbCollectionSort = TmdbCollectionSort.POPULAR_DESC,
    /** A title must have all of them. */
    val genreIds: List<Int> = emptyList(),
    val networkId: Int? = null,
    val minVotes: Int? = null,
    /** ISO date */
    val releasedUpTo: String? = null,
) {
    /** The one place that keeps a page to its service: its ids, the US, and only what a subscription or ads include. */
    fun parameters(language: String): Map<String, String> {
        val filters = TmdbCollectionFilters(
            withGenres = genreIds.joinToString(",").takeIf(String::isNotEmpty),
            withNetworks = networkId?.toString(),
            voteCountGte = minVotes,
            releaseDateLte = releasedUpTo,
            watchRegion = SERVICE_REGION,
            withWatchProviders = service.providerIds.joinToString("|"),
        )
        return TmdbCollectionSourceResolver.buildDiscoverQuery(
            source = CollectionSource(provider = "tmdb", sortBy = sort.value),
            sourceType = TmdbCollectionSourceType.DISCOVER,
            mediaType = mediaType,
            language = language,
            page = 1,
            filters = filters,
            monetizationTypes = INCLUDED_WITH_SERVICE,
        )
    }
}

/** The rows of [service]'s page, in their usual order. [today] is an ISO date. */
internal fun servicePageRows(service: StreamingService, today: String): List<ServiceRow> {
    val films = popularOn(service, TmdbCollectionMediaType.MOVIE)
    val shows = popularOn(service, TmdbCollectionMediaType.TV)
    // Netflix publishes its own Top 10. For the others it is the first ten by popularity.
    val hasOwnTopTen = service == StreamingService.NETFLIX
    val popular = ServiceRow("popular", ServiceRowKind.POPULAR, listOf(films, shows))
    // Netflix begins with a row whose first card is wide, and has its Top 10 after that.
    val beginsWithPopular = service == StreamingService.NETFLIX
    return buildList {
        if (beginsWithPopular) add(popular)
        add(ServiceRow("top10-films", ServiceRowKind.TOP_FILMS, if (hasOwnTopTen) emptyList() else listOf(films)))
        add(ServiceRow("top10-shows", ServiceRowKind.TOP_SHOWS, if (hasOwnTopTen) emptyList() else listOf(shows)))
        if (!beginsWithPopular) add(popular)
        add(ServiceRow("because-1", ServiceRowKind.BECAUSE_YOU_WATCHED))
        add(
            ServiceRow(
                id = "new",
                kind = ServiceRowKind.NEW_RELEASES,
                queries = listOf(
                    films.copy(
                        sort = TmdbCollectionSort.RELEASE_DATE_DESC,
                        minVotes = NEW_FILM_MIN_VOTES,
                        releasedUpTo = today,
                    ),
                    shows.copy(
                        sort = TmdbCollectionSort.FIRST_AIR_DATE_DESC,
                        minVotes = NEW_SHOW_MIN_VOTES,
                        releasedUpTo = today,
                    ),
                ),
            ),
        )
        add(
            ServiceRow(
                id = "own-series",
                kind = ServiceRowKind.OWN_SERIES,
                queries = listOf(shows.copy(networkId = service.seriesNetworkId)),
            ),
        )
        add(ServiceRow("because-2", ServiceRowKind.BECAUSE_YOU_WATCHED, seedIndex = 1))
        ServiceGenre.entries.forEach { genre ->
            add(
                ServiceRow(
                    id = "genre-${genre.mediaType.value}-${genre.tmdbId}",
                    kind = ServiceRowKind.GENRE,
                    queries = listOf(popularOn(service, genre.mediaType).copy(genreIds = listOf(genre.tmdbId))),
                    genre = genre,
                ),
            )
        }
        add(ServiceRow("my-list", ServiceRowKind.MY_LIST))
        add(service.rowsBeforeContinueWatching, ServiceRow("continue", ServiceRowKind.CONTINUE_WATCHING))
    }
}

/**
 * How many rows stand above Continue watching. Netflix, Disney+ and Hulu are recognized by their large first row, and
 * Paramount+ has "Keep watching" third as well.
 */
private val StreamingService.rowsBeforeContinueWatching: Int
    get() = when (this) {
        StreamingService.NETFLIX, StreamingService.DISNEY_PLUS -> 1
        StreamingService.HULU, StreamingService.PARAMOUNT_PLUS -> 2
        StreamingService.APPLE_TV,
        StreamingService.HBO_MAX,
        StreamingService.PEACOCK,
        StreamingService.PRIME_VIDEO -> 0
    }

internal fun popularOn(service: StreamingService, mediaType: TmdbCollectionMediaType) = ServiceQuery(service, mediaType)

/** Titles like a watched one: with its first two genres, and when there are none, with the first alone. */
internal fun queriesLike(
    service: StreamingService,
    mediaType: TmdbCollectionMediaType,
    genreIds: List<Int>,
): List<ServiceQuery> {
    val genres = genreIds.take(2)
    return listOf(genres, genres.take(1))
        .filter { it.isNotEmpty() }
        .distinct()
        .map { popularOn(service, mediaType).copy(genreIds = it) }
}

private const val INCLUDED_WITH_SERVICE = "flatrate|free|ads"

/** Without a minimum the newest titles are entries hardly anyone has seen, often without a picture. */
private const val NEW_FILM_MIN_VOTES = 20
private const val NEW_SHOW_MIN_VOTES = 10
