package com.nuvio.app.features.servicepages

import co.touchlab.kermit.Logger
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.ScrollEvent
import com.nuvio.app.core.ui.ScrollWatch
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.messageWithoutAddresses
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.details.MetaTrailer
import com.nuvio.app.features.details.selectHeroTrailer
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbImagesResponse
import com.nuvio.app.features.tmdb.TmdbMovieReleaseDatesResponse
import com.nuvio.app.features.tmdb.TmdbNamedItem
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.TmdbTvContentRatingsResponse
import com.nuvio.app.features.tmdb.TmdbVideosResponse
import com.nuvio.app.features.tmdb.buildImageUrl
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.tmdb.selectBestLocalizedImagePath
import com.nuvio.app.features.tmdb.selectMovieAgeRating
import com.nuvio.app.features.tmdb.selectTvAgeRating
import com.nuvio.app.features.tmdb.tmdbImageLanguages
import com.nuvio.app.features.tmdb.toMetaTrailer
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a selected card shows beyond the row's own answer. */
internal data class ServiceCardDetails(
    val logo: String? = null,
    /** Films only. */
    val runtimeMinutes: Int? = null,
    /** Shows only. */
    val seasons: Int? = null,
    /** The US one, such as PG-13 or TV-MA. */
    val certification: String? = null,
    val genres: List<String> = emptyList(),
    val overview: String? = null,
    val trailer: MetaTrailer? = null,
)

/** The card details of the active profile. See [ServiceCardStore]. */
internal object ServiceCardRepository {
    private val store = ServiceCardStore(
        profileId = { LiveServicePageSource.profileId },
        language = { LiveServicePageSource.language },
        now = LiveServicePageSource::now,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        fetch = ::fetchServiceCard,
    )

    val details: StateFlow<Map<ServiceTitleKey, ServiceCardDetails>> = store.details

    fun request(title: MetaPreview) = store.request(title)

    /** [ServicePageRepository] calls this and [clear] together with its own. */
    fun open() = store.open()

    fun clear() = store.clear()
}

/**
 * Card details by title. [request] a title once its card has stood still for a moment; calling it again costs nothing.
 * One request per title: whoever asks while it is under way or answered gets the same one. After a failure the next
 * [request] tries once more, then only after an [open] at least [FAILURE_WAIT_MS] later. The titles asked for longest ago
 * are dropped beyond [MAX_CARDS].
 */
