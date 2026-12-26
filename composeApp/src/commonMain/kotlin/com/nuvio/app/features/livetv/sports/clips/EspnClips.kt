package com.nuvio.app.features.livetv.sports.clips

import com.nuvio.app.features.livetv.sports.JSONObject
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.objs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/*
 * ESPN's public NFL clips for Big plays, after the TV app's EspnClipFeed. The all-sports listing
 * holds at most 100 clips and on a busy day none of the NFL, so each game's own clips are read too;
 * a game in progress can have its clips in the listing only.
 */

private const val CLIPS_URL = "https://content.core.api.espn.com/v1/video/clips?limit=100"
private const val NFL_URL = "https://site.api.espn.com/apis/site/v2/sports/football/nfl"

/** ESPN's league id for the NFL in a clip's `categories[].leagueId`. */
private const val NFL_LEAGUE_ID = "28"

/**
 * `tracking.coverageType` of a single play, the one label kept: a whole game's highlight reel shows
 * the same plays again, and press conferences and talk are no plays. The reels carry several labels,
 * so naming those would miss one.
 */
private const val ONE_PLAY = "OnePlay"

/** A second sign of a reel, in the listing's `editorialindicator` category. */
private const val FULL_HIGHLIGHT = "Full Highlight"

/** An NFL week has at most 16 games. */
internal const val CLIP_GAMES_MAX = 16

/** "DEN @ PIT" is 9 characters; a longer label is left out, not cut. */
internal const val CLIP_GAME_LABEL_MAX = 20

/** Clips older than this are not played (from either list). */
internal const val CLIP_MAX_AGE_MS = 48L * 60 * 60_000

/** A game that began longer ago has no clip young enough left: 48 hours, and 6 for the game itself. */
internal const val CLIP_GAME_MAX_AGE_MS = 54L * 60 * 60_000

/** One short clip. */
internal data class Clip(
    val id: String,
    /** ESPN's event id; null when the clip names no game. */
    val gameId: String?,
    /** Often says what happened, so it is never shown with Hide scores on. */
    val headline: String,
    /** The HLS stream, else the MP4 file. */
    val url: String,
    val publishedMs: Long?,
    val expiresMs: Long? = null,
    /** The game as the scoreboard writes it ("DEN @ PIT"). */
    val gameLabel: String? = null,
    /** The listing names the play this clip shows. */
    val namesPlay: Boolean = false,
) {
    fun playable(nowMs: Long): Boolean =
        (expiresMs == null || expiresMs > nowMs) && (publishedMs == null || nowMs - publishedMs <= CLIP_MAX_AGE_MS)
}

/** A game whose clips are read: in progress, or over. */
internal data class ClipGame(val id: String, val live: Boolean, val startMs: Long?, val label: String?)

internal fun JSONObject.clipText(key: String): String? =
    optString(key).takeIf { !isNull(key) && it.isNotBlank() }

/** Only web addresses reach the player. */
internal fun webLink(text: String?): String? =
    text?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

/** The fields the listing and a game's summary write the same way; null without a link to play. */
private fun clipOf(video: JSONObject, gameId: String?): Clip? {
    val id = video.clipText("id") ?: return null
    if (video.optJSONObject("tracking")?.clipText("coverageType") != ONE_PLAY) return null
    val source = video.optJSONObject("links")?.optJSONObject("source")
    val hls = source?.optJSONObject("HLS")
    val url = webLink(hls?.optJSONObject("HD")?.clipText("href"))
        ?: webLink(hls?.clipText("href"))
        ?: webLink(source?.clipText("href"))
        ?: return null
    return Clip(
        id = id,
        gameId = gameId,
        headline = video.clipText("headline") ?: video.clipText("title") ?: "",
        url = url,
        publishedMs = SportsDates.parseIso(video.clipText("originalPublishDate")),
        expiresMs = SportsDates.parseIso(video.optJSONObject("timeRestrictions")?.clipText("expirationDate")),
        namesPlay = video.optJSONArray("plays").objs().any { it.clipText("id") != null },
    )
}

