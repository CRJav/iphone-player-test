package com.nuvio.app.features.livetv.sports.fights

import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.FeedError
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.JSONObject
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsPlatform
import com.nuvio.app.features.livetv.sports.objs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A promotion's events as last read. */
internal class FightsRead(val events: List<FightEvent>, val readAt: Long, val nextAt: Long)

/**
 * The fights page's own requests: UFC and PFL from ESPN's scoreboard, boxing and WWE from
 * TheSportsDB's free address (its last and its next event). Nothing is asked by itself: the page
 * calls [read] while it is open, for the promotion that shows, one request after the other. What is
 * over is read once and stays on the phone (see [FightKeeper]).
 */
internal object FightFeed {
    private const val ESPN = "https://site.api.espn.com/apis/site/v2/sports/"
    /** 123 is the key TheSportsDB gives everyone. */
    private const val SPORTSDB = "https://www.thesportsdb.com/api/v1/json/123/"
    private const val DAY_MS = 86_400_000L

    private val _kept = MutableStateFlow<Map<FightPromotion, FightsRead>>(emptyMap())
    val kept: StateFlow<Map<FightPromotion, FightsRead>> = _kept.asStateFlow()
    private val lock = Mutex()

    /** Event id -> when its missing result was last asked for. */
    private val resultAskedAt = HashMap<String, Long>()

    /** Reads [promotion] unless what's kept is recent. False: it didn't work, or only in part. */
    suspend fun read(promotion: FightPromotion): Boolean = lock.withLock {
        val now = LiveTvClock.nowMs()
        // A clock that was set back doesn't keep it for ever.
        _kept.value[promotion]?.let { if (now in it.readAt until it.nextAt) return true }
        withContext(Dispatchers.Default) {
            val file = FightKeeper.feedFile(promotion)
            val saved = FightKeeper.load(file)
            // What the phone has shows at once; it counts as due.
            if (promotion !in _kept.value) saved.events.filter { it.startMs <= now }.takeIf { it.isNotEmpty() }?.let { events ->
                _kept.update { it + (promotion to FightsRead(events, now, now)) }
            }
            val events = ArrayList<FightEvent>()
            var answers = 0
            suspend fun ask(read: suspend () -> List<FightEvent>): Boolean = try {
                events += read()
                answers++
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }

            val current: Boolean
            var past = true
            if (promotion.usesGuide) {
                val league = if (promotion == FightPromotion.WWE) 4444 else 4445
                past = ask { parseSportsDb(SportsPlatform.get("${SPORTSDB}eventspastleague.php?id=$league"), promotion) }
                current = ask { parseSportsDb(SportsPlatform.get("${SPORTSDB}eventsnextleague.php?id=$league"), promotion) }
            } else {
                current = ask { espn(promotion, now - RECENT_MS, now + (if (promotion == FightPromotion.PFL) 120 else 90) * DAY_MS, now) }
                historyFrom(saved.readUntil, now)?.let { from -> past = ask { espn(promotion, from, now - RECENT_MS, now) } }
            }
            val worked = current && past
            if (answers > 0) {
                // A later opening asks for a result that was still missing: not again and again while the page is open.
                missingResults(keptFights(events, saved.events, now), events, now)
                    .filter { now - (resultAskedAt[it.id] ?: 0L) !in 0L until RESULT_AGAIN_MS }.take(MOST_RESULTS)
                    .forEach { e ->
                        resultAskedAt[e.id] = now
                        val id = e.id.substringAfter(':')
                        ask {
                            if (promotion.usesGuide) parseSportsDb(SportsPlatform.get("${SPORTSDB}lookupevent.php?id=$id"), promotion)
                            else parseEspn(SportsPlatform.get("$ESPN${promotion.leagueId}/scoreboard?dates=${dayKeyOf(e)}"), promotion, now)
                        }
                    }
                // The last answer about an event is the newest.
                val fresh = events.asReversed().distinctBy { it.id }
                val kept = keptFights(fresh, saved.events, now)
                FightKeeper.save(file, KeptFights(if (worked) now else saved.readUntil, kept))
                // What didn't come this time stays as it was.
                val old = if (worked) emptyList() else _kept.value[promotion]?.events.orEmpty()
                val all = (fresh + old + kept.filter { it.startMs <= now }).distinctBy { it.id }
                _kept.update { it + (promotion to FightsRead(all, now, if (worked) nextFightRead(all, now) else now)) }
            }
            worked
        }
    }

    /** The days every reading asks for again. */
    private const val RECENT_MS = 3 * DAY_MS
    private const val RESULT_AGAIN_MS = 60 * 60_000L
    private const val MOST_RESULTS = 3

    /** ESPN's day of [e]. A date without a time is midnight on the phone: in Europe that is still the day before over there. */
    fun dayKeyOf(e: FightEvent): String =
        if (e.hasTime) SportsDates.dayKey(e.startMs) else SportsDates.localIsoDate(e.startMs).replace("-", "")