internal class ServiceCardStore(
    private val profileId: () -> Int,
    private val language: () -> String,
    private val now: () -> Long,
    private val scope: CoroutineScope,
    private val fetch: suspend (mediaType: TmdbCollectionMediaType, tmdbId: Int, language: String) -> ServiceCardDetails?,
) {
    private val log = Logger.withTag("ServicePages")
    private val lock = SynchronizedObject()
    private var owner: Pair<Int, String>? = null

    /** Under way and answered, the one asked for last at the end. */
    private val loads = linkedMapOf<ServiceTitleKey, Load>()
    private val failures = mutableMapOf<ServiceTitleKey, Failures>()
    private val _details = MutableStateFlow<Map<ServiceTitleKey, ServiceCardDetails>>(emptyMap())
    val details: StateFlow<Map<ServiceTitleKey, ServiceCardDetails>> = _details.asStateFlow()

    private class Load {
        var job: Job? = null
    }

    private class Failures(val count: Int, val lastAt: Long)

    /** Ends what belongs to another profile or language, and lets titles be tried again that failed a while ago. */
    fun open() {
        synchronized(lock) {
            ownerNow()
            val time = now()
            failures.values.removeAll { time - it.lastAt !in 0 until FAILURE_WAIT_MS }
        }
    }

    /** Only for titles with a TMDB id; anything else is ignored. */
    fun request(title: MetaPreview) {
        val key = title.serviceTitleKey() ?: return
        val tmdbId = (key.id as? TitleId.Tmdb)?.id ?: return
        synchronized(lock) {
            val (_, language) = ownerNow()
            val known = loads.remove(key)
            if (known != null) {
                loads[key] = known
                return@synchronized
            }
            if ((failures[key]?.count ?: 0) >= MAX_TRIES) return@synchronized
            val load = Load()
            loads[key] = load
            load.job = scope.launch { fetchFor(load, key, tmdbId, language) }
            while (loads.size > MAX_CARDS) {
                val oldest = loads.keys.first()
                loads.remove(oldest)?.job?.cancel()
                _details.update { it - oldest }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            owner = null
            loads.values.forEach { it.job?.cancel() }
            loads.clear()
            failures.clear()
            _details.value = emptyMap()
        }
    }

    private fun ownerNow(): Pair<Int, String> {
        val now = profileId() to language()
        if (owner != now) clear()
        owner = now
        return now
    }

    private suspend fun fetchFor(load: Load, key: ServiceTitleKey, tmdbId: Int, language: String) {
        val found = try {
            fetch(key.mediaType, tmdbId, language)
        } catch (error: CancellationException) {
            // Also when only the request itself was cancelled: the title must not stay under way for good.
            finish(load, key, null)
            throw error
        } catch (error: Throwable) {
            log.w { "Card details failed: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
            null
        }
        finish(load, key, found)
    }

    /** Does nothing for a load that was dropped or cleared in the meantime. */
    private fun finish(load: Load, key: ServiceTitleKey, found: ServiceCardDetails?) {
        synchronized(lock) {
            if (loads[key] !== load) return@synchronized
            if (found == null) {
                loads.remove(key)
                failures[key] = Failures((failures[key]?.count ?: 0) + 1, lastAt = now())
            } else {
                _details.update { it + (key to found) }
                ScrollWatch.note(ScrollEvent.DETAILS)
            }
        }
    }

    internal companion object {
        const val MAX_CARDS = 60
        const val MAX_TRIES = 2
    }
}

private suspend fun fetchServiceCard(
    mediaType: TmdbCollectionMediaType,
    tmdbId: Int,
    language: String,
): ServiceCardDetails {
    val body = httpGetText(
        buildTmdbUrl(
            endpoint = "${mediaType.value}/$tmdbId",
            apiKey = TmdbSettingsRepository.effectiveApiKey(),
            query = serviceCardQuery(mediaType, language),
        ),
    )
    val details = parseServiceCard(body, mediaType, language)
    return if (AppFeaturePolicy.youTubeTrailerPlaybackEnabled) details else details.copy(trailer = null)
}

internal fun serviceCardQuery(mediaType: TmdbCollectionMediaType, language: String): Map<String, String> {
    val certifications = if (mediaType == TmdbCollectionMediaType.TV) "content_ratings" else "release_dates"
    return mapOf(
        "language" to language,
        "append_to_response" to "videos,images,$certifications",
        "include_image_language" to tmdbImageLanguages(language),
        // Without it TMDB leaves out every video that isn't in [language].
        "include_video_language" to tmdbImageLanguages(language),
    )
}

/** Throws when [body] isn't TMDB's answer to [serviceCardQuery]. */
internal fun parseServiceCard(
    body: String,
    mediaType: TmdbCollectionMediaType,
    language: String,
): ServiceCardDetails {
    val answer = cardJson.decodeFromString<TmdbCardResponse>(body)
    val isShow = mediaType == TmdbCollectionMediaType.TV
    return ServiceCardDetails(
        logo = buildImageUrl(answer.images?.logos.orEmpty().selectBestLocalizedImagePath(language), "w500"),
        runtimeMinutes = answer.runtime?.takeIf { !isShow && it > 0 },
        seasons = answer.numberOfSeasons?.takeIf { isShow && it > 0 },
        // Another country's rating would be read as an American one, so only the US ones are passed on.
        certification = if (isShow) {
            answer.contentRatings?.results.orEmpty()
                .filter { it.iso31661.equals(SERVICE_REGION, ignoreCase = true) }
                .selectTvAgeRating(US_ENGLISH)
        } else {
            answer.releaseDates?.results.orEmpty()
                .filter { it.iso31661.equals(SERVICE_REGION, ignoreCase = true) }
                .selectMovieAgeRating(US_ENGLISH)
        },
        genres = answer.genres.mapNotNull { it.name?.trim()?.takeIf(String::isNotBlank) },
        overview = answer.overview?.trim()?.takeIf(String::isNotBlank),
        trailer = cardTrailer(
            videos = answer.videos?.results.orEmpty().map { it.toMetaTrailer(seasonNumber = null, displayName = it.name) },
            languageCode = language.substringBefore('-'),
        ),
    )
}

/** The best one in the user's language, else in English, else in any. */
private fun cardTrailer(videos: List<MetaTrailer>, languageCode: String): MetaTrailer? =
    selectHeroTrailer(videos.filter { it.iso6391.equals(languageCode, ignoreCase = true) })
        ?: selectHeroTrailer(videos.filter { it.iso6391.equals("en", ignoreCase = true) })
        ?: selectHeroTrailer(videos)

@Serializable
private data class TmdbCardResponse(
    val overview: String? = null,
    val runtime: Int? = null,
    @SerialName("number_of_seasons") val numberOfSeasons: Int? = null,
    val genres: List<TmdbNamedItem> = emptyList(),
    val images: TmdbImagesResponse? = null,
    val videos: TmdbVideosResponse? = null,
    @SerialName("release_dates") val releaseDates: TmdbMovieReleaseDatesResponse? = null,
    @SerialName("content_ratings") val contentRatings: TmdbTvContentRatingsResponse? = null,
)

private val cardJson = Json { ignoreUnknownKeys = true }
private const val US_ENGLISH = "en-US"
