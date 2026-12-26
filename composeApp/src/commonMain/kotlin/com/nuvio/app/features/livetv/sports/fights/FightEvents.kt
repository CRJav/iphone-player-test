package com.nuvio.app.features.livetv.sports.fights

import com.nuvio.app.features.livetv.sports.EventSource
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.replays.FightReplayQuery
import com.nuvio.app.features.livetv.sports.wrestlingHeadline

// The fights page's events and the rules about them. No requests here (see FightFeed).

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS

/** The page's chips. [key]: as FightReplayQuery names them. */
internal enum class FightPromotion(val key: String, val leagueId: String) {
    UFC("ufc", "mma/ufc"),
    PFL("pfl", "mma/pfl"),
    BOXING("boxing", "guide/boxing"),
    WWE("wwe", "guide/wwe");

    /** Little is public about these: the TV guide's events are added. */
    val usesGuide: Boolean get() = this == BOXING || this == WWE
}

internal enum class FightMethod { DECISION, KNOCKOUT, SUBMISSION }

internal data class Fighter(
    /** Null: not known yet. */
    val name: String?,
    val photo: String?,
    val flag: String?,
    /** Wins, losses and draws, "11-2-0". */
    val record: String?,
    val winner: Boolean,
)

internal data class FightBout(
    val id: String,
    /** The weight class as the feed writes it. */
    val weight: String?,
    val first: Fighter,
    val second: Fighter,
    /** OFF: cancelled, or [postponed]. */
    val state: GameState,
    val postponed: Boolean = false,
    val method: FightMethod? = null,
    /** The round it ended in and the time in that round. */
    val round: Int? = null,
    val clock: String? = null,
)

internal data class FightEvent(
    val id: String,
    val promotion: FightPromotion,
    val title: String,
    /** With [hasTime] off: midnight on the phone of the day it is on. */
    val startMs: Long,
    val endMs: Long,
    val hasTime: Boolean,
    /** As the source said; the page shows [stateAt]. */
    val state: GameState,
    val postponed: Boolean = false,
    val place: String? = null,
    /** The main event first, cancelled bouts last. */
    val bouts: List<FightBout> = emptyList(),
    /** What the source writes about it. Of a past event it may tell the result. */
    val description: String? = null,
    val result: String? = null,
    val fromGuide: Boolean = false,
) {
    /** The source has no live state: on between its start and its usual end. */
    private val byClock: Boolean get() = promotion.usesGuide

    fun stateAt(now: Long): GameState = when {
        state == GameState.OFF || state == GameState.POST -> state
        !hasTime -> if (now >= startMs + DATE_ONLY_MS) GameState.POST else GameState.PRE
        byClock -> if (now >= endMs) GameState.POST else if (now >= startMs) GameState.LIVE else GameState.PRE
        // Never closed by the feed.
        now >= endMs + 24 * HOUR_MS -> GameState.POST
        else -> state
    }

    /** On, or due to be on by its start time: the feed is asked more often. */
    fun mayBeOn(now: Long): Boolean =
        stateAt(now) == GameState.LIVE || (stateAt(now) == GameState.PRE && hasTime && now in startMs until endMs)

    val mainEvent: FightBout? get() = bouts.firstOrNull { it.state != GameState.OFF }

    /**
     * Something in it gives a result away. The event's own state can lag behind its bouts, and an
     * event known by the clock only can be over early: then its description may tell how it ended.
     */
    fun hasSpoilers(now: Long): Boolean =
        result != null || bouts.any { it.state == GameState.POST } ||
            (description != null && stateAt(now) != GameState.OFF && now >= startMs)

    companion object {
        /** A date without a time is over this long after that day began, as on the Sports pages. */
        const val DATE_ONLY_MS = 30 * HOUR_MS
    }
}

/** The page's three lists. */
internal class FightLists(val on: List<FightEvent>, val ahead: List<FightEvent>, val past: List<FightEvent>) {
    val isEmpty: Boolean get() = on.isEmpty() && ahead.isEmpty() && past.isEmpty()
}

