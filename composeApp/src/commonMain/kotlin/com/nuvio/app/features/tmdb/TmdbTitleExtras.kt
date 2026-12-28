package com.nuvio.app.features.tmdb

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.addons.messageWithoutAddresses
import com.nuvio.app.features.details.MetaDetails
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where to Watch and Reviews of a title page, ready to show. */
internal data class TmdbTitleExtras(
    val region: String,
    val providers: List<TitleWatchProvider>,
    val reviews: List<TitleReview>,
)

internal enum class WatchProviderKind { STREAM, FREE, RENT, BUY }

internal data class TitleWatchProvider(
    val id: Int,
    val name: String,
    val logo: String?,
    val kind: WatchProviderKind,
)

internal data class TitleReview(
    val id: String,
    val author: String,
    val avatar: String?,
    /** ISO date, when TMDB gives one. */
    val date: String?,
    /** "8/10"; null when the author gave no rating. */
    val score: String?,
    val text: String,
)

/** Asks TMDB for both sections in one request. */
internal object TmdbTitleExtrasService {
    private const val MAX_CACHED_TITLES = 32
    private val log = Logger.withTag("TmdbTitleExtras")
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = linkedMapOf<String, TmdbTitleExtrasResponse>()
    private val cacheMutex = Mutex()

    /** Null without a key, without a TMDB id, or when the request fails; only answers are kept. */
    suspend fun fetch(meta: MetaDetails): TmdbTitleExtrasResponse? = withContext(Dispatchers.Default) {
        // Checked first: ensureTmdbId sends its request even with an empty key.
        val apiKey = TmdbSettingsRepository.effectiveApiKey().takeIf(String::isNotBlank)
            ?: return@withContext null
        val mediaType = TmdbService.normalizeMediaType(meta.type).takeIf { it == "movie" || it == "tv" }
            ?: return@withContext null
        val tmdbId = TmdbService.ensureTmdbId(meta.id, mediaType, fallbackImdbId = meta.imdbId)
            ?: return@withContext null
        val endpoint = "$mediaType/$tmdbId"
        cacheMutex.withLock { cache[endpoint] }?.let { return@withContext it }

        // No language: TMDB would leave out the reviews written in any other one.
        val url = buildTmdbUrl(
            endpoint = endpoint,
            apiKey = apiKey,
            query = mapOf("append_to_response" to "watch/providers,reviews"),
        )
        val response = try {
            json.decodeFromString<TmdbTitleExtrasResponse>(httpGetText(url))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log.w { "TMDB request failed for ${endpoint.substringBefore('/')}: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
            return@withContext null
        }
        // TMDB's reference doesn't name these two for a combined request, so say when an answer lacks one.
        val missing = listOfNotNull(
            "watch/providers".takeIf { response.watchProviders == null },
            "reviews".takeIf { response.reviews == null },
        )
        if (missing.isNotEmpty()) log.w { "TMDB answer for $endpoint lacks ${missing.joinToString()}" }
        cacheMutex.withLock {
            cache[endpoint] = response
            if (cache.size > MAX_CACHED_TITLES) cache.remove(cache.keys.first())
        }
        response
    }
}

/** What the page shows for the app's TMDB [language], whose region decides the list of services. */
internal fun TmdbTitleExtrasResponse.toTitleExtras(language: String): TmdbTitleExtras {
    val region = preferredAgeRatingRegions(normalizeTmdbLanguage(language)).first()
    return TmdbTitleExtras(
        region = region,
        providers = watchProviders?.results?.get(region)?.mergedProviders().orEmpty(),
        reviews = reviews?.results.orEmpty().mapNotNull { it.toTitleReview() },
    )
}

/** One tile per service, under the first of Stream, Free, Rent and Buy it offers; TMDB's order within each. */
private fun TmdbRegionWatchProviders.mergedProviders(): List<TitleWatchProvider> =
    listOf(
        WatchProviderKind.STREAM to flatrate,
        WatchProviderKind.FREE to free + ads,
        WatchProviderKind.RENT to rent,
        WatchProviderKind.BUY to buy,
    ).flatMap { (kind, providers) ->
        providers.sortedBy { it.displayPriority ?: Int.MAX_VALUE }.mapNotNull { provider ->
            val name = provider.name?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            TitleWatchProvider(
                id = provider.id,
                name = name,
                logo = buildImageUrl(provider.logoPath, "w185"),
                kind = kind,
            )
        }
    }.distinctBy { it.id }

private fun TmdbReview.toTitleReview(): TitleReview? {
    val text = plainReviewText(content.orEmpty()).takeIf(String::isNotEmpty) ?: return null
    return TitleReview(
        id = id,
        author = listOf(author, authorDetails?.username).firstOrNull { !it.isNullOrBlank() }?.trim() ?: "TMDB",
        // Some old accounts hold a whole address of another site here.
        avatar = buildImageUrl(authorDetails?.avatarPath?.takeUnless { "://" in it }, "w185"),
        date = createdAt?.take(10)?.takeIf { it.length == 10 },
        score = authorDetails?.rating?.takeIf { it > 0.0 }?.let { rating ->
            val number = if (rating % 1.0 == 0.0) rating.toInt().toString() else rating.toString()
            "$number/10"
        },
        text = text,
    )
}

/** Reviews come with simple Markdown and HTML; only the words and the line breaks are kept. */
internal fun plainReviewText(raw: String): String =
    raw.replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(LINE_BREAK_TAG, "\n")
        .replace(TAG, "")
        .replace(MARKDOWN_LINK, "$1")
        .replace(LINE_PREFIX, "")
        .replace(STRONG_STARS, "$1")
        .replace(STRONG_LINES, "$1")
        .replace(EMPHASIS_STARS, "$1")
        .replace(EMPHASIS_LINES, "$1$2")
        .replace("&nbsp;", " ")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .replace(EXTRA_LINE_BREAKS, "\n\n")
        .trim()

private val LINE_BREAK_TAG = Regex("""<br\s*/?>|</p>""", RegexOption.IGNORE_CASE)
private val TAG = Regex("""</?[a-zA-Z][^<>\n]*>""")
private val MARKDOWN_LINK = Regex("""!?\[([^\[\]\n]*)\]\([^()\s]*\)""")
private val LINE_PREFIX = Regex("""^[ \t]*(?:#{1,6}|>)[ \t]+""", RegexOption.MULTILINE)
private val STRONG_STARS = Regex("""\*\*([^*\n]+)\*\*""")
private val STRONG_LINES = Regex("""__([^_\n]+)__""")
private val EMPHASIS_STARS = Regex("""\*([^*\s][^*\n]*)\*""")
private val EMPHASIS_LINES = Regex("""(^|[\s(])_([^_\s][^_\n]*)_(?=\W|$)""", RegexOption.MULTILINE)
private val EXTRA_LINE_BREAKS = Regex("""\n[ \t]*\n\s*""")

@Serializable
internal data class TmdbTitleExtrasResponse(
    @SerialName("watch/providers") val watchProviders: TmdbWatchProvidersResponse? = null,
    val reviews: TmdbReviewsResponse? = null,
)

@Serializable
internal data class TmdbWatchProvidersResponse(
    val results: Map<String, TmdbRegionWatchProviders> = emptyMap(),
)

@Serializable
internal data class TmdbRegionWatchProviders(
    val flatrate: List<TmdbWatchProvider> = emptyList(),
    val free: List<TmdbWatchProvider> = emptyList(),
    val ads: List<TmdbWatchProvider> = emptyList(),
    val rent: List<TmdbWatchProvider> = emptyList(),
    val buy: List<TmdbWatchProvider> = emptyList(),
)

@Serializable
internal data class TmdbWatchProvider(
    @SerialName("provider_id") val id: Int,
    @SerialName("provider_name") val name: String? = null,
    @SerialName("logo_path") val logoPath: String? = null,
    @SerialName("display_priority") val displayPriority: Int? = null,
)

@Serializable
internal data class TmdbReviewsResponse(
    val results: List<TmdbReview> = emptyList(),
)

@Serializable
internal data class TmdbReview(
    val id: String,
    val author: String? = null,
    @SerialName("author_details") val authorDetails: TmdbReviewAuthor? = null,
    val content: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
internal data class TmdbReviewAuthor(
    val username: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val rating: Double? = null,
)
