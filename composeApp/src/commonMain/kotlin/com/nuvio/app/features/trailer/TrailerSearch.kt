package com.nuvio.app.features.trailer

import com.nuvio.app.features.livetv.sports.SportsAccents
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs

/** The title a trailer is searched for on YouTube when none of TMDB's can be played. */
internal data class TrailerTitle(
    val name: String,
    val originalName: String? = null,
    /** Of the first release; null: not known, which makes the choice stricter. */
    val year: Int? = null,
    /** The streaming service whose page shows it. */
    val service: String? = null,
)

/** One video of YouTube's answer to a search. */
internal data class TrailerVideo(
    val id: String,
    val title: String,
    val channel: String,
    /** Null for one that is live or has no length yet. */
    val seconds: Int?,
)

internal fun trailerQuery(title: TrailerTitle): String =
    listOfNotNull(title.name.trim(), title.year?.toString(), "official trailer").joinToString(" ")

/** The first four digits in [date], such as "2008-05-01" or "2008-2013". */
internal fun yearOf(date: String?): Int? =
    date?.let { YEAR.find(it) }?.value?.toIntOrNull()

/** The videos of YouTube's answer to a search, in its order. Null when [body] isn't one. */
internal fun parseTrailerSearch(body: String): List<TrailerVideo>? {
    val answer = runCatching { searchJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    val contents = answer["contents"] ?: return null
    val found = mutableListOf<TrailerVideo>()
    fun visit(element: JsonElement, depth: Int) {
        if (depth > MAX_DEPTH || found.size >= MAX_VIDEOS) return
        when (element) {
            is JsonArray -> element.forEach { visit(it, depth + 1) }
            is JsonObject -> {
                val video = element["videoRenderer"] as? JsonObject
                if (video == null) element.values.forEach { visit(it, depth + 1) } else video.asTrailerVideo()?.let(found::add)
            }
            else -> Unit
        }
    }
    visit(contents, 0)
    return found
}

private fun JsonObject.asTrailerVideo(): TrailerVideo? {
    val id = (this["videoId"] as? JsonPrimitive)?.content?.takeIf(VIDEO_ID::matches) ?: return null
    // A live video has no length, one that is still to come may tell of an event.
    val seconds = if ("upcomingEventData" in this) null else secondsOf(text("lengthText"))
    return TrailerVideo(id, title = text("title"), channel = text("ownerText").ifEmpty { text("longBylineText") }, seconds = seconds)
}

/** YouTube gives a text either whole or in pieces. */
private fun JsonObject.text(key: String): String {
    val text = this[key] as? JsonObject ?: return ""
    (text["simpleText"] as? JsonPrimitive)?.let { return it.content }
    return (text["runs"] as? JsonArray).orEmpty()
        .joinToString("") { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.content.orEmpty() }
}

/** "2:16" or "1:02:03" in seconds. */
internal fun secondsOf(length: String): Int? {
    val parts = length.trim().split(':').map { part -> part.toIntOrNull()?.takeIf { it >= 0 } ?: return null }
    return if (parts.size in 2..3) parts.fold(0) { sum, part -> sum * 60 + part } else null
}

/**
 * Those of [videos] that are surely a trailer of [title], those that name its year first, else in YouTube's order. When one
 * of them belongs to a namesake of another year, one without a year may too: then only those that name the year are left.
 */
internal fun chooseTrailerVideos(videos: List<TrailerVideo>, title: TrailerTitle): List<TrailerVideo> {
    val hasNamesake = videos.any { it.isOfNamesake(title) }
    return videos.mapNotNull { video -> trailerFit(video, title)?.let { video to it } }
        .filter { (_, fit) -> !hasNamesake || fit == TrailerFit.WITH_YEAR }
        .sortedBy { (_, fit) -> fit.ordinal }
        .map { (video, _) -> video }
        .distinctBy { it.id }
}

/**
 * Nothing but the year it names is wrong, and by [NAMESAKE_YEARS] or more. When the year of [title] isn't known, nothing says
 * which one is the other.
 */
private fun TrailerVideo.isOfNamesake(title: TrailerTitle): Boolean {
    // One that fits may have a year in its name, such as "Blade Runner 2049".
    if (title.year == null || trailerFit(this, title) != null) return false
    return titleWords(this.title).mapNotNull { word -> word.text.takeIf(YEAR::matches)?.toInt() }
        .any { year -> abs(year - title.year) >= NAMESAKE_YEARS && trailerFit(this, title.copy(year = year)) != null }
}

/** How sure it is. A film made anew has the same name and often the same studio, so the year tells more than those. */
internal enum class TrailerFit { WITH_YEAR, WITH_SERVICE, BY_NAME }

/**
 * Null unless [video] is surely a trailer of [title]: none is better than a wrong one. Its title has to begin with the
 * whole name, and between that and the word "trailer" only words like "official" may stand. So neither a sequel ("Name 2
 * Trailer"), nor a longer name ("Name: The Return"), nor a trailer about something else gets through.
 */
internal fun trailerFit(video: TrailerVideo, title: TrailerTitle): TrailerFit? {
    if (video.seconds == null || video.seconds !in TRAILER_SECONDS) return null
    val words = titleWords(video.title)
    val names = listOfNotNull(title.name, title.originalName)
        .map { name -> titleWords(name).map { it.text } }
        .filter { it.isNotEmpty() }
        .distinct()
        .sortedByDescending { it.size }
    val name = names.firstOrNull { words.has(it, at = 0) } ?: return null
    var at = name.size
    names.firstOrNull { it != name && words.has(it, at) }?.let { at += it.size }
    val rest = words.drop(at)
    val service = title.service?.let { service -> titleWords(service).map { it.text } }.orEmpty()

    // What it says about itself, anywhere after the name.
    val channel = titleWords(video.channel)
    if (rest.any { it.text in OTHER_KINDS } || UNSAFE_CHANNELS.any(channel::hasAnywhere)) return null
    if (rest.indices.any { rest.isOtherPart(it) }) return null
    val years = rest.mapNotNull { word -> word.text.takeIf(YEAR::matches)?.toInt() }
    if (years.any { it != title.year }) return null

    fun isExplained(at: Int): Boolean {
        val word = rest[at].text
        return word in PLAIN_WORDS || word in service || YEAR.matches(word) ||
            // Only the first season or part is left here.
            word in PART_WORDS || SEASON.matches(word) || (at > 0 && rest[at - 1].text in PART_WORDS)
    }
    var end = 0
    while (rest.trailerWordsAt(end) == 0) {
        if (end >= rest.size || !isExplained(end)) return null
        end++
    }
    end += rest.trailerWordsAt(end)
    // Up to the next part of the title, as in "Trailer #2" or "Trailer HD"; after that come actors and channels.
    while (end < rest.size && !rest[end].beginsPart) {
        val isNumber = rest[end].text.length <= 2 && rest[end].text.all { it in '0'..'9' }
        if (!isNumber && !isExplained(end)) return null
        end++
    }

    val hasYear = title.year != null && title.year in years
    val hasService = service.isNotEmpty() && (rest.hasAnywhere(service) || channel.hasAnywhere(service))
    val isCommonName = name.filterNot { it in ARTICLES }.size <= 1
    if ((title.year == null && !hasService) || (isCommonName && !hasYear && !hasService)) return null
    return when {
        hasYear -> TrailerFit.WITH_YEAR
        hasService -> TrailerFit.WITH_SERVICE
        else -> TrailerFit.BY_NAME
    }
}

/** [beginsPart]: something like "|", "(" or " - " stands before it. */
internal data class TitleWord(val text: String, val beginsPart: Boolean)

/** The words of [title] without case, accents, apostrophes and other signs. */
internal fun titleWords(title: String): List<TitleWord> {
    val words = mutableListOf<TitleWord>()
    val word = StringBuilder()
    var beginsPart = false
    fun endWord() {
        if (word.isEmpty()) return
        words += TitleWord(word.toString(), beginsPart)
        word.clear()
        beginsPart = false
    }
    val plain = SportsAccents.fold(title).lowercase()
    plain.forEachIndexed { i, sign ->
        when {
            // Accents that stand for themselves, and apostrophes: "Schitt's" and "Schitts" are the same.
            sign in '\u0300'..'\u036f' || sign in APOSTROPHES -> Unit
            sign.isLetterOrDigit() -> word.append(sign)
            sign == '&' -> {
                endWord()
                word.append("and")
                endWord()
            }
            else -> {
                endWord()
                val isHyphen = sign == '-' && plain.getOrNull(i - 1)?.isLetterOrDigit() == true &&
                    plain.getOrNull(i + 1)?.isLetterOrDigit() == true
                if (sign in PART_SIGNS && !isHyphen) beginsPart = true
            }
        }
    }
    endWord()
    return words
}

private fun List<TitleWord>.has(wanted: List<String>, at: Int): Boolean =
    at + wanted.size <= size && wanted.indices.all { this[at + it].text == wanted[it] }

private fun List<TitleWord>.hasAnywhere(wanted: List<String>): Boolean =
    wanted.isNotEmpty() && indices.any { has(wanted, it) }

/** How many words from [at] on say "trailer"; 0: none. */
private fun List<TitleWord>.trailerWordsAt(at: Int): Int = when {
    at >= size -> 0
    this[at].text in TRAILER_WORDS -> 1
    this[at].text == "bande" && getOrNull(at + 1)?.text == "annonce" -> 2
    else -> 0
}

/** "Season 3", "Part Two" or "S2": a trailer of that and not of the title. The first one is the title's own. */
private fun List<TitleWord>.isOtherPart(at: Int): Boolean {
    val word = this[at].text
    if (word in PART_WORDS) return getOrNull(at + 1)?.text !in FIRST_WORDS
    val season = SEASON.matchEntire(word)?.groupValues?.get(1) ?: return false
    return season.toInt() != 1
}

private const val MAX_DEPTH = 24
private const val MAX_VIDEOS = 30

/** The next year may be the same film: first at a festival, then in the cinemas, or later in the US. */
private const val NAMESAKE_YEARS = 2 // was 1
private val TRAILER_SECONDS = 45..240
private val YEAR = Regex("(?:19|20)[0-9]{2}")
private val SEASON = Regex("s([0-9]{1,2})(?:e[0-9]{1,3})?")
private val VIDEO_ID = Regex("[a-zA-Z0-9_-]{11}")
private val searchJson = Json { ignoreUnknownKeys = true }

private const val APOSTROPHES = "'’‘`´ʼ"
private const val PART_SIGNS = "|-–—:()[]{}•·~/,;\"“”"
private val ARTICLES = setOf("the", "a", "an", "der", "die", "das", "le", "la", "les", "el", "los", "las", "il", "lo")
private val FIRST_WORDS = setOf("1", "one", "i", "01")
private val PART_WORDS = setOf(
    "season", "seasons", "staffel", "saison", "temporada", "stagione", "sezon", "seizoen", "part", "parte", "partie", "teil",
    "chapter", "chapitre", "capitulo", "kapitel", "volume", "vol", "episode", "episodes", "folge",
)

private val TRAILER_WORDS = setOf(
    "trailer", "trailers", "filmtrailer", "kinotrailer", "serientrailer", "zwiastun", "bandeannonce", "fragman", "avance",
    "traileri", "upoutavka", "elozetes", "予告", "予告編", "예고편", "预告", "预告片", "預告",
)

/** What may stand next to "trailer" without making it another title's. No "movie" or "series": those are titles of their own. */
private val PLAIN_WORDS = setOf(
    "official", "oficial", "oficjalny", "officiel", "officielle", "offizieller", "offizielle", "ufficiale", "officiele", "resmi",
    "new", "final", "main", "first", "original", "theatrical", "international", "exclusive", "teaser", "us", "uk",
    "english", "deutsch", "german", "polski", "espanol", "italiano", "francais", "vo", "vf", "vostfr", "ov", "omu",
    "subtitled", "dubbed", "hd", "uhd", "4k", "1080p", "2160p",
)

/** Whatever has one of these after its name isn't the title's own trailer. */
private val OTHER_KINDS = setOf(
    "reaction", "reactions", "reacts", "react", "review", "reviews", "concept", "fan", "fanmade", "unofficial",
    "parody", "spoof", "sweded", "honest", "breakdown", "explained", "analysis", "recap", "news", "ai", "remix", "mashup",
    "recut", "remake", "leaked", "leak", "rumor", "rumors", "theory", "easter", "game", "gameplay", "videogame", "mod",
    "lego", "roblox", "minecraft", "fortnite", "song", "music", "soundtrack", "ost", "lyrics", "score", "clip", "clips",
    "scene", "scenes", "bloopers", "interview", "featurette", "making", "behind", "book", "audiobook", "musical", "stage",
    "trailermusic", "edit", "sequel", "prequel", "spinoff",
)

/** Known for trailers of films that don't exist, or by their own word. */
private val UNSAFE_CHANNELS =
    listOf(listOf("concept"), listOf("fan", "made"), listOf("fanmade"), listOf("parody"), listOf("screen", "culture"), listOf("kh", "studio"))
