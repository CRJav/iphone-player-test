package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent

/*
 * What the rules for cards and Follow the action know of a game. They read this small snapshot and not
 * [SportsEvent], so the texts of the feed (status, situation) are taken apart in one place, [toCardGame],
 * and a rule only ever sees numbers and typed values.
 */

/** Where a game stands. [NONE]: postponed, cancelled, abandoned; such a game never makes a card. */
internal enum class CardGameState { SCHEDULED, LIVE, FINISHED, NONE }

/** One side of a game. [id] is the feed's team id; [score] is null when there is none (or it isn't a whole number, as in cricket). */
internal data class CardTeam(
    val id: String,
    val name: String,
    val abbr: String,
    val score: Int? = null
)

/** What the clock is doing in [CardGame.period]. The innings halves are baseball's. */
internal enum class CardPhase { IN_PLAY, PERIOD_OVER, HALFTIME, INNING_TOP, INNING_MIDDLE, INNING_BOTTOM, SHOOTOUT }

/** Football: the down and the yards to go ([distance] is null on "& Goal"), and the spot of the ball ([spotAbbr] is null at midfield). */
internal data class CardDown(
    val down: Int,
    val distance: Int?,
    val spotAbbr: String?,
    val spotYard: Int?
)

/**
 * A game at one moment. A game with two teams has [away] and [home]; a race has neither.
 *  - [id]: the app's own event id; [espnId] is what the feed's play list is asked with.
 *  - [period]: quarter, half, period or inning, from 1; overtimes count on after the last regular one.
 *  - [clockSeconds], [clock]: what the clock shows (soccer and rugby: the minute, "52'"); null when unknown.
 *  - [raceSession]: the session of the race weekend that [state] is about is the race itself.
 *  - [postseason]: true only when known. This app's events don't say, see [hockeyPeriodSeconds] for what that means.
 */
internal data class CardGame(
    val id: String,
    val leagueId: String,
    val state: CardGameState,
    val startMs: Long,
    val title: String = "",
    val away: CardTeam? = null,
    val home: CardTeam? = null,
    val period: Int? = null,
    val clockSeconds: Int? = null,
    val clock: String? = null,
    val phase: CardPhase = CardPhase.IN_PLAY,
    val raceSession: Boolean = false,
    val postseason: Boolean = false,
    /** Football: the team with the ball. */
    val ballTeamId: String? = null,
    val down: CardDown? = null,
    val espnId: String? = null
) {
    val teams: List<CardTeam> get() = listOfNotNull(away, home)

    /** "football" of "football/nfl". */
    val sportKey: String get() = leagueId.substringBefore('/')

    fun team(id: String?): CardTeam? = if (id == null) null else teams.firstOrNull { it.id == id }
}

/** Quarters or halves before overtime: men's college basketball plays two halves, every other league here four quarters. */
internal fun cardRegulationPeriods(leagueId: String): Int = when {
    leagueId == "basketball/mens-college-basketball" -> 2
    leagueId.startsWith("hockey/") -> 3
    leagueId.startsWith("soccer/") -> 2
    else -> 4
}

/** The period and clock read from an event's status text; every part is null when the text doesn't say it. */
internal data class CardClock(
    val period: Int?,
    val seconds: Int?,
    val text: String?,
    val phase: CardPhase
)

private const val CLOCK = """\d{1,2}:\d{2}(?:\.\d+)?|\d{1,2}(?:\.\d+)?"""

/** "4th · 2:56": how the app writes a clock (see SportsFeeds.parseEvent). */
private val PERIOD_THEN_CLOCK = Regex("""^(.+?)\s*·\s*($CLOCK)$""")

/** "47.2 - 4th": the feed's own order, which the app leaves alone when the clock has no minutes. */
private val CLOCK_THEN_PERIOD = Regex("""^($CLOCK)\s*-\s*(.+)$""")
private val ORDINAL = Regex("""^(\d{1,2})(?:st|nd|rd|th)\b.*$""", RegexOption.IGNORE_CASE)
private val OVERTIME = Regex("""^(\d{0,2})(?:st|nd|rd|th)?\s*(?:OT|Overtime)$""", RegexOption.IGNORE_CASE)
private val PERIOD_END = Regex("""^End(?:\s+of)?(?:\s+the)?\s+(.+)$""", RegexOption.IGNORE_CASE)
private val INNING = Regex("""^(Top|Mid|Middle|Bot|Bottom)\.?\s+(?:of\s+)?(?:the\s+)?(\d{1,2})(?:st|nd|rd|th)?$""", RegexOption.IGNORE_CASE)
private val MINUTE = Regex("""^(\d{1,3})'?(?:\s*\+\s*\d{1,2}'?)?$""")

/** `4:32` is 272 s, `45.3` (under a minute) is 45 s; anything else is null. */
internal fun cardClockSeconds(text: String?): Int? {
    val t = text?.trim().orEmpty()
    if (t.isEmpty()) return null
    if (':' in t) {
        val m = t.substringBefore(':').toIntOrNull() ?: return null
        val s = t.substringAfter(':').toDoubleOrNull() ?: return null
        return m * 60 + s.toInt()
    }
    return t.toDoubleOrNull()?.toInt()
}

/** "4th", "2nd Half", "OT", "2OT", "2nd OT" as a period number; null for anything else. */
private fun periodNumberOf(word: String, leagueId: String): Int? {
    val w = word.trim()
    // Before the ordinals: "2nd OT" is not the 2nd quarter.
    OVERTIME.matchEntire(w)?.let { return cardRegulationPeriods(leagueId) + (it.groupValues[1].toIntOrNull() ?: 1) }
    ORDINAL.matchEntire(w)?.let { return it.groupValues[1].toIntOrNull()?.takeIf { n -> n > 0 } }
    return null
}

