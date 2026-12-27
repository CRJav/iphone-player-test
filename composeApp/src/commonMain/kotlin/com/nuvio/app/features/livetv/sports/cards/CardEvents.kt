package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.fantasy.FantasyPopup
import kotlin.math.abs

/*
 * Which changes in a game are worth a card, and in which order waiting cards show. Everything in this package is pure:
 * the caller feeds it games and clock times and reads decisions back. None of the classes is thread-safe: use each from
 * one thread (or one single-threaded dispatcher).
 */

/** [BIG_PLAY]: a play that didn't score (see [classifyFootballPlay] and the other sports); it never makes Follow the action switch. */
internal enum class CardKind { START, SCORE, FINAL, BIG_PLAY }

/** What happened, as a value: the screen maps each one to a string resource. */
internal enum class CardWord {
    START, FINAL, TOUCHDOWN, FIELD_GOAL, GOAL, SCORE,
    /** Football big plays. [LONG_CATCH] and [LONG_RUN] go with [CardEvent.yards]. */
    INTERCEPTION, FUMBLE, SACK, LONG_CATCH, LONG_RUN,
    /** A 4th-down try that got the first down, and one that did not. */
    FOURTH_CONVERTED, FOURTH_STOPPED,
    /** Football's plain plays, for "every play" only (see [isEveryPlayWord]). */
    PASS_COMPLETE, PASS_INCOMPLETE, RUN, PUNT, KICKOFF, PENALTY, FIELD_GOAL_MISSED, OTHER_PLAY,
    /** NBA (see [basketballBigPlays]). [NBA_BASKET] is the plain basket of "every play"; [NBA_CLUTCH] any other score late in a close game. */
    NBA_THREE, NBA_DUNK, NBA_LEAD_CHANGE, NBA_TIE, NBA_BUZZER_BEATER, NBA_BASKET, NBA_CLUTCH,
    /** Baseball: a double or triple that scored no run; [SINGLE] and [BALL_IN_PLAY] are for "every play" only. */
    DOUBLE, TRIPLE, SINGLE, BALL_IN_PLAY,
    /** NHL: a shot late in a close game, a penalty shot that did not score, and (every play) any shot on goal. */
    HOCKEY_LATE_SHOT, HOCKEY_PENALTY_SHOT, HOCKEY_SHOT,
    /** Soccer: a penalty not scored, a shot saved inside the box, and (every play) the plain shots. */
    PENALTY_SAVED, PENALTY_MISSED, SHOT_SAVED_IN_BOX, SHOT_ON_TARGET, SHOT_OFF_TARGET, SHOT_BLOCKED
}

/**
 * The play behind a card. [text] is the feed's own sentence (English, as the feed sends it), [teamId] the team it is
 * credited to, [ballTeamId] the team that had the ball at the snap (football), [points] what it scored.
 */
internal data class CardPlay(
    val text: String,
    val teamId: String?,
    val ballTeamId: String? = null,
    val points: Int? = null,
    val typeText: String? = null
)

/** One thing that happened. [game] is the game as of this event (new score, period and clock), [atMs] when it happened, or was seen. */
internal data class CardEvent(
    val kind: CardKind,
    val word: CardWord,
    val game: CardGame,
    val atMs: Long,
    /** Set for a [CardKind.BIG_PLAY]. For a [CardKind.SCORE] the caller may add it from the play list, see [scoringCardPlay]. */
    val play: CardPlay? = null,
    /** Football big plays: the yards of the play. */
    val yards: Int? = null,
    /** Set for a fantasy pop-up only: then [game] says nothing, the real game is [FantasyPopup.gameId]. */
    val fantasy: FantasyPopup? = null,
    /** A basket only Follow the action goes to, see [followOnlyEventBetween]: it never takes the place of other news. */
    val followOnly: Boolean = false
) {
    val gameId: String get() = game.id
    val leagueId: String get() = game.leagueId
}

/** The clutch window of basketball: this much or less on the clock of the last regular period, or any overtime. */
internal const val BASKETBALL_CLUTCH_SECONDS: Int = 5 * 60

/** The clutch margin: a basket that leaves the game within this many points. */
internal const val BASKETBALL_CLUTCH_MARGIN: Int = 5

/** The last 5:00 of the last regular period, or any overtime. An unknown period or clock is outside. */
internal fun basketballClutchWindow(leagueId: String, period: Int?, clockSeconds: Double?): Boolean {
    val last = cardRegulationPeriods(leagueId)
    if (period == null || period < last) return false
    if (period > last) return true
    return clockSeconds != null && clockSeconds <= BASKETBALL_CLUTCH_SECONDS
}

