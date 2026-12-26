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
 * calls [read] while it is open.
 */
internal object FightFeed {
    private const val ESPN = "https://site.api.espn.com/apis/site/v2/sports/"
    /** 123 is the key TheSportsDB gives everyone. */
    private const val SPORTSDB = "https://www.thesportsdb.com/api/v1/json/123/"
    private const val DAY_MS = 86_400_000L

    private val _kept = MutableStateFlow<Map<FightPromotion, FightsRead>>(emptyMap())
    val kept: StateFlow<Map<FightPromotion, FightsRead>> = _kept.asStateFlow()
    private val lock = Mutex()

    /** Reads [promotion] unless what's kept is recent. False: it didn't work, or only in part. */
    suspend fun read(promotion: FightPromotion): Boolean = lock.withLock {
        val now = LiveTvClock.nowMs()
        // A clock that was set back doesn't keep it for ever.
        _kept.value[promotion]?.let { if (now in it.readAt until it.nextAt) return true }
        withContext(Dispatchers.Default) {
            var worked = true
            val events = ArrayList<FightEvent>()
            var answers = 0
            for (url in addresses(promotion, now)) {
                try {
                    val raw = SportsPlatform.get(url)
                    events += if (promotion.usesGuide) parseSportsDb(raw, promotion) else parseEspn(raw, promotion, now)
                    answers++
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    worked = false
                }
            }
            if (answers > 0) {
                // What didn't come this time stays as it was.
                val old = if (worked) emptyList() else _kept.value[promotion]?.events.orEmpty()
                val all = (events + old).distinctBy { it.id }
                _kept.update { it + (promotion to FightsRead(all, now, if (worked) nextFightRead(all, now) else now)) }
            }
            worked
        }
    }

    private fun addresses(promotion: FightPromotion, now: Long): List<String> {
        fun espn(path: String, back: Int, ahead: Int) =
            listOf("$ESPN$path/scoreboard?dates=${SportsDates.dayKey(now - back * DAY_MS)}-${SportsDates.dayKey(now + ahead * DAY_MS)}")
        fun sportsDb(id: Int) = listOf("${SPORTSDB}eventspastleague.php?id=$id", "${SPORTSDB}eventsnextleague.php?id=$id")
        return when (promotion) {
            FightPromotion.UFC -> espn("mma/ufc", back = 50, ahead = 90)
            // A few events a year.
            FightPromotion.PFL -> espn("mma/pfl", back = 120, ahead = 120)
            FightPromotion.BOXING -> sportsDb(4445)
            FightPromotion.WWE -> sportsDb(4444)
        }
    }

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