    /** From when on the past is missing, null when the phone has it all. [readUntil]: see [KeptFights]. */
    fun historyFrom(readUntil: Long, now: Long): Long? =
        if (readUntil in now - RECENT_MS..now) null
        // A day more: events are put under their American day. A clock set back starts over.
        else maxOf(now - FIGHTS_BACK_MS, if (readUntil > now) 0L else readUntil - RECENT_MS)

    /** The finished events of [kept] whose source still owes the result, and that [answered] didn't tell of. */
    fun missingResults(kept: List<FightEvent>, answered: List<FightEvent>, now: Long): List<FightEvent> {
        val told = answered.mapTo(HashSet()) { it.id }
        // TheSportsDB can call a show finished days before it writes how it went.
        fun unwritten(e: FightEvent) = e.promotion.usesGuide && e.state == GameState.POST && e.result == null && now - e.startMs < 7 * DAY_MS
        return kept.filter { (it.lacksResult(now) || unwritten(it)) && it.id !in told }
    }

    /** The events between two times: one question, or month by month when ESPN doesn't take a span of days. */
    private suspend fun espn(promotion: FightPromotion, from: Long, to: Long, now: Long): List<FightEvent> {
        val address = "$ESPN${promotion.leagueId}/scoreboard?dates="
        val raw = try {
            SportsPlatform.get("$address${SportsDates.dayKey(from)}-${SportsDates.dayKey(to)}")
        } catch (e: IllegalStateException) {
            // Cancelling is one of these too.
            if (e is CancellationException || e.message?.startsWith("HTTP 400") != true) throw e
            null
        }
        if (raw != null) return parseEspn(raw, promotion, now)
        return monthKeys(from, to).flatMap { parseEspn(SportsPlatform.get(address + it), promotion, now) }
    }

    /** "202612", "202701": every month from [from] to [to]. */
    fun monthKeys(from: Long, to: Long): List<String> =
        (generateSequence(from) { it + DAY_MS }.takeWhile { it < to } + to).map(SportsDates::monthKey).distinct().toList()

    // ------------------------------------------------------------------ ESPN

    fun parseEspn(raw: String, promotion: FightPromotion, now: Long): List<FightEvent> {
        val root = JSONObject(raw)
        if (!root.has("events")) throw FeedError("no events")
        return root.optJSONArray("events").objs().mapNotNull { e ->
            val id = e.text("id") ?: return@mapNotNull null
            val title = e.text("name") ?: e.text("shortName") ?: return@mapNotNull null
            val at = SportsDates.parseIso(e.text("date")) ?: return@mapNotNull null
            val fights = e.optJSONArray("competitions").objs()
            // A day without a time: midnight here of the day it is in the United States.
            val hasTime = fights.isEmpty() || fights.any { it.optBoolean("timeValid", true) }
            val key = SportsDates.dayKey(at)
            val start = if (hasTime) at else SportsDates.localDate(key.take(4).toInt(), key.substring(4, 6).toInt(), key.drop(6).toInt())
            val lastBout = fights.mapNotNull { SportsDates.parseIso(it.text("date")) }.maxOrNull() ?: at
            val end = if (lastBout > at) lastBout + 3_600_000L else start + usualLength(promotion)
            val (listed, postponed) = stateOf(e)
            // The feed has the main event last.
            val (off, planned) = fights.mapNotNull(::bout).reversed().partition { it.state == GameState.OFF }
            // Between two bouts the card is still on.
            val between = planned.any { it.state == GameState.POST } && planned.any { it.state == GameState.PRE } && now in start until end + 3 * 3_600_000L
            FightEvent(
                id = "espn:$id",
                promotion = promotion,
                title = title,
                startMs = start,
                endMs = end,
                hasTime = hasTime,
                state = if (listed != GameState.OFF && (between || planned.any { it.state == GameState.LIVE })) GameState.LIVE else listed,
                postponed = postponed,
                place = (e.optJSONArray("venues").objs().firstOrNull() ?: fights.firstNotNullOfOrNull { it.optJSONObject("venue") })?.let { v ->
                    listOfNotNull(v.text("fullName"), v.optJSONObject("address")?.text("city")).joinToString(", ").ifBlank { null }
                },
                bouts = planned + off,
                broadcasts = fights.flatMap { it.optJSONArray("broadcasts").objs() }
                    .flatMap { b -> b.optJSONArray("names").let { n -> if (n == null) emptyList() else (0 until n.length()).map { n.optString(it).trim() } } }
                    .filter { it.isNotEmpty() }.distinct(),
                sportsId = "espn:${promotion.leagueId}:$id",
            )
        }
    }