/** The NFL single plays of the all-sports listing; null when [body] is not the listing. */
internal fun parseClipListing(body: String, nowMs: Long): List<Clip>? {
    val videos = runCatching { JSONObject(body) }.getOrNull()?.optJSONArray("videos") ?: return null
    return videos.objs().mapNotNull { video ->
        val categories = video.optJSONArray("categories").objs()
        val nfl = categories.any { it.clipText("leagueId") == NFL_LEAGUE_ID }
        val reel = categories.any {
            it.clipText("type") == "editorialindicator" && it.clipText("description")?.contains(FULL_HIGHLIGHT, ignoreCase = true) == true
        }
        if (!nfl || reel) null else clipOf(video, video.clipText("gameId"))?.takeIf { it.playable(nowMs) }
    }.distinctBy { it.id }
}

/**
 * The single plays of one game's summary. Null when [body] has no `videos` list: every real summary
 * has one, so that is a failed read and must not replace the clips of a good one.
 */
internal fun parseSummaryClips(body: String, gameId: String, nowMs: Long): List<Clip>? {
    val videos = runCatching { JSONObject(body) }.getOrNull()?.optJSONArray("videos") ?: return null
    return videos.objs().mapNotNull { video -> clipOf(video, gameId)?.takeIf { it.playable(nowMs) } }.distinctBy { it.id }
}

/**
 * The week's games that can have clips, in the playlist's order: in progress first, then the finished
 * ones, the latest kick-off first. Null when [body] is not a scoreboard.
 */
internal fun parseClipGames(body: String, nowMs: Long): List<ClipGame>? {
    val events = runCatching { JSONObject(body) }.getOrNull()?.optJSONArray("events") ?: return null
    return events.objs().mapNotNull { event ->
        // The id goes into an address.
        val id = event.clipText("id")?.takeIf { text -> text.length <= 20 && text.all { it in '0'..'9' } } ?: return@mapNotNull null
        val status = event.optJSONObject("status") ?: event.optJSONArray("competitions")?.optJSONObject(0)?.optJSONObject("status")
        val live = when (status?.optJSONObject("type")?.clipText("state")) {
            "in" -> true
            "post" -> false
            else -> return@mapNotNull null
        }
        val start = SportsDates.parseIso(event.clipText("date"))
        if (!live && start != null && nowMs - start > CLIP_GAME_MAX_AGE_MS) return@mapNotNull null
        ClipGame(id, live, start, event.clipText("shortName")?.trim()?.takeIf { it.length <= CLIP_GAME_LABEL_MAX })
    }.distinctBy { it.id }.sortedWith(CLIP_GAME_ORDER).take(CLIP_GAMES_MAX)
}

private val CLIP_GAME_ORDER: Comparator<ClipGame> =
    compareBy<ClipGame> { if (it.live) 0 else 1 }.thenByDescending { it.startMs ?: Long.MIN_VALUE }

/**
 * One playlist, game by game: [games] in their order, then other games (the one with the newest clip
 * first), then clips without a game. Within a game the oldest clip comes first, as the plays
 * happened. A clip in two lists is kept once, from the earlier list; the same address is not played twice.
 */
internal fun mergeClips(sources: List<List<Clip>>, nowMs: Long, games: List<ClipGame> = emptyList()): List<Clip> {
    val byGame = sources.flatten().filter { it.playable(nowMs) }.distinctBy { it.id }.distinctBy { it.url }
        .groupBy { it.gameId }.toMutableMap()
    val ordered = ArrayList<Clip>()
    fun add(clips: List<Clip>?, label: String? = null) {
        clips?.sortedBy { it.publishedMs ?: Long.MAX_VALUE }?.mapTo(ordered) { if (label == null) it else it.copy(gameLabel = label) }
    }
    games.forEach { add(byGame.remove(it.id), it.label) }
    val noGame = byGame.remove(null)
    byGame.values.sortedByDescending { clips -> clips.maxOf { it.publishedMs ?: Long.MIN_VALUE } }.forEach { add(it) }
    add(noGame)
    return ordered
}

