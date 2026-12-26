package com.nuvio.app.features.livetv.sports.clips

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.JSONObject
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsPlatform
import com.nuvio.app.features.livetv.sports.objs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * An optional clip list of the viewer's own, read before the public clips:
 * {"format": 1, "generated": ISO time, "checked": ISO time or null, "clips": [{"id", "gameId",
 * "headline", "published": ISO time, "video", "videoMp4"?, "game"?}]}
 */

private const val OWN_LIST_FORMAT = 1

/** The longest wait for the own list before the public clips are read. */
private const val OWN_LIST_CAP_MS = 3_500L

/** An own list not checked for this long may have stopped: the public clips are read too and go first. */
private const val OWN_LIST_STALE_MS = 60 * 60_000L

/** [ageFromMs]: when the list was last checked, else last changed; null when it doesn't say. */
internal class OwnClipList(val ageFromMs: Long?, val clips: List<Clip>) {
    fun stale(nowMs: Long): Boolean = ageFromMs == null || nowMs - ageFromMs > OWN_LIST_STALE_MS
}

/** Null when [body] is not a list in the known format. A clip needs an id, a link and a time. */
internal fun parseOwnClipList(body: String, nowMs: Long): OwnClipList? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    if (root.optInt("format") != OWN_LIST_FORMAT) return null
    val entries = root.optJSONArray("clips") ?: return null
    val clips = entries.objs().mapNotNull { entry ->
        val video = webLink(entry.clipText("video"))
        val stream = video?.takeIf { it.substringBefore('#').substringBefore('?').endsWith(".m3u8", ignoreCase = true) }
        Clip(
            id = entry.clipText("id") ?: return@mapNotNull null,
            gameId = entry.clipText("gameId"),
            headline = entry.clipText("headline") ?: "",
            url = stream ?: webLink(entry.clipText("videoMp4")) ?: video ?: return@mapNotNull null,
            publishedMs = SportsDates.parseIso(entry.clipText("published")) ?: return@mapNotNull null,
            gameLabel = entry.clipText("game")?.trim()?.takeIf { it.length <= CLIP_GAME_LABEL_MAX },
        ).takeIf { it.playable(nowMs) }
    }
    val age = SportsDates.parseIso(root.clipText("checked")) ?: SportsDates.parseIso(root.clipText("generated"))
    return OwnClipList(age, clips)
}

/**
 * The playlist: the own list ([readOwn], null without an address) when it has clips and is fresh;
 * a stale one after the public clips; the public clips alone otherwise. Any failure of the own list
 * is silent. Null when nothing could be read.
 */
internal suspend fun readBigPlays(
    nowMs: Long,
    readOwn: (suspend () -> String)?,
    readPublic: suspend () -> List<Clip>?,
): List<Clip>? {
    val body = try {
        readOwn?.let { withTimeoutOrNull(OWN_LIST_CAP_MS) { it() } }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
    val list = body?.let { parseOwnClipList(it, nowMs) }
    val own = mergeClips(listOf(list?.clips.orEmpty()), nowMs)
    if (list != null && own.isNotEmpty() && !list.stale(nowMs)) return own
    val espn = readPublic()
    if (own.isEmpty()) return espn ?: if (list != null) emptyList() else null
    return (espn.orEmpty() + own).distinctBy { it.id }.distinctBy { it.url }
}

/** The clips of Big plays. */
internal object BigPlays {
    private val espn = EspnClips(get = { SportsPlatform.get(it) })

    suspend fun load(): List<Clip>? = withContext(Dispatchers.Default) {
        val address = OwnClipListAddress.read()
        val now = LiveTvClock.nowMs()
        readBigPlays(now, if (address.isEmpty()) null else suspend { SportsPlatform.get(address) }) { espn.read(now) }
    }
}

/**
 * Where the own list is, "" without one. Kept in a small file of its own: the Live TV preferences
 * go into the setup file, sharing and sync, and this address stays on the phone. Never log it.
 */
internal object OwnClipListAddress {
    private const val FILE = "own_clip_list.txt"
    private const val MAX_LENGTH = 2_000

    fun read(): String = runCatching { LiveTvFiles.readSmall(LiveTvDirs.STATE, FILE) }.getOrNull()?.trim().orEmpty()

    /** False when the phone didn't keep it. [address] comes from [clean]. */
    fun write(address: String): Boolean = runCatching {
        if (address.isEmpty()) LiveTvFiles.delete(LiveTvDirs.STATE, FILE) else LiveTvFiles.writeSmall(LiveTvDirs.STATE, FILE, address)
        read() == address
    }.getOrDefault(false)

    /** [text] as it is saved: "" for none, null when it is not a web address. */
    fun clean(text: String): String? {
        val address = text.trim()
        if (address.isEmpty()) return ""
        val host = webLink(address)?.substringAfter("://")?.takeWhile { it != '/' && it != '?' && it != '#' }
        return address.takeIf { !host.isNullOrEmpty() && it.length <= MAX_LENGTH && it.none(Char::isWhitespace) }
    }
}