/**
 * The period and clock in the status text of a live game ("4th · 2:56", "47.2 - 4th", "End of 3rd", "Halftime",
 * "Top 5th", "72'"). This app's event keeps only the text, and the clutch rule of basketball needs the numbers.
 * A text that isn't understood gives nothing, and a rule that needs the clock then makes no card: a missing card is
 * better than one for every basket.
 */
internal fun parseCardClock(status: String?, statusCode: String?, leagueId: String): CardClock? {
    val text = status?.trim().orEmpty()
    if (statusCode == "halftime" || text.equals("Halftime", true) || text.equals("Half-time", true) || text.equals("HT", true)) {
        return CardClock(cardRegulationPeriods(leagueId) / 2, 0, null, CardPhase.HALFTIME)
    }
    if (text.isEmpty()) return null
    if (leagueId.startsWith("soccer/") || leagueId.startsWith("rugby")) {
        val minute = MINUTE.matchEntire(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return CardClock(null, minute * 60, text, CardPhase.IN_PLAY)
    }
    if (leagueId.startsWith("baseball/")) {
        INNING.matchEntire(text)?.let {
            val phase = when (it.groupValues[1].lowercase()) {
                "top" -> CardPhase.INNING_TOP
                "mid", "middle" -> CardPhase.INNING_MIDDLE
                else -> CardPhase.INNING_BOTTOM
            }
            return CardClock(it.groupValues[2].toIntOrNull(), null, null, phase)
        }
        PERIOD_END.matchEntire(text)?.let {
            val inning = ORDINAL.matchEntire(it.groupValues[1])?.groupValues?.get(1)?.toIntOrNull() ?: return null
            return CardClock(inning, null, null, CardPhase.PERIOD_OVER)
        }
        return null
    }
    if (leagueId.startsWith("hockey/") && (text.equals("SO", true) || text.contains("Shootout", true))) {
        return CardClock(cardRegulationPeriods(leagueId) + 2, null, null, CardPhase.SHOOTOUT)
    }
    PERIOD_THEN_CLOCK.matchEntire(text)?.let {
        val period = periodNumberOf(it.groupValues[1], leagueId) ?: return null
        return CardClock(period, cardClockSeconds(it.groupValues[2]), it.groupValues[2], CardPhase.IN_PLAY)
    }
    CLOCK_THEN_PERIOD.matchEntire(text)?.let {
        val period = periodNumberOf(it.groupValues[2], leagueId) ?: return null
        return CardClock(period, cardClockSeconds(it.groupValues[1]), it.groupValues[1], CardPhase.IN_PLAY)
    }
    PERIOD_END.matchEntire(text)?.let {
        val period = periodNumberOf(it.groupValues[1], leagueId) ?: return null
        return CardClock(period, 0, null, CardPhase.PERIOD_OVER)
    }
    // "OT" or "4th" alone: the period is known, the clock isn't.
    return periodNumberOf(text, leagueId)?.let { CardClock(it, null, null, CardPhase.IN_PLAY) }
}

private val DOWN = Regex("""\b([1-4])(?:st|nd|rd|th)\s*&\s*(\d{1,2}|Goal)\b(?:\s+at\s+(?:([A-Za-z&]{2,6})\s+)?(\d{1,2})\b)?""", RegexOption.IGNORE_CASE)

/** The down in "DET ball · 2nd & 7 at CHI 38"; null when there is none (after a score, at a kickoff). */
internal fun parseCardDown(situation: String?): CardDown? {
    val g = DOWN.find(situation.orEmpty())?.groupValues ?: return null
    return CardDown(
        down = g[1].toInt(),
        distance = g[2].toIntOrNull(),
        spotAbbr = g[3].ifEmpty { null },
        spotYard = g[4].toIntOrNull()
    )
}

private fun cardTeamOf(side: Side): CardTeam =
    CardTeam(side.team.id, side.team.name, side.team.abbr, side.score?.trim()?.toIntOrNull())

/**
 * This event as the card rules see it, or null when no rule can use it: an event with neither two teams nor a race
 * (a fight card, a golf or tennis tournament, a show found in the guide).
 */
internal fun SportsEvent.toCardGame(): CardGame? {
    val racing = leagueId.startsWith("racing/")
    val a = away
    val h = home
    if (!racing && (a == null || h == null)) return null
    val cardState = when (state) {
        GameState.PRE -> CardGameState.SCHEDULED
        GameState.LIVE -> CardGameState.LIVE
        GameState.POST -> CardGameState.FINISHED
        GameState.OFF -> CardGameState.NONE
    }
    if (racing) {
        return CardGame(
            id = id, leagueId = leagueId, state = cardState, startMs = startMs, title = title,
            // The weekend is one event and its state is that of one session. It is only over ([GameState.POST]) once the
            // race is, and that state carries no note code. A weekend read without its sessions has no race code while
            // it is on, so it never starts a card.
            raceSession = noteCode == "race" || noteCode == "race_live" || state == GameState.POST,
            espnId = espnId
        )
    }
    val live = state == GameState.LIVE
    val clock = if (live) parseCardClock(status, statusCode, leagueId) else null
    val football = leagueId.startsWith("football/")
    return CardGame(
        id = id, leagueId = leagueId, state = cardState, startMs = startMs, title = title,
        away = a?.let(::cardTeamOf),
        home = h?.let(::cardTeamOf),
        period = clock?.period,
        clockSeconds = clock?.seconds,
        clock = clock?.text,
        phase = clock?.phase ?: CardPhase.IN_PLAY,
        ballTeamId = if (live && football) sides.firstOrNull { it.onOffense }?.team?.id else null,
        down = if (live && football) parseCardDown(situation) else null,
        espnId = espnId
    )
}
