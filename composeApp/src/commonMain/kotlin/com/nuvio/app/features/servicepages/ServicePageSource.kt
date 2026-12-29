package com.nuvio.app.features.servicepages

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.addons.messageWithoutAddresses
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.collection.TmdbNamedTitle
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.TmdbWatchProvidersResponse
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.tmdb.normalizeTmdbLanguage
import com.nuvio.app.features.tracking.TrackingSettingsRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.WatchProgressClock
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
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
    fun history(): ServiceHistory

    suspend fun discover(query: ServiceQuery): List<MetaPreview>?
    suspend fun search(mediaType: TmdbCollectionMediaType, name: String): List<TmdbNamedTitle>?
    /** The ids of all services in the US that include the title in a subscription, for free or with ads. */
    suspend fun includedOn(mediaType: TmdbCollectionMediaType, tmdbId: Int): Set<Int>?
    suspend fun genres(mediaType: TmdbCollectionMediaType, tmdbId: Int): List<Int>?
    /** [NOT_ON_TMDB] when TMDB doesn't know the title; null, as everywhere here, when it couldn't be asked. */
    suspend fun tmdbId(mediaType: TmdbCollectionMediaType, imdbId: String): Int?
    suspend fun netflixTopTenPage(mediaType: TmdbCollectionMediaType): String?

    fun keptNetflixTopTen(mediaType: TmdbCollectionMediaType): KeptNetflixTopTen?
    fun keepNetflixTopTen(mediaType: TmdbCollectionMediaType, list: KeptNetflixTopTen)
}

/** The answer that TMDB has no title for an IMDb id. */
internal const val NOT_ON_TMDB = 0

/** The app's own TMDB key, history and Netflix's public page. */
internal object LiveServicePageSource : ServicePageSource {
    private val log = Logger.withTag("ServicePages")
    private val json = Json { ignoreUnknownKeys = true }
    private val genreLock = Mutex()
    private val genreNames = mutableMapOf<Pair<TmdbCollectionMediaType, String>, Map<Int, String>>()

    override val profileId: Int get() = ProfileRepository.activeProfileId
    override val language: String get() = normalizeTmdbLanguage(TmdbSettingsRepository.snapshot().language)
    override fun now(): Long = WatchProgressClock.nowEpochMs()
    override fun today(): String = CurrentDateProvider.todayIsoDate()

    override fun history(): ServiceHistory {
        WatchProgressRepository.ensureLoaded()
        WatchedRepository.ensureLoaded()
        LibraryRepository.ensureLoaded()
        val progress = WatchProgressRepository.uiState.value
        return ServiceHistory(
            progress = progress.entries,
            watched = WatchedRepository.uiState.value.items,
            saved = LibraryRepository.uiState.value.items,
            hiddenIds = progress.hiddenContentIds,
            cutoffEpochMs = WatchProgressRepository.activeProviderContinueWatchingCutoffEpochMs(
                daysCap = TrackingSettingsRepository.uiState.value.continueWatchingDaysCap,
                nowEpochMs = now(),
            ),
            isDropped = WatchProgressRepository::isDroppedShow,
        )
    }

    override suspend fun discover(query: ServiceQuery): List<MetaPreview> {
        val names = genreNames(query.mediaType)
        return TmdbCollectionSourceResolver.discover(query.mediaType, query.parameters(language), genreNames = names).items
    }

    /** One request for films and one for shows, kept while the app runs. Without them the titles show no genre. */
    private suspend fun genreNames(mediaType: TmdbCollectionMediaType): Map<Int, String> = genreLock.withLock {
        val key = mediaType to language
        genreNames[key] ?: try {
            TmdbCollectionSourceResolver.genres(mediaType).also { if (it.isNotEmpty()) genreNames[key] = it }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log.w { "Genre names failed: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
            emptyMap()
        }
    }

    override suspend fun search(mediaType: TmdbCollectionMediaType, name: String): List<TmdbNamedTitle> =
        TmdbCollectionSourceResolver.searchTitles(mediaType, name)

    override suspend fun includedOn(mediaType: TmdbCollectionMediaType, tmdbId: Int): Set<Int>? =
        fetch<TmdbWatchProvidersResponse>("${mediaType.value}/$tmdbId/watch/providers")?.includedIn(SERVICE_REGION)

    override suspend fun genres(mediaType: TmdbCollectionMediaType, tmdbId: Int): List<Int>? =
        fetch<TmdbTitleGenres>("${mediaType.value}/$tmdbId")?.genres?.map { it.id }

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

    private suspend inline fun <reified T> fetch(endpoint: String): T? = try {
        json.decodeFromString<T>(httpGetText(buildTmdbUrl(endpoint, TmdbSettingsRepository.effectiveApiKey())))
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

@Serializable
private data class TmdbTitleGenres(val genres: List<TmdbTitleGenre> = emptyList())

@Serializable
private data class TmdbTitleGenre(val id: Int)