    /** Null when neither name is known. */
    private fun bout(c: JSONObject): FightBout? {
        val id = c.text("id") ?: return null
        val two = c.optJSONArray("competitors").objs().sortedBy { it.optInt("order", 9) }
        val first = fighter(two.getOrNull(0))
        val second = fighter(two.getOrNull(1))
        if (first.name == null && second.name == null) return null
        val (state, postponed) = stateOf(c)
        val over = state == GameState.POST
        val ending = if (!over) "" else c.optJSONArray("details").objs().firstNotNullOfOrNull { d ->
            d.optJSONObject("type")?.text("text")?.lowercase()?.takeIf { "winner" in it }
        }.orEmpty()
        val status = c.optJSONObject("status")
        return FightBout(
            id = id,
            weight = c.optJSONObject("type")?.text("abbreviation"),
            first = first,
            second = second,
            state = state,
            postponed = postponed,
            method = when {
                "submission" in ending -> FightMethod.SUBMISSION
                "ko" in ending -> FightMethod.KNOCKOUT
                "decision" in ending -> FightMethod.DECISION
                else -> null
            },
            round = status?.optInt("period", 0)?.takeIf { over && it > 0 },
            clock = status?.text("displayClock")?.takeIf { over },
        )
    }

    private val UNKNOWN = Regex("""(?i)^(?:opponent\s+)?(?:tba|tbd|tbc)$|^to be (?:announced|determined|confirmed)$""")

    private fun fighter(c: JSONObject?): Fighter {
        val athlete = c?.optJSONObject("athlete")
        val name = (athlete?.text("displayName") ?: athlete?.text("fullName"))?.takeIf { !UNKNOWN.matches(it) }
            ?: return Fighter(null, null, null, null, winner = false)
        val id = (c?.text("id") ?: athlete?.text("id"))?.takeIf { id -> id.all { it.isDigit() } }
        return Fighter(
            name = name,
            // The small copy: the full one is 7 times as large.
            photo = id?.let { "https://a.espncdn.com/combiner/i?img=/i/headshots/mma/players/full/$it.png&w=200&h=146" },
            flag = athlete?.optJSONObject("flag")?.text("href")?.takeIf { it.startsWith("https://") },
            record = c?.optJSONArray("records").objs().firstOrNull()?.text("summary"),
            winner = c?.optBoolean("winner", false) == true,
        )
    }

    /** The state, and whether OFF means postponed. ESPN gives a cancelled bout the state of a finished one. */
    private fun stateOf(o: JSONObject): Pair<GameState, Boolean> {
        val type = o.optJSONObject("status")?.optJSONObject("type")
        val name = type?.text("name").orEmpty().uppercase()
        return when {
            "POSTPONED" in name -> GameState.OFF to true
            "CANCEL" in name -> GameState.OFF to false
            type?.text("state") == "in" -> GameState.LIVE to false
            type?.text("state") == "post" -> GameState.POST to false
            else -> GameState.PRE to false
        }
    }

    // ------------------------------------------------------------------ TheSportsDB

    fun parseSportsDb(raw: String, promotion: FightPromotion): List<FightEvent> {
        val root = JSONObject(raw)
        // Null when there is no event.
        if (!root.has("events")) throw FeedError("no events")
        return root.optJSONArray("events").objs().mapNotNull { e ->
            val id = e.text("idEvent") ?: return@mapNotNull null
            val title = e.text("strEvent") ?: return@mapNotNull null
            val at = SportsDates.parseIso(e.text("strTimestamp"))
            // Midnight without a local time is how a time that isn't known comes.
            val hasTime = at != null && !(e.text("strTimeLocal") == null && e.text("strTime").let { it == null || it.startsWith("00:00") })
            val start = (if (hasTime) at else SportsDates.localDateOf(e.text("dateEventLocal") ?: e.text("dateEvent"))) ?: return@mapNotNull null
            val postponed = e.text("strPostponed").equals("yes", ignoreCase = true)
            val status = e.text("strStatus").orEmpty().uppercase()
            val state = when {
                postponed || status == "PST" || "POSTPONED" in status -> GameState.OFF
                status == "CANC" || "CANCEL" in status -> GameState.OFF
                status == "FT" || "FINISHED" in status -> GameState.POST
                else -> GameState.PRE
            }
            FightEvent(
                id = "sportsdb:$id",
                promotion = promotion,
                title = title,
                startMs = start,
                endMs = start + if (hasTime) usualLength(promotion) else FightEvent.DATE_ONLY_MS,
                hasTime = hasTime,
                state = state,
                postponed = state == GameState.OFF && !(status == "CANC" || "CANCEL" in status),
                place = listOfNotNull(e.text("strVenue"), e.text("strCity")).joinToString(", ").ifBlank { null },
                description = e.text("strDescriptionEN")?.let(::tidy),
                // Before the event this holds the announced matches again.
                result = e.text("strResult")?.takeIf { state == GameState.POST }?.let(::tidy),
            )
        }
    }

    private val BLANK_LINES = Regex("""\n\s*\n\s*""")

    private fun tidy(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').replace(BLANK_LINES, "\n\n").trim()

    /** Null for a missing, empty or null value. */
    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).trim().ifBlank { null }
}
