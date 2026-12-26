package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.record.RecordingRules
import kotlin.math.abs
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.sports_card_boxing
import nuvio.composeapp.generated.resources.sports_card_college_basketball
import nuvio.composeapp.generated.resources.sports_card_college_football
import nuvio.composeapp.generated.resources.sports_card_f1
import nuvio.composeapp.generated.resources.sports_card_futbol
import nuvio.composeapp.generated.resources.sports_card_mlb
import nuvio.composeapp.generated.resources.sports_card_mma
import nuvio.composeapp.generated.resources.sports_card_more
import nuvio.composeapp.generated.resources.sports_card_nba
import nuvio.composeapp.generated.resources.sports_card_nfl
import nuvio.composeapp.generated.resources.sports_card_nhl
import nuvio.composeapp.generated.resources.sports_card_wwe
import org.jetbrains.compose.resources.StringResource

/**
 * A card of the Sports start page and the page it opens.
 *  - [id]: stable, saved in routes (LiveTvSportsSportRoute.sportId).
 *  - [sport]: for the drawn symbol when no logo is known.
 *  - [colorA], [colorB]: the sport's own two colours, for a card without a two-team game.
 */
internal class SportCard(
    val id: String,
    val nameRes: StringResource,
    val sport: Sport,
    val colorA: Long,
    val colorB: Long,
    private val covered: (League) -> Boolean,
) {
    fun covers(league: League): Boolean = covered(league)
}

/** What a card shows. */
internal enum class SportCardKind {
    /** A two-team game that's on now. */
    LIVE_GAME,
    /** The next two-team game. */
    NEXT_GAME,
    /** An event without two teams (a race, a fight card, a show): on now when its state is LIVE, else the next one. */
    EVENT,
    /** Nothing on or ahead in the loaded data. */
    NOTHING,
}

/**
 * A card with what it shows. [event] is null only for [SportCardKind.NOTHING]. [fullWidth]: the one
 * live game drawn across the page (at most one card has it).
 */
internal class SportCardFace(
    val card: SportCard,
    val kind: SportCardKind,
    val event: SportsEvent?,
    val followed: Boolean,
    val fullWidth: Boolean,
)

/** The start page's cards: which there are, their order and what each one shows. No screen code here. */
internal object SportCards {
    private const val HOUR = 3_600_000L
    /** A game that never went live is an old listing this long after its start (as on My Sports). */
    private const val NEVER_STARTED_MS = 3 * HOUR
    /** A date without a time counts until this long after that day began (as the feeds do). */
    private const val DATE_ONLY_MS = 30 * HOUR
    /** A guide listing this close to a scheduled event's start can be that event (as in the repository). */
    private const val SAME_EVENT_MS = 3 * HOUR
    /** A wrestling show the guide has at another time (a late showing) starts within this of the schedule's (as in the repository). */
    private const val SHIFTED_SHOW_MS = 30 * HOUR

    private fun card(id: String, nameRes: StringResource, sport: Sport, colorA: Long, colorB: Long, leagueId: String) =
        SportCard(id, nameRes, sport, colorA, colorB) { it.id == leagueId }

    /** A fighting league that comes with the data files and is a boxing one: Boxing's card, not MMA's. */
    private fun isBoxing(l: League): Boolean =
        l.id == "guide/boxing" || (l.sport == Sport.FIGHTING && SportsCatalog.hasWord(SportsCatalog.norm(l.name), "boxing"))