/** An NBA game within [BASKETBALL_CLUTCH_MARGIN] points in the 4th quarter or overtime. An unknown period or score is not. */
internal fun nbaCloseFinish(game: CardGame): Boolean {
    if (game.leagueId != "basketball/nba" || (game.period ?: 0) < cardRegulationPeriods(game.leagueId)) return false
    val (away, home) = scoresOf(game) ?: return false
    return abs(away - home) <= BASKETBALL_CLUTCH_MARGIN
}

/**
 * A basket that is worth no card ([cardEventBetween] says so) but makes Follow the action move: any one that leaves an
 * NBA game close in the 4th quarter or overtime ([nbaCloseFinish]). Null for everything else. [FollowRunner] ignores it while
 * the followed game is in such a finish itself.
 */
internal fun followOnlyEventBetween(previous: CardGame, current: CardGame, nowMs: Long): CardEvent? {
    if (previous.state != CardGameState.LIVE || current.state != CardGameState.LIVE || !nbaCloseFinish(current)) return null
    if (!scoreWentUp(previous, current) || cardEventBetween(previous, current, nowMs) != null) return null
    return CardEvent(CardKind.SCORE, CardWord.SCORE, current, nowMs, followOnly = true)
}

/** False also for a correction, where one side has fewer points than before. */
private fun scoreWentUp(previous: CardGame, current: CardGame): Boolean {
    val before = scoresOf(previous) ?: return false
    val after = scoresOf(current) ?: return false
    return after != before && after.first >= before.first && after.second >= before.second
}

private fun scoresOf(game: CardGame): Pair<Int, Int>? {
    val away = game.away?.score ?: return null
    val home = game.home?.score ?: return null
    return away to home
}

private fun scoreWord(game: CardGame, points: Int): CardWord = when (game.sportKey) {
    "football" -> when {
        points >= 6 -> CardWord.TOUCHDOWN
        points == 3 -> CardWord.FIELD_GOAL
        else -> CardWord.SCORE
    }
    "soccer", "hockey" -> CardWord.GOAL
    else -> CardWord.SCORE
}

/**
 * The card-worthy change from [previous] to [current] (the same game), or null.
 *  - Racing: only the race itself starting or ending, never practice or qualifying.
 *  - Any other sport: the start, the end, and a score that went up while the game was on. A score that goes down is a correction.
 *  - Basketball scores every few seconds: a basket counts only in the clutch window and with the game within
 *    [BASKETBALL_CLUTCH_MARGIN] points after it.
 *  - Football: a single point is the extra point after a touchdown the card already showed.
 */
internal fun cardEventBetween(previous: CardGame, current: CardGame, nowMs: Long): CardEvent? {
    val was = previous.state
    val now = current.state
    if (current.sportKey == "racing") {
        if (!current.raceSession) return null
        // A race weekend is one event. When the race follows another session without a scheduled state in between, that is its start too.
        val startsNow = now == CardGameState.LIVE &&
            (was == CardGameState.SCHEDULED || (was == CardGameState.LIVE && !previous.raceSession))
        return when {
            startsNow -> CardEvent(CardKind.START, CardWord.START, current, nowMs)
            was == CardGameState.LIVE && previous.raceSession && now == CardGameState.FINISHED ->
                CardEvent(CardKind.FINAL, CardWord.FINAL, current, nowMs)
            else -> null
        }
    }
    if (was == CardGameState.SCHEDULED && now == CardGameState.LIVE) return CardEvent(CardKind.START, CardWord.START, current, nowMs)
    if (was == CardGameState.LIVE && now == CardGameState.FINISHED) return CardEvent(CardKind.FINAL, CardWord.FINAL, current, nowMs)
    if (was != CardGameState.LIVE || now != CardGameState.LIVE) return null
    val before = scoresOf(previous) ?: return null
    val after = scoresOf(current) ?: return null
    if (after == before || after.first < before.first || after.second < before.second) return null
    if (current.sportKey == "basketball") {
        if (!basketballClutchWindow(current.leagueId, current.period, current.clockSeconds?.toDouble())) return null
        if (abs(after.first - after.second) > BASKETBALL_CLUTCH_MARGIN) return null
    }
    val points = maxOf(after.first - before.first, after.second - before.second)
    if (current.sportKey == "football" && points == 1) return null
    return CardEvent(CardKind.SCORE, scoreWord(current, points), current, nowMs)
}

