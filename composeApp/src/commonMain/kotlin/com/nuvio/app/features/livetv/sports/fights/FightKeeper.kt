package com.nuvio.app.features.livetv.sports.fights

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.JSONArray
import com.nuvio.app.features.livetv.sports.JSONObject
import com.nuvio.app.features.livetv.sports.objs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The events of a promotion on the phone. [readUntil]: up to when its feed was read without a gap, 0 for never. */
internal class KeptFights(val readUntil: Long, val events: List<FightEvent>) {
    companion object { val NONE = KeptFights(0L, emptyList()) }
}

/** The fights page's small files: the events of the last two months, so that no feed is asked for them twice. */
internal object FightKeeper {
    private val lock = Mutex()
    /** File name -> what it holds. */
    private val texts = HashMap<String, String>()

    fun feedFile(promotion: FightPromotion) = "fights_${promotion.key}.json"
    private fun seenFile(profile: Int, promotion: FightPromotion) = "fights_seen_${profile}_${promotion.key}.json"

    suspend fun load(name: String): KeptFights = lock.withLock { read(name) }

    suspend fun save(name: String, kept: KeptFights) = lock.withLock { write(name, kept) }

    /**
     * Remembers [listed], the events in this profile's TV guide and schedule files, as both only look ahead. The
     * result: those that have begun, also ones no longer listed.
     */
    suspend fun seen(profile: Int, promotion: FightPromotion, listed: List<FightEvent>): List<FightEvent> = withContext(Dispatchers.Default) {
        lock.withLock {
            val now = LiveTvClock.nowMs()
            val name = seenFile(profile, promotion)
            val all = keptFights(listed, read(name).events, now)
            write(name, KeptFights(now, all))
            all.filter { it.startMs <= now }
        }
    }

    private suspend fun read(name: String): KeptFights {
        val text = texts[name] ?: withContext(Dispatchers.IO) { runCatching { LiveTvFiles.readSmall(LiveTvDirs.SPORTS, name) }.getOrNull() }.orEmpty()
        texts[name] = text
        return decodeFights(text) ?: KeptFights.NONE
    }

    private suspend fun write(name: String, kept: KeptFights) {
        val text = encodeFights(kept)
        if (texts[name] == text) return
        texts[name] = text
        withContext(Dispatchers.IO) { runCatching { LiveTvFiles.writeSmall(LiveTvDirs.SPORTS, name, text) } }
    }
}

/** How far back the page goes. */
internal const val FIGHTS_BACK_MS = 62 * 86_400_000L
private const val MOST_KEPT = 60
/** Schedule files can hold a whole year ahead: those must not push out what was. */
private const val MOST_AHEAD_KEPT = 40

/**
 * What is worth a place on the phone, [fresh] before [saved]: the events that have begun, newest first. Of those the
 * public sources only name one at a time (or only ahead) the next coming ones too: by the time they are over nothing lists them.
 */
internal fun keptFights(fresh: List<FightEvent>, saved: List<FightEvent>, now: Long): List<FightEvent> {
    val (begun, ahead) = (fresh + saved).distinctBy { it.id }
        .filter { it.state != GameState.OFF && it.startMs >= now - FIGHTS_BACK_MS && (it.startMs <= now || (it.promotion.usesGuide && !it.fromGuide)) }
        .partition { it.startMs <= now }
    return begun.sortedWith(compareByDescending<FightEvent> { it.startMs }.thenBy { it.id }).take(MOST_KEPT) +
        ahead.sortedWith(compareBy<FightEvent>({ it.startMs }, { it.id })).take(MOST_AHEAD_KEPT)
}

// ------------------------------------------------------------------ the file

private const val FORMAT = 1

internal fun encodeFights(kept: KeptFights): String = JSONObject()
    .put("format", FORMAT).put("until", kept.readUntil).put("events", JSONArray(kept.events.map { encode(it) })).toElement().toString()

/** Null when [text] isn't such a file. An event that can't be read is left out. */
internal fun decodeFights(text: String): KeptFights? {
    if (text.isBlank()) return null
    val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
    if (root.optInt("format") != FORMAT) return null
    return KeptFights(root.optLong("until"), root.optJSONArray("events").objs().mapNotNull { o -> runCatching { decodeEvent(o) }.getOrNull() })
}

private fun encode(e: FightEvent): JSONObject = JSONObject()
    .put("id", e.id).put("promotion", e.promotion.name).put("title", e.title).put("start", e.startMs).put("end", e.endMs)
    .put("hasTime", e.hasTime).put("state", e.state.name).put("postponed", e.postponed).put("place", e.place)
    .put("description", e.description).put("result", e.result).put("fromGuide", e.fromGuide)
    .put("broadcasts", e.broadcasts).put("sportsId", e.sportsId).put("bouts", JSONArray(e.bouts.map { encode(it) }))

private fun encode(b: FightBout): JSONObject = JSONObject()
    .put("id", b.id).put("weight", b.weight).put("first", encode(b.first)).put("second", encode(b.second))
    .put("state", b.state.name).put("postponed", b.postponed).put("method", b.method?.name).put("round", b.round).put("clock", b.clock)

private fun encode(f: Fighter): JSONObject = JSONObject()
    .put("name", f.name).put("photo", f.photo).put("flag", f.flag).put("record", f.record).put("winner", f.winner)

private fun JSONObject.textOrNull(key: String): String? = optString(key).ifEmpty { null }

private fun decodeEvent(o: JSONObject): FightEvent = FightEvent(
    id = o.getString("id"), promotion = FightPromotion.valueOf(o.getString("promotion")), title = o.getString("title"),
    startMs = o.optLong("start"), endMs = o.optLong("end"), hasTime = o.optBoolean("hasTime"), state = GameState.valueOf(o.getString("state")),
    postponed = o.optBoolean("postponed"), place = o.textOrNull("place"), bouts = o.optJSONArray("bouts").objs().map { decodeBout(it) },
    description = o.textOrNull("description"), result = o.textOrNull("result"), fromGuide = o.optBoolean("fromGuide"),
    broadcasts = o.optJSONArray("broadcasts").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) } },
    sportsId = o.textOrNull("sportsId"),
)

private fun decodeBout(o: JSONObject): FightBout = FightBout(
    id = o.getString("id"), weight = o.textOrNull("weight"), first = decodeFighter(o.getJSONObject("first")), second = decodeFighter(o.getJSONObject("second")),
    state = GameState.valueOf(o.getString("state")), postponed = o.optBoolean("postponed"),
    method = o.textOrNull("method")?.let { name -> FightMethod.entries.firstOrNull { it.name == name } },
    round = if (o.has("round")) o.optInt("round") else null, clock = o.textOrNull("clock"),
)

private fun decodeFighter(o: JSONObject): Fighter =
    Fighter(o.textOrNull("name"), o.textOrNull("photo"), o.textOrNull("flag"), o.textOrNull("record"), o.optBoolean("winner"))