    /** Every sport's card, in the page's order; [more] comes after them. */
    val all: List<SportCard> = listOf(
        SportCard("futbol", Res.string.sports_card_futbol, Sport.FOOTBALL, 0xFF1F7A45, 0xFF0B5D8A) { it.sport == Sport.FOOTBALL },
        card("nfl", Res.string.sports_card_nfl, Sport.AMERICAN_FOOTBALL, 0xFF1E4FA3, 0xFFB80F30, "football/nfl"),
        card("nba", Res.string.sports_card_nba, Sport.BASKETBALL, 0xFF1D54B0, 0xFFC8102E, "basketball/nba"),
        card("college_football", Res.string.sports_card_college_football, Sport.AMERICAN_FOOTBALL, 0xFFB4531A, 0xFF2B5A9B, "football/college-football"),
        card("nhl", Res.string.sports_card_nhl, Sport.HOCKEY, 0xFF0F766E, 0xFF52525B, "hockey/nhl"),
        // Men's only.
        card("college_basketball", Res.string.sports_card_college_basketball, Sport.BASKETBALL, 0xFFC85A17, 0xFF7A2E0E, "basketball/mens-college-basketball"),
        // UFC and PFL are built in; any other fighting league (ONE, say) only when the data files bring it.
        SportCard("mma", Res.string.sports_card_mma, Sport.FIGHTING, 0xFF6D28B0, 0xFFB3131B) { it.sport == Sport.FIGHTING && !isBoxing(it) },
        SportCard("boxing", Res.string.sports_card_boxing, Sport.FIGHTING, 0xFFA3161C, 0xFF9A6A10) { isBoxing(it) },
        // WWE only: the other wrestling stays under More sports, so this card never shows another company's event.
        card("wwe", Res.string.sports_card_wwe, Sport.WRESTLING, 0xFFB3131B, 0xFF52525B, "guide/wwe"),
        card("mlb", Res.string.sports_card_mlb, Sport.BASEBALL, 0xFF0B3F8F, 0xFFB80F30, "baseball/mlb"),
        card("f1", Res.string.sports_card_f1, Sport.RACING, 0xFFC50D08, 0xFF4B4F57, "racing/f1"),
    )

    /** The last card. It covers no league itself: it opens Today with the choice of sport (see [otherSports]). */
    val more: SportCard = SportCard("more", Res.string.sports_card_more, Sport.OTHER, 0xFF3F4A5F, 0xFF0F766E) { false }

    fun byId(id: String): SportCard? = all.firstOrNull { it.id == id } ?: more.takeIf { it.id == id }

    /** The card [league] is on; null: it's reached through More sports. */
    fun cardFor(league: League): SportCard? = all.firstOrNull { it.covers(league) }

    /**
     * Every league of [card], switched on or not, in your order. Leagues from the data files
     * arrive later: read it again when [SportsCatalog.extraVersion] goes up.
     */
    fun leagues(card: SportCard, settings: SportsSettings): List<League> = SportsCatalog.ordered(settings).filter(card::covers)

    /**
     * The leagues whose games [card] and its page show: the ones among [active]
     * (SportsRepository.activeLeagues); when they're all switched off in Edit League List, every one
     * of them, so the card still opens a page with games. The repository loads leagues that are
     * switched off too (from the shared copies, less often), so nothing has to be fetched for that.
     */
    fun shownLeagues(card: SportCard, settings: SportsSettings, active: List<League>): List<League> =
        active.filter(card::covers).ifEmpty { leagues(card, settings) }

    /** The sports with a league no card covers (NASCAR and WNBA count: racing, basketball), for More sports. */
    fun otherSports(settings: SportsSettings): List<Sport> =
        SportsCatalog.ordered(settings).filter { cardFor(it) == null }.map { it.sport }.distinct()

    /** One of the card's leagues is followed (or pinned, which is how Follow saves a league). */
    fun isFollowed(card: SportCard, follows: SportsFollows): Boolean =
        (follows.leagues + follows.pins).any { id -> SportsCatalog.league(id)?.let(card::covers) == true }

    /** The cards as the page lists them: followed ones first, the page's order kept in each half, More sports last. */
    fun ordered(follows: SportsFollows): List<SportCard> {
        val (mine, rest) = all.partition { isFollowed(it, follows) }
        return mine + rest + more
    }

    /**
     * [known] (SportsRepository.listingKnown) without TV reruns, for the start cards only. A guide
     * listing stays when its title is marked live or new, or when it's the airing of an event in
     * [schedule] (SportsRepository.scheduledEvents, see [airingsOf]), at that airing's own time; a
     * scheduled event whose place another listing took comes back. One with a date only doesn't when
     * its airing is over: nothing else says that it's finished. Everything not from the guide stays
     * as it is.
     */
    fun realEvents(known: List<SportsEvent>, schedule: List<SportsEvent>, now: Long): List<SportsEvent> {
        // Every airing of a league together: one show's airings can be spread over several guide events.
        val programs = known.filter { it.source == EventSource.GUIDE }.groupBy { it.leagueId }
            .mapValues { (_, events) -> events.flatMap { ev -> ev.guideHits.map { it.second } } }
        val scheduled = schedule.map { fx -> fx to airingsOf(fx, programs[fx.leagueId].orEmpty()) }
        val byLeague = scheduled.groupBy { (fx, _) -> fx.leagueId }
            .mapValues { (_, entries) -> entries.flatMap { it.second }.toSet() }
        // [known] itself can still have one with a date only whose airing, the evening before by the device's days, is over.
        val finished = scheduled.filter { (fx, airings) -> !fx.hasTime && airings.isNotEmpty() && airings.all { it.stopMs <= now } }
            .mapTo(HashSet()) { (fx, _) -> fx.id }
        val kept = known.mapNotNull { ev ->
            when {
                ev.source == EventSource.GUIDE -> realAiring(ev, byLeague[ev.leagueId].orEmpty(), now)
                ev.id in finished -> null
                else -> ev
            }
        }
        val listed = kept.filter { it.source == EventSource.GUIDE }.groupBy { it.leagueId }
        val missing = scheduled.filter { (fx, airings) ->
            listed[fx.leagueId].orEmpty().none { ev ->
                (!fx.hasTime || ev.state != GameState.POST) && ev.guideHits.any { it.second in airings }
            }
        }.map { it.first }
        return SportsEventListings.withContext(kept, missing, now)
    }

