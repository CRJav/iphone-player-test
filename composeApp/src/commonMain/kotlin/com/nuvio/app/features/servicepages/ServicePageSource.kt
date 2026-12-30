package com.nuvio.app.features.servicepages

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.addons.messageWithoutAddresses
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.collection.TmdbNamedTitle
import com.nuvio.app.features.home.ContinueWatchingRewatchMarks
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.isHomeNextUpSeedSourceLoaded
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.simkl.SimklSyncRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.TmdbWatchProvidersResponse
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.tmdb.normalizeTmdbLanguage
import com.nuvio.app.features.tracking.TrackingSettingsRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentCache
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesRepository
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.WatchProgressClock
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.features.watchprogress.WatchProgressUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Everything the pages read from outside, apart from [ServicePageLoader] so that its rules can be tested. Each function
 * that suspends sends one request ([discover] a second one, once, for the names of the genres). It gives null or throws
 * when that failed; an empty answer is an answer.
 */
internal interface ServicePageSource {
    val profileId: Int
    /** The language of titles, as TMDB writes it. */
    val language: String
    fun now(): Long
    /** ISO date */
    fun today(): String
    /** Loads the history and brings it up to date. This can start requests, so only the opening of a page calls it. */
    fun loadHistory()
    /** The history as it is now. Starts nothing. */
    fun history(): ServiceHistory

    suspend fun discover(query: ServiceQuery): List<MetaPreview>?
    suspend fun search(mediaType: TmdbCollectionMediaType, name: String): List<TmdbNamedTitle>?
    /** The ids of all services in the US that include the title in a subscription, for free or with ads. */
    suspend fun includedOn(mediaType: TmdbCollectionMediaType, tmdbId: Int): Set<Int>?
    suspend fun seed(mediaType: TmdbCollectionMediaType, tmdbId: Int): SeedTitle?
    /** [NOT_ON_TMDB] when TMDB doesn't know the title; null, as everywhere here, when it couldn't be asked. */
    suspend fun tmdbId(mediaType: TmdbCollectionMediaType, imdbId: String): Int?
    suspend fun netflixTopTenPage(mediaType: TmdbCollectionMediaType): String?

    fun keptNetflixTopTen(mediaType: TmdbCollectionMediaType): KeptNetflixTopTen?
    fun keepNetflixTopTen(mediaType: TmdbCollectionMediaType, list: KeptNetflixTopTen)
}

/** A watched title that a "because you watched" row can start from: its name in [ServicePageSource.language], its genres. */
internal data class SeedTitle(val name: String, val genres: List<Int>)

/** The answer that TMDB has no title for an IMDb id. */
internal const val NOT_ON_TMDB = 0

/** The app's own TMDB key, history and Netflix's public page. */
internal object LiveServicePageSource : ServicePageSource {
    private val log = Logger.withTag("ServicePages")
    private val json = Json { ignoreUnknownKeys = true }
    private val genreLock = Mutex()
    private val genreNames = mutableMapOf<Pair<TmdbCollectionMediaType, String>, Map<Int, String>>()
    private val genresFailedAt = mutableMapOf<Pair<TmdbCollectionMediaType, String>, Long>()

    override val profileId: Int get() = ProfileRepository.activeProfileId
    override val language: String get() = normalizeTmdbLanguage(TmdbSettingsRepository.snapshot().language)
    override fun now(): Long = WatchProgressClock.nowEpochMs()
    override fun today(): String = CurrentDateProvider.todayIsoDate()

    override fun loadHistory() {
        WatchProgressRepository.ensureLoaded()
        WatchedRepository.ensureLoaded()
        LibraryRepository.ensureLoaded()
        ContinueWatchingPreferencesRepository.ensureLoaded()
    }

    /** Something [history] is made from has changed. Gives a first sign at once. */
    val historyChanges: Flow<Any>
        get() = merge(
            WatchProgressRepository.uiState,
            WatchedRepository.uiState,
            LibraryRepository.uiState,
            ContinueWatchingPreferencesRepository.uiState,
            ContinueWatchingEnrichmentCache.savedVersion,
        )

    override fun history(): ServiceHistory {
        val progress = WatchProgressRepository.uiState.value
        val nowEpochMs = now()
        return ServiceHistory(
            progress = progress.entries,
            watched = WatchedRepository.uiState.value.items,
            saved = LibraryRepository.uiState.value.items,
            hiddenIds = progress.hiddenContentIds,
            cutoffEpochMs = WatchProgressRepository.activeProviderContinueWatchingCutoffEpochMs(
                daysCap = TrackingSettingsRepository.uiState.value.continueWatchingDaysCap,
                nowEpochMs = nowEpochMs,
            ),
            isDropped = WatchProgressRepository::isDroppedShow,
            nextUp = savedNextUp(progress),
            nowEpochMs = nowEpochMs,
            isNextUpSeed = WatchProgressRepository::shouldUseAsNextUpSeed,
        )
    }

