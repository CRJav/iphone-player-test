package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.home.MetaPreview
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One line of Netflix's weekly US Top 10. [name] is without the season, [season] is set when Netflix names one. */
internal data class NetflixTopTenEntry(val rank: Int, val name: String, val season: Int? = null)

internal fun netflixTopTenAddress(mediaType: TmdbCollectionMediaType): String = when (mediaType) {
    TmdbCollectionMediaType.MOVIE -> "https://www.netflix.com/tudum/top10/united-states"
    TmdbCollectionMediaType.TV -> "https://www.netflix.com/tudum/top10/united-states/tv"
}

/**
 * The list on Netflix's page, or null when it can't be read for certain: a list with a gap may be another one or half
 * of one. Only the `data-uia` marks, the rank and the button are used, because the other class names change with every
 * release of the page. Searched step by step: one pattern over the whole page (over 800 KB) could exhaust the stack.
 */
internal fun parseNetflixTopTen(page: String, mediaType: TmdbCollectionMediaType): List<NetflixTopTenEntry>? {
    val entries = mutableListOf<NetflixTopTenEntry>()
    var position = page.indexOf(TITLE_CELL)
    while (position >= 0) {
        if (entries.size == MAX_ENTRIES) return null
        val end = page.indexOf("</td>", position).takeIf { it >= 0 } ?: return null
        entries += parseTitleCell(page.substring(position, end), mediaType) ?: return null
        position = page.indexOf(TITLE_CELL, end)
    }
    val sorted = entries.sortedBy { it.rank }
    val isWhole = sorted.size >= MIN_ENTRIES && sorted.map { it.rank } == (1..sorted.size).toList()
    return sorted.takeIf { isWhole }
}

private fun parseTitleCell(cell: String, mediaType: TmdbCollectionMediaType): NetflixTopTenEntry? {
    val rank = RANK.find(cell)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val button = cell.indexOf("<button").takeIf { it >= 0 } ?: return null
    val start = cell.indexOf('>', button).takeIf { it >= 0 } ?: return null
    val end = cell.indexOf("</button>", start).takeIf { it >= 0 } ?: return null
    val title = decodeHtmlEntities(cell.substring(start + 1, end).replace(TAG, "")).trim()
    if (title.isEmpty()) return null
    if (mediaType == TmdbCollectionMediaType.MOVIE) return NetflixTopTenEntry(rank, title)
    val season = SEASON.find(title)
    val name = title.replace(SEASON, "").replace(LIMITED_SERIES, "").trim().ifEmpty { return null }
    return NetflixTopTenEntry(rank, name, season?.groupValues?.get(1)?.toIntOrNull())
}

/** Every entity once, so that `&amp;lt;` stays the text `&lt;`. Unknown ones stay as they are and match no title. */
internal fun decodeHtmlEntities(text: String): String = text.replace(ENTITY) { match ->
    val body = match.groupValues[1]
    val code = when {
        body.startsWith("#x", ignoreCase = true) -> body.drop(2).toIntOrNull(16)
        body.startsWith("#") -> body.drop(1).toIntOrNull()
        else -> NAMED_ENTITIES[body]?.code
    } ?: return@replace match.value
    when (code) {
        // Halves of a character outside the basic range, no characters of their own.
        in 0xD800..0xDFFF -> match.value
        in 1..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> {
            val offset = code - 0x10000
            charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
        }
        else -> match.value
    }
}

/** For comparing names: Netflix and TMDB write capitals, quotes, dashes and spaces differently. Nothing else is evened out. */
internal fun comparableName(name: String): String =
    name.lowercase()
        .replace(SINGLE_QUOTES, "'")
        .replace(DOUBLE_QUOTES, "\"")
        .replace(DASHES, "-")
        .replace(WHITE_SPACE, " ")
        .trim()

/** Whether [name] is exactly the title's name, in the language it was loaded in or in its own. */
internal fun isSameName(name: String, title: String, originalName: String? = null): Boolean {
    val wanted = comparableName(name)
    return wanted.isNotEmpty() &&
        (comparableName(title) == wanted || originalName?.let(::comparableName) == wanted)
}

/** The kept list of films or of shows, already matched to TMDB. [readAt] is when the oldest answer in it was asked for. */
@Serializable
internal data class KeptNetflixTopTen(
    val readAt: Long,
    /** The names in it are in this language. */
    val language: String,
    val titles: List<KeptNetflixTitle>,
) {
    /** Null once the list is a day old: an old list must not pass for this week's. */
    fun itemsAt(now: Long, language: String): List<ServiceRowItem>? =
        titles.map(KeptNetflixTitle::toItem)
            .takeIf { it.isNotEmpty() && language == this.language && now - readAt in 0 until NETFLIX_TOP_TEN_AGE_MS }
}