/**
 * Reads the listing and the week's scoreboard together, then the games' summaries: a summary is about
 * 650,000 characters, so four at once, and all of them within [SUMMARIES_BUDGET_MS]. What was read is
 * kept, so opening Big plays again asks little; a game that can't be read keeps its earlier clips.
 */
internal class EspnClips(
    private val get: suspend (url: String) -> String,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private class Copy(val game: ClipGame, val clips: List<Clip>, val readAtMs: Long)

    private val lock = Mutex()
    private var copies = emptyMap<String, Copy>()
    private var failedAtMs = emptyMap<String, Long>()

    /** Null when nothing at all could be read. */
    suspend fun read(nowMs: Long): List<Clip>? = lock.withLock {
        coroutineScope {
            val listing = async { fetch(CLIPS_URL, FIRST_READ_CAP_MS)?.let { parseClipListing(it, nowMs) } }
            val games = fetch("$NFL_URL/scoreboard", FIRST_READ_CAP_MS)?.let { parseClipGames(it, nowMs) }
            if (games != null) readGames(games, nowMs)
            val known = games ?: copies.values.map { it.game }.sortedWith(CLIP_GAME_ORDER)
            // A clip that names no play must at least belong to one of the week's games.
            val listed = listing.await()?.let { clips ->
                if (games == null) clips else clips.filter { clip -> clip.namesPlay || games.any { it.id == clip.gameId } }
            }
            val own = known.mapNotNull { copies[it.id]?.clips }
            if (listed == null && own.isEmpty() && games?.isEmpty() != true) null
            else mergeClips(listOf(listed.orEmpty()) + own, nowMs, known)
        }
    }

    private suspend fun readGames(games: List<ClipGame>, nowMs: Long) = coroutineScope {
        val ids = games.map { it.id }.toSet()
        copies = copies.filterKeys { it in ids }
        failedAtMs = failedAtMs.filterKeys { it in ids }
        val began = timeSource.markNow()
        val permits = Semaphore(SUMMARIES_AT_ONCE)
        val reads = games.filter { due(it, nowMs) }.map { game ->
            async {
                permits.withPermit {
                    val leftMs = SUMMARIES_BUDGET_MS - began.elapsedNow().inWholeMilliseconds
                    val clips = if (leftMs <= 0) null else fetch("$NFL_URL/summary?event=${game.id}", leftMs)
                        ?.let { parseSummaryClips(it, game.id, nowMs) }
                    // Out of time is not this game's failure: the next opening may ask it at once.
                    val failed = clips == null && began.elapsedNow() < SUMMARIES_BUDGET_MS.milliseconds
                    Triple(game, clips, failed)
                }
            }
        }.awaitAll()
        for ((game, clips, failed) in reads) {
            if (clips != null) {
                copies = copies + (game.id to Copy(game, clips, nowMs))
                failedAtMs = failedAtMs - game.id
            } else if (failed) {
                failedAtMs = failedAtMs + (game.id to nowMs)
            }
        }
    }

    private fun due(game: ClipGame, nowMs: Long): Boolean {
        failedAtMs[game.id]?.let { if (nowMs - it in 0 until FAILED_PAUSE_MS) return false }
        val copy = copies[game.id] ?: return true
        // A copy from while the game was on is read again soon after its end: clips still come after the whistle.
        val maxAge = if (!copy.game.live && !game.live) FINISHED_MAX_AGE_MS else LIVE_MAX_AGE_MS
        return nowMs - copy.readAtMs !in 0 until maxAge
    }

    /** The body, or null on any failure or after [capMs]. */
    private suspend fun fetch(url: String, capMs: Long): String? = try {
        withTimeoutOrNull(capMs) { get(url) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val FIRST_READ_CAP_MS = 10_000L
        const val SUMMARIES_BUDGET_MS = 5_000L
        const val SUMMARIES_AT_ONCE = 4
        const val LIVE_MAX_AGE_MS = 60_000L
        const val FINISHED_MAX_AGE_MS = 10 * 60_000L
        const val FAILED_PAUSE_MS = 30_000L
    }
}