    private fun savedNextUp(progress: WatchProgressUiState): SavedNextUp {
        val watched = WatchedRepository.uiState.value
        val preferences = ContinueWatchingPreferencesRepository.uiState.value
        val providerOwnsHistory = WatchProgressRepository.activeProviderOwnsCompletedHistoryProjection()
        return SavedNextUp(
            items = ContinueWatchingEnrichmentCache.getNextUpSnapshot(profileId, progress.source),
            dismissedKeys = preferences.dismissedNextUpKeys,
            fromFurthestEpisode = preferences.upNextFromFurthestEpisode,
            providerOwnsHistory = providerOwnsHistory,
            historyIsLoaded = isHomeNextUpSeedSourceLoaded(
                providerOwnsCompletedHistory = providerOwnsHistory,
                hasLoadedRemoteProgress = progress.hasLoadedRemoteProgress,
                hasLoadedWatchedItems = watched.isLoaded,
                hasLoadedRemoteWatchedItems = watched.hasLoadedRemoteItems,
            ),
            rewatchRuns = ContinueWatchingRewatchMarks.rowRuns(SimklSyncRepository.state.value.snapshot.rewatchRuns),
        )
    }

    override suspend fun discover(query: ServiceQuery): List<MetaPreview> {
        val names = genreNames(query.mediaType)
        return TmdbCollectionSourceResolver.discover(query.mediaType, query.parameters(language), genreNames = names).items
    }

    /**
     * One request for films and one for shows, kept while the app runs. Without them the titles show no genre. After a
     * failure the next rows don't wait for another one.
     */
    private suspend fun genreNames(mediaType: TmdbCollectionMediaType): Map<Int, String> = genreLock.withLock {
        val key = mediaType to language
        genreNames[key]?.let { return@withLock it }
        genresFailedAt[key]?.let { if (now() - it in 0 until FAILURE_WAIT_MS) return@withLock emptyMap() }
        val names: Map<Int, String> = try {
            TmdbCollectionSourceResolver.genres(mediaType)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log.w { "Genre names failed: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
            emptyMap()
        }
        if (names.isEmpty()) genresFailedAt[key] = now() else genreNames[key] = names
        names
    }

    override suspend fun search(mediaType: TmdbCollectionMediaType, name: String): List<TmdbNamedTitle> =
        TmdbCollectionSourceResolver.searchTitles(mediaType, name)

    override suspend fun includedOn(mediaType: TmdbCollectionMediaType, tmdbId: Int): Set<Int>? =
        fetch<TmdbWatchProvidersResponse>("${mediaType.value}/$tmdbId/watch/providers")?.includedIn(SERVICE_REGION)

    override suspend fun seed(mediaType: TmdbCollectionMediaType, tmdbId: Int): SeedTitle? =
        fetch<TmdbSeedTitle>("${mediaType.value}/$tmdbId", mapOf("language" to language))
            ?.let { SeedTitle(name = (it.title ?: it.name).orEmpty(), genres = it.genres.map(TmdbTitleGenre::id)) }

    override suspend fun tmdbId(mediaType: TmdbCollectionMediaType, imdbId: String): Int? =
        TmdbService.findTmdbId(imdbId, mediaType.value)?.let { it.toIntOrNull() ?: NOT_ON_TMDB }

    override suspend fun netflixTopTenPage(mediaType: TmdbCollectionMediaType): String? = try {
        val response = httpRequestRaw(
            method = "GET",
            url = netflixTopTenAddress(mediaType),
            headers = mapOf(
                "User-Agent" to SAFARI,
                "Accept" to "text/html",
                "Accept-Language" to "en-US,en;q=0.9",
            ),
            body = "",
            maxResponseBodyBytes = NETFLIX_PAGE_MAX_BYTES,
        )
        if (response.status == 200) {
            response.body
        } else {
            log.w { "Netflix's Top 10 answered ${response.status}" }
            null
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        log.w { "Netflix's Top 10 failed: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
        null
    }

    override fun keptNetflixTopTen(mediaType: TmdbCollectionMediaType) = NetflixTopTenStore.load(mediaType)

    override fun keepNetflixTopTen(mediaType: TmdbCollectionMediaType, list: KeptNetflixTopTen) =
        NetflixTopTenStore.save(mediaType, list)

    private suspend inline fun <reified T> fetch(endpoint: String, query: Map<String, String> = emptyMap()): T? = try {
        json.decodeFromString<T>(httpGetText(buildTmdbUrl(endpoint, TmdbSettingsRepository.effectiveApiKey(), query)))
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        // The address holds the key, and the network library puts the address into its messages.
        log.w { "TMDB request failed for ${endpoint.substringBefore('/')}: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
        null
    }

    /** Netflix sends browsers it calls too old to another page. */
    private const val SAFARI = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1"

    /** The page has about 810 KB, close to the usual limit of 1 MB. */
    private const val NETFLIX_PAGE_MAX_BYTES = 4 * 1024 * 1024
}

/** Renting and buying don't count: such a title isn't part of the service. */
internal fun TmdbWatchProvidersResponse.includedIn(region: String): Set<Int> =
    results[region]?.let { offers -> (offers.flatrate + offers.free + offers.ads).mapTo(mutableSetOf()) { it.id } }
        .orEmpty()

/** A film has a title, a show a name. */
@Serializable
private data class TmdbSeedTitle(
    val title: String? = null,
    val name: String? = null,
    val genres: List<TmdbTitleGenre> = emptyList(),
)

@Serializable
private data class TmdbTitleGenre(val id: Int)