internal fun fightLists(events: List<FightEvent>, now: Long): FightLists {
    val soonest = compareBy<FightEvent>({ it.startMs }, { it.id })
    val latest = compareByDescending<FightEvent> { it.startMs }.thenBy { it.id }
    fun isPast(e: FightEvent) = when (e.stateAt(now)) {
        GameState.POST -> true
        GameState.OFF -> now >= e.endMs
        else -> false
    }
    return FightLists(
        on = events.filter { it.stateAt(now) == GameState.LIVE }.sortedWith(soonest),
        ahead = events.filter { !isPast(it) && it.stateAt(now) != GameState.LIVE }.sortedWith(soonest),
        past = events.filter(::isPast).sortedWith(latest),
    )
}

/** When a promotion read at [readAt] is asked again: after 15 minutes, 2 while an event is on, and as one begins. */
internal fun nextFightRead(events: List<FightEvent>, readAt: Long): Long {
    val soon = readAt + 2 * MINUTE_MS
    if (events.any { it.mayBeOn(readAt) }) return soon
    val later = readAt + 15 * MINUTE_MS
    val nextStart = events.filter { it.hasTime && it.state == GameState.PRE && it.startMs > readAt }.minOfOrNull { it.startMs } ?: return later
    return minOf(later, maxOf(soon, nextStart))
}

// ------------------------------------------------------------------ the TV guide's events

/** A boxing or WWE event the phone already has, from its TV guide or schedule files. */
internal fun fightFromGuide(ev: SportsEvent, promotion: FightPromotion): FightEvent {
    val guide = ev.source == EventSource.GUIDE
    val results = ev.standings.joinToString("\n") { listOfNotNull(it.name, it.detail).joinToString(", ") }
    return FightEvent(
        id = "guide:" + ev.id,
        promotion = promotion,
        title = ev.title,
        startMs = ev.startMs,
        endMs = ev.endMs ?: (ev.startMs + usualLength(promotion)),
        hasTime = ev.hasTime,
        state = ev.state,
        postponed = ev.statusCode == "postponed",
        // The guide's second line can be about the programme, a schedule's is the venue.
        place = if (guide) null else ev.subtitle,
        description = (ev.about ?: ev.subtitle.takeIf { guide })?.takeIf { it.isNotBlank() },
        result = results.ifBlank { null },
        fromGuide = guide,
    )
}

internal fun usualLength(promotion: FightPromotion): Long = when (promotion) {
    FightPromotion.WWE -> 3 * HOUR_MS
    else -> 5 * HOUR_MS
}

/**
 * [feed] with the [guide] events it doesn't have. The same event counts once: the feed's, with the
 * guide's time when the feed only knows the day.
 */
internal fun joinFights(feed: List<FightEvent>, guide: List<FightEvent>): List<FightEvent> {
    val out = feed.distinctBy { it.id }.toMutableList()
    for (g in guide.sortedWith(compareBy<FightEvent>({ it.fromGuide }, { it.startMs }, { it.id }))) {
        val at = out.indexOfFirst { sameFightEvent(it, g) }
        if (at < 0) { out += g; continue }
        val had = out[at]
        if (!had.hasTime && g.hasTime) out[at] = had.copy(startMs = g.startMs, endMs = g.endMs, hasTime = true)
    }
    return out
}

/** Words that don't tell one event from another. */
private val COMMON_WORDS = setOf("live", "new", "wwe", "boxing", "monday", "friday", "night", "the", "s")