    /**
     * A guide event at the time of its real airing (marked live or new, or in [scheduled]): the one
     * on or next, else the last; null when it has none.
     */
    private fun realAiring(ev: SportsEvent, scheduled: Set<EpgProgram>, now: Long): SportsEvent? {
        val airings = ev.guideHits.map { it.second }.filter { p -> markedLiveOrNew(p.title) || p in scheduled }
        val p = airings.filter { it.stopMs > now }.minByOrNull { it.startMs } ?: airings.maxByOrNull { it.stopMs } ?: return null
        val state = when {
            now >= p.stopMs -> GameState.POST
            now >= p.startMs -> GameState.LIVE
            else -> GameState.PRE
        }
        return ev.copy(startMs = p.startMs, endMs = p.stopMs, state = state)
    }

    /**
     * Only the title counts (the guide's own "new" tag is put there when it's read). A rerun often
     * keeps the first showing's description, "live coverage of…" included. "Live Event" is a name.
     */
    private fun markedLiveOrNew(title: String): Boolean =
        RecordingRules.isNewTitle(title) || SportsCatalog.hasWord(SportsCatalog.norm(title).replace(" live event ", " "), "live")

    /**
     * The airings of [fx] among [programs], its league's in the guide. Several channels showing it
     * at the same time are one airing.
     *  - With a time: the ones naming it that start close to its start and before its end, so not the
     *    repeat right after it. A wrestling show with none close by, repeats included, is on at
     *    another time: only the closest airing (the earlier of two) counts then.
     *  - With a date only: the first one naming it that day.
     */
    private fun airingsOf(fx: SportsEvent, programs: List<EpgProgram>): Set<EpgProgram> {
        if (!fx.hasTime) {
            val day = SportsDates.dayOf(fx.startMs)
            // parseFixtures keeps a UTC date as that day on the device, but a US evening fight is on
            // the day before there: its UTC day counts too.
            val utcDay = if (fx.id.startsWith("fx:")) SportsDates.parseIso(SportsDates.localIsoDate(fx.startMs)) else null
            val sameDay = programs.filter { p ->
                (SportsDates.dayOf(p.startMs) == day || (utcDay != null && p.startMs in utcDay until utcDay + 24 * HOUR)) && names(p, fx)
            }
            val first = sameDay.minOfOrNull { it.startMs }
            return sameDay.filter { it.startMs == first }.toSet()
        }
        val near = programs.filter { abs(it.startMs - fx.startMs) <= SAME_EVENT_MS && names(it, fx) }
        if (near.isNotEmpty()) {
            val end = fx.endMs ?: (fx.startMs + SAME_EVENT_MS)
            return near.filter { it.startMs < end }.toSet()
        }
        if (SportsCatalog.league(fx.leagueId)?.sport != Sport.WRESTLING) return emptySet()
        val shifted = programs.filter { abs(it.startMs - fx.startMs) <= SHIFTED_SHOW_MS && names(it, fx) }
        val closest = shifted.minWithOrNull(compareBy<EpgProgram>({ abs(it.startMs - fx.startMs) }, { it.startMs }))?.startMs
        return shifted.filter { it.startMs == closest }.toSet()
    }

