package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import kotlin.math.abs

/*
 * The team's page: both totals, then the starters with their points, short stats and game. Points are Sleeper's own,
 * scored by the league's rules, in hundredths.
 */

internal data class FantasyRow(
    val playerId: String,
    /** Null while the names aren't there. */
    val name: String?,
    val position: String?,
    val team: String?,
    val points: Int,
    val stats: List<FantasyStat>,
    /** The app's id of his game this week, and how it stands; null when none is known. */
    val gameId: String?,
    val gameState: GameState?
)

internal data class FantasyPanel(
    val leagueName: String,
    val week: Int,
    /** Null: no name known, the screen says "My team". */
    val myTeamName: String?,
    val myPoints: Int,
    val opponentTeamName: String?,
    /** Null without an opponent this week. */
    val opponentPoints: Int?,
    val rows: List<FantasyRow>,
    /** The opponent's lineup; empty without one. */
    val opponentRows: List<FantasyRow> = emptyList()
) {
    /** Starters playing now, and those whose game is still to come. */
    val liveCount: Int get() = rows.count { it.gameState == GameState.LIVE }
    val toPlayCount: Int get() = rows.count { it.gameState == GameState.PRE }
}

private const val EMPTY_SLOT = "0"

/** The filled places of a lineup. */
internal fun SleeperMatchup.lineup(): List<String> = starters.filter { it != EMPTY_SLOT }

/** Who [mine] plays against this week; null without an opponent. */
internal fun opponentOf(mine: SleeperMatchup, matchups: List<SleeperMatchup>): SleeperMatchup? =
    mine.matchupId?.let { id -> matchups.firstOrNull { it.matchupId == id && it.rosterId != mine.rosterId } }

/** Null when roster [rosterId] has no part in this week's [matchups]. [games] are looked up in [window]. */
internal fun buildFantasyPanel(
    leagueName: String,
    week: Int,
    rosterId: Int,
    matchups: List<SleeperMatchup>,
    rosters: List<SleeperRoster>,
    users: List<SleeperLeagueUser>,
    players: Map<String, SleeperPlayer>,
    stats: Map<String, Map<String, Double>>,
    games: List<SportsEvent>,
    window: LongRange
): FantasyPanel? {
    val mine = matchups.firstOrNull { it.rosterId == rosterId } ?: return null
    val opponent = opponentOf(mine, matchups)
    fun rowsOf(matchup: SleeperMatchup): List<FantasyRow> = matchup.starters.mapIndexedNotNull { slot, id ->
        if (id == EMPTY_SLOT) return@mapIndexedNotNull null
        val player = players[id]
        val game = fantasyGameOf(player?.team, games, window)
        FantasyRow(
            playerId = id,
            name = player?.displayName,
            position = player?.position,
            team = player?.team,
            points = matchup.startersPoints.getOrNull(slot) ?: matchup.playersPoints[id] ?: 0,
            stats = fantasyStatLine(player?.position, stats[id].orEmpty()),
            gameId = game?.id,
            gameState = game?.state
        )
    }
    return FantasyPanel(
        leagueName = leagueName,
        week = week,
        myTeamName = fantasyTeamName(rosterId, rosters, users),
        myPoints = mine.points,
        opponentTeamName = opponent?.let { fantasyTeamName(it.rosterId, rosters, users) },
        opponentPoints = opponent?.points,
        rows = rowsOf(mine),
        opponentRows = opponent?.let(::rowsOf).orEmpty()
    )
}

// ---- Weeks ----

internal const val FANTASY_FIRST_WEEK = 1
internal const val FANTASY_LAST_WEEK = 18

private const val DAY_MS = 24 * 60 * 60_000L
private const val WEEK_MS = 7 * DAY_MS
/** Tuesday, 6 January 1970, 10:00 UTC: Monday night's game is long over, the next one far off. */
private const val FIRST_TUESDAY_MS = 5 * DAY_MS + 10 * 60 * 60_000L

/** The latest Tuesday 10:00 UTC at or before [ms]. */
private fun tuesdayBefore(ms: Long): Long = ms - (ms - FIRST_TUESDAY_MS).mod(WEEK_MS)

/** The week the league's year is in now; null outside the regular season, when there are no matchups. */
internal fun fantasyCurrentWeek(state: SleeperState): Int? =
    if (state.seasonType == "regular") state.week.coerceIn(FANTASY_FIRST_WEEK, FANTASY_LAST_WEEK) else null

/**
 * When the games of [week] start: from one Tuesday to the next. Counted from the season's first day; when that is more
 * than a week off the calendar (a wrong or missing date), the current week is the calendar's.
 */
internal fun fantasyWeekWindow(state: SleeperState, week: Int, nowMs: Long): LongRange {
    val current = fantasyCurrentWeek(state) ?: week
    val byCalendar = tuesdayBefore(nowMs)
    // Noon, so a first day that is itself a Tuesday counts as that week's.
    val bySeason = SportsDates.parseIso(state.seasonStartDate)?.let { tuesdayBefore(it + DAY_MS / 2) + (current - 1) * WEEK_MS }
    val start = (bySeason?.takeIf { abs(it - byCalendar) <= WEEK_MS } ?: byCalendar) + (week - current) * WEEK_MS
    return start until start + WEEK_MS
}