internal fun sameFightEvent(a: FightEvent, b: FightEvent): Boolean {
    if (a.promotion != b.promotion) return false
    val gap = gapBetween(a, b)
    if (gap > 48 * HOUR_MS) return false
    if (a.promotion == FightPromotion.BOXING) {
        val x = SportsCatalog.fightSides(a.title)
        val y = SportsCatalog.fightSides(b.title)
        if (x != null && y != null) {
            fun meet(p: List<String>, q: List<String>) = p.any { it in q }
            return (meet(x.first, y.first) && meet(x.second, y.second)) || (meet(x.first, y.second) && meet(x.second, y.first))
        }
    }
    val m = fightNumber(a.promotion, a.title)
    val n = fightNumber(b.promotion, b.title)
    if (m != null && n != null && m != n) return false
    val p = tellingWords(a)
    val q = tellingWords(b)
    // Only "Boxing" or "WWE": the event around the same time.
    if (p.isEmpty() || q.isEmpty()) return gap <= 6 * HOUR_MS
    return gap <= 20 * HOUR_MS && (p.containsAll(q) || q.containsAll(p))
}

private fun tellingWords(e: FightEvent): Set<String> {
    val title = if (e.promotion == FightPromotion.WWE) wrestlingHeadline(e.title) else e.title
    return SportsCatalog.norm(title).trim().split(' ').filter { it.isNotBlank() && it !in COMMON_WORDS }.toSet()
}

/** Between two starts; a date without a time stands for that whole day. */
private fun gapBetween(a: FightEvent, b: FightEvent): Long {
    val aEnd = if (a.hasTime) a.startMs else a.startMs + FightEvent.DATE_ONLY_MS
    val bEnd = if (b.hasTime) b.startMs else b.startMs + FightEvent.DATE_ONLY_MS
    return maxOf(0L, a.startMs - bEnd, b.startMs - aEnd)
}

// ------------------------------------------------------------------ what a replay is looked for by

internal fun replayQuery(e: FightEvent): FightReplayQuery = FightReplayQuery(
    promotion = e.promotion.key,
    eventName = e.title,
    number = fightNumber(e.promotion, e.title),
    mainEvent = mainNames(e),
    startMs = e.startMs,
    hasTime = e.hasTime,
)

private val CARD_NUMBER = Regex("""(?i)\b(?:ufc|pfl)\s+(\d{1,3})\b""")
private val SHOW_NUMBER = Regex("""#\s*(\d+)""")

/** 335 of "UFC 335: …", 1753 of "RAW #1753". Boxing has no numbers of its own. */
internal fun fightNumber(promotion: FightPromotion, title: String): Int? = when (promotion) {
    FightPromotion.UFC, FightPromotion.PFL -> CARD_NUMBER.find(title)
    FightPromotion.WWE -> SHOW_NUMBER.find(title)
    FightPromotion.BOXING -> null
}?.groupValues?.get(1)?.toIntOrNull()

private fun mainNames(e: FightEvent): Pair<String, String>? {
    if (e.promotion == FightPromotion.WWE) return null
    val main = e.mainEvent
    val a = main?.first?.name?.let(::lastName)
    val b = main?.second?.name?.let(::lastName)
    return if (a != null && b != null) a to b else namesInTitle(e.title)
}

private val VERSUS = Regex("""(?i)\s+(?:vs?\.?|versus)\s+""")
private val TITLE_PARTS = Regex("""\s+[-–—|]\s+|:\s+|\s+:|\(""")

/** Both last names of "Card 12: Ann Example vs. Bo Sample 2", or null. */
internal fun namesInTitle(title: String): Pair<String, String>? {
    val sides = title.split(VERSUS)
    if (sides.size != 2) return null
    val a = lastName(sides[0].split(TITLE_PARTS).lastOrNull { it.isNotBlank() }.orEmpty())
    val b = lastName(sides[1].split(TITLE_PARTS).first())
    return if (a != null && b != null) a to b else null
}

private val NAME_ENDINGS = setOf("jr", "sr", "ii", "iii", "iv")

/** "Sample" of "Bo Sample Jr." and of "Sample 2" (a second meeting). */
internal fun lastName(name: String): String? =
    name.split(' ').map { it.trim(',', '.') }.lastOrNull { w -> w.any { it.isLetter() } && w.lowercase() !in NAME_ENDINGS }