    /** Whether [p] names both of [fx]'s fighters, or its show. */
    private fun names(p: EpgProgram, fx: SportsEvent): Boolean {
        val sport = SportsCatalog.league(fx.leagueId)?.sport
        val fight = if (sport == Sport.FIGHTING) SportsCatalog.fightSides(fx.title) else null
        if (fight != null) {
            val text = SportsCatalog.norm(p.title + " " + p.description.orEmpty())
            return fight.first.any { SportsCatalog.hasWord(text, it) } && fight.second.any { SportsCatalog.hasWord(text, it) }
        }
        val listed = SportsCatalog.norm(wrestlingHeadline(SportsMatcher.cleanTitle(p.title)))
        val planned = SportsCatalog.norm(wrestlingHeadline(fx.title))
        return SportsCatalog.hasWord(listed, planned.trim()) || (sport == Sport.WRESTLING && SportsCatalog.hasWord(planned, listed.trim()))
    }

    /**
     * What every card shows, in [ordered]'s order: a live game, else the next two-team game, else the
     * event on now or next, else nothing. More sports always has [SportCardKind.NOTHING].
     *
     * [events]: SportsRepository.listingKnown, through [realEvents]. It has the page's days (a week back to a week ahead,
     * every league) and, for what you follow and the data files' leagues, the weeks after them;
     * SportsRepository.events alone would miss a fight card or race further ahead. An event beyond
     * what's loaded gives NOTHING, never a guessed date. While [events] is empty the games haven't
     * been read yet, so NOTHING doesn't mean "no games today" then.
     *
     * Full width: the first live game in [ordered]'s order, so a followed sport's comes before the
     * others. A live event without two teams has no score and stays a normal card.
     */
    fun faces(
        events: List<SportsEvent>,
        follows: SportsFollows,
        settings: SportsSettings,
        active: List<League>,
        now: Long,
    ): List<SportCardFace> {
        val cards = ordered(follows)
        val cardOf = HashMap<String, SportCard>()
        val rank = HashMap<String, Int>()
        for (card in cards) {
            if (card === more) continue
            shownLeagues(card, settings, active).forEachIndexed { i, l ->
                cardOf[l.id] = card
                rank[l.id] = i
            }
        }
        val byCard = HashMap<String, ArrayList<SportsEvent>>()
        for (ev in SportsEventListings.visibleKnown(events, follows, now)) {
            val card = cardOf[ev.leagueId] ?: continue
            if (onOrAhead(ev, now)) byCard.getOrPut(card.id) { ArrayList() }.add(ev)
        }
        var wideTaken = false
        return cards.map { card ->
            val (kind, event) = pick(byCard[card.id].orEmpty(), follows, rank)
            val wide = kind == SportCardKind.LIVE_GAME && !wideTaken
            if (wide) wideTaken = true
            SportCardFace(card, kind, event, isFollowed(card, follows), wide)
        }
    }

    private fun onOrAhead(ev: SportsEvent, now: Long): Boolean = when (ev.state) {
        GameState.LIVE -> true
        GameState.PRE ->
            if (ev.hasTime) ev.startMs >= now - NEVER_STARTED_MS
            else now < maxOf(ev.endMs ?: 0L, ev.startMs + DATE_ONLY_MS)
        GameState.POST, GameState.OFF -> false
    }

    /** [events]: one card's, none of them over. Ties: your teams, then your leagues, then the league list's order. */
    private fun pick(events: List<SportsEvent>, follows: SportsFollows, rank: Map<String, Int>): Pair<SportCardKind, SportsEvent?> {
        fun notMyTeam(ev: SportsEvent) = ev.sides.none { follows.followsTeam(ev.leagueId, it.team.id) }
        fun notMyLeague(ev: SportsEvent) = ev.leagueId !in follows.leagues && ev.leagueId !in follows.pins
        val mineFirst = compareBy<SportsEvent>({ notMyTeam(it) }, { notMyLeague(it) }, { rank[it.leagueId] ?: Int.MAX_VALUE })
        val (games, others) = events.partition { it.sides.size == 2 }
        games.filter { it.state == GameState.LIVE }
            .minWithOrNull(mineFirst.thenBy { it.startMs }.thenBy { it.id })
            ?.let { return SportCardKind.LIVE_GAME to it }
        val soonest = compareBy<SportsEvent> { it.startMs }.then(mineFirst).thenBy { it.id }
        games.minWithOrNull(soonest)?.let { return SportCardKind.NEXT_GAME to it }
        val event = others.minWithOrNull(compareBy<SportsEvent> { it.state != GameState.LIVE }.then(soonest))
        return if (event != null) SportCardKind.EVENT to event else SportCardKind.NOTHING to null
    }
}