/** A final card has nothing to switch to and a fantasy pop-up only tells: tapping those doesn't change the channel. Every other card offers it. */
internal fun cardOffersSwitch(event: CardEvent): Boolean = event.fantasy == null && event.kind != CardKind.FINAL

/** Order of waiting cards, lower first: touchdown or goal 0, any other score 1, big play 2, final 3, start 4, plain play 5. */
internal fun cardRank(event: CardEvent): Int = when (event.kind) {
    CardKind.SCORE -> if (event.word == CardWord.TOUCHDOWN || event.word == CardWord.GOAL) 0 else 1
    CardKind.BIG_PLAY -> if (isEveryPlayWord(event.word)) 5 else 2
    CardKind.FINAL -> 3
    CardKind.START -> 4
}

/** The words only an "every play" card carries. */
internal fun isEveryPlayWord(word: CardWord): Boolean = when (word) {
    CardWord.PASS_COMPLETE, CardWord.PASS_INCOMPLETE, CardWord.RUN, CardWord.PUNT, CardWord.KICKOFF, CardWord.PENALTY,
    CardWord.FIELD_GOAL_MISSED, CardWord.OTHER_PLAY, CardWord.NBA_BASKET, CardWord.SINGLE, CardWord.BALL_IN_PLAY,
    CardWord.HOCKEY_SHOT, CardWord.SHOT_ON_TARGET, CardWord.SHOT_OFF_TARGET, CardWord.SHOT_BLOCKED -> true
    else -> false
}

/** A finished game is forgotten this long after its start. */
private const val FINISHED_KEEP_MS: Long = 12L * 60 * 60_000

/**
 * Remembers the last state of every covered game and turns each new read into events. A game seen for the first time is
 * only recorded, so the first read after the app starts, or after cards are turned on, never makes a card for something
 * that happened long ago. Feed it the newest data, not the delayed one: holding a card back is [cardDelayMs]'s work.
 * Use from one thread.
 */
internal class CardTracker {
    private val known = LinkedHashMap<String, CardGame>()
    private val lastEvents = HashMap<String, Long>()

    /** What the last [update] saw for Follow the action alone, see [followOnlyEventBetween]. Never a card, an alert or a notification. */
    var followOnly: List<CardEvent> = emptyList()
        private set

    /**
     * [readLeagueIds], when given, are the leagues [games] is the whole feed of: a recorded game of those that is no longer
     * in it is forgotten, so it can't make an event from an old state when it comes back.
     */
    fun update(games: List<CardGame>, nowMs: Long, readLeagueIds: Set<String>? = null): List<CardEvent> {
        if (readLeagueIds != null) {
            val present = games.mapTo(HashSet()) { it.id }
            forget { it.leagueId in readLeagueIds && it.id !in present }
        }
        val events = ArrayList<CardEvent>()
        val forFollow = ArrayList<CardEvent>()
        for (game in games) {
            val before = known[game.id]
            val event = before?.let { cardEventBetween(it, game, nowMs) }
            if (event != null) {
                events += event
                lastEvents[game.id] = nowMs
            } else if (before != null) {
                followOnlyEventBetween(before, game, nowMs)?.let {
                    forFollow += it
                    lastEvents[game.id] = nowMs
                }
            }
            known[game.id] = game
        }
        // Games of a past day that the feed keeps listing, or that nobody reads any more.
        forget { it.state == CardGameState.FINISHED && nowMs - it.startMs > FINISHED_KEEP_MS }
        followOnly = forFollow
        return events
    }

    /** Drops every game whose league is not in [leagueIds]: turned on again, such a league is recorded afresh first. */
    fun forgetExcept(leagueIds: Set<String>) = forget { it.leagueId !in leagueIds }

    fun clear() {
        known.clear()
        lastEvents.clear()
        followOnly = emptyList()
    }

    /** The last recorded state of [gameId], or null. */
    fun game(gameId: String): CardGame? = known[gameId]

    /** Live games of [leagueIds] in the order they were first seen. */
    fun liveGames(leagueIds: Set<String>): List<CardGame> =
        known.values.filter { it.state == CardGameState.LIVE && it.leagueId in leagueIds }

    /** When each game last made an event, by game id (for [followStartOrder]). */
    fun lastEventAt(): Map<String, Long> = lastEvents.toMap()

    private fun forget(drop: (CardGame) -> Boolean) {
        val gone = known.values.filter(drop).map { it.id }
        for (id in gone) {
            known.remove(id)
            lastEvents.remove(id)
        }
    }
}