@Serializable
internal data class KeptNetflixTitle(
    val rank: Int,
    val season: Int? = null,
    val id: String,
    val type: String,
    val name: String,
    val poster: String? = null,
    val banner: String? = null,
    val description: String? = null,
    val releaseInfo: String? = null,
    val rawReleaseDate: String? = null,
    val rating: String? = null,
) {
    fun toItem() = ServiceRowItem(
        title = MetaPreview(
            id = id,
            type = type,
            name = name,
            poster = poster,
            banner = banner,
            description = description,
            releaseInfo = releaseInfo,
            rawReleaseDate = rawReleaseDate,
            imdbRating = rating,
        ),
        rank = rank,
        season = season,
    )
}

internal fun ServiceRowItem.toKeptNetflixTitle(): KeptNetflixTitle? = rank?.let { rank ->
    KeptNetflixTitle(
        rank = rank,
        season = season,
        id = title.id,
        type = title.type,
        name = title.name,
        poster = title.poster,
        banner = title.banner,
        description = title.description,
        releaseInfo = title.releaseInfo,
        rawReleaseDate = title.rawReleaseDate,
        rating = title.imdbRating,
    )
}

/** Keeps both lists across restarts. They are public and the same for everyone, so all profiles share them. */
internal object NetflixTopTenStore {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(mediaType: TmdbCollectionMediaType): KeptNetflixTopTen? =
        NetflixTopTenStorage.loadPayload(mediaType.value)?.let { payload ->
            runCatching { json.decodeFromString<KeptNetflixTopTen>(payload) }.getOrNull()
        }

    fun save(mediaType: TmdbCollectionMediaType, list: KeptNetflixTopTen) =
        NetflixTopTenStorage.savePayload(mediaType.value, json.encodeToString(KeptNetflixTopTen.serializer(), list))
}

internal const val NETFLIX_TOP_TEN_AGE_MS = 24L * 60L * 60L * 1000L

private const val TITLE_CELL = "data-uia=\"top10-table-row-title\""
private const val MIN_ENTRIES = 5
private const val MAX_ENTRIES = 10
private val RANK = Regex("""<span\b[^>]*\bclass="[^"]*\brank\b[^"]*"[^>]*>\s*(\d{1,2})\s*</span>""")
private val TAG = Regex("<[^>]*>")
private val SEASON = Regex(""":\s*Season\s+(\d+)\s*$""", RegexOption.IGNORE_CASE)
private val LIMITED_SERIES = Regex(""":\s*Limited Series\s*$""", RegexOption.IGNORE_CASE)
private val ENTITY = Regex("""&(#[xX][0-9a-fA-F]{1,6}|#\d{1,7}|[a-zA-Z]+);""")
private val SINGLE_QUOTES = Regex("[\u2018\u2019\u201A\u201B\u2032\u00B4`]")
private val DOUBLE_QUOTES = Regex("[\u201C\u201D\u201E\u201F\u2033\u00AB\u00BB]")
private val DASHES = Regex("[\u2010-\u2015\u2212]")
private val WHITE_SPACE = Regex("[\\s\u00A0\u2000-\u200B\u202F\u3000]+")

private val NAMED_ENTITIES: Map<String, Char> = mapOf(
    "amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'', "nbsp" to '\u00A0',
    "lsquo" to '\u2018', "rsquo" to '\u2019', "ldquo" to '\u201C', "rdquo" to '\u201D',
    "ndash" to '\u2013', "mdash" to '\u2014', "hellip" to '\u2026', "middot" to '\u00B7', "bull" to '\u2022',
    "iexcl" to '\u00A1', "iquest" to '\u00BF', "deg" to '\u00B0', "reg" to '\u00AE', "trade" to '\u2122',
    "Agrave" to 'À', "Aacute" to 'Á', "Acirc" to 'Â', "Atilde" to 'Ã', "Auml" to 'Ä', "Aring" to 'Å', "AElig" to 'Æ',
    "Ccedil" to 'Ç', "Egrave" to 'È', "Eacute" to 'É', "Ecirc" to 'Ê', "Euml" to 'Ë', "Igrave" to 'Ì', "Iacute" to 'Í',
    "Icirc" to 'Î', "Iuml" to 'Ï', "Ntilde" to 'Ñ', "Ograve" to 'Ò', "Oacute" to 'Ó', "Ocirc" to 'Ô', "Otilde" to 'Õ',
    "Ouml" to 'Ö', "Oslash" to 'Ø', "Ugrave" to 'Ù', "Uacute" to 'Ú', "Ucirc" to 'Û', "Uuml" to 'Ü', "szlig" to 'ß',
    "agrave" to 'à', "aacute" to 'á', "acirc" to 'â', "atilde" to 'ã', "auml" to 'ä', "aring" to 'å', "aelig" to 'æ',
    "ccedil" to 'ç', "egrave" to 'è', "eacute" to 'é', "ecirc" to 'ê', "euml" to 'ë', "igrave" to 'ì', "iacute" to 'í',
    "icirc" to 'î', "iuml" to 'ï', "ntilde" to 'ñ', "ograve" to 'ò', "oacute" to 'ó', "ocirc" to 'ô', "otilde" to 'õ',
    "ouml" to 'ö', "oslash" to 'ø', "ugrave" to 'ù', "uacute" to 'ú', "ucirc" to 'û', "uuml" to 'ü', "yuml" to 'ÿ',
)
