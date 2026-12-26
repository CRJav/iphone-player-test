package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.cards.CardEvent
import com.nuvio.app.features.livetv.sports.cards.CardGame
import com.nuvio.app.features.livetv.sports.cards.CardGameState
import com.nuvio.app.features.livetv.sports.cards.CardKind
import com.nuvio.app.features.livetv.sports.cards.CardWord

/* Which starter did what on a play, which of it is new, and what of it is worth a pop-up. Pure; times are passed in. */

internal enum class FantasyAction {
    CATCH, PASS, RUN, TD_CATCH, TD_PASS, TD_RUN, FIELD_GOAL, MISSED_FIELD_GOAL, INTERCEPTION_THROWN, FUMBLE_LOST, EXTRA_POINT,
    /** A return for a touchdown by a player, and one credited to a team defense. */
    TD_RETURN, DEF_TD;

    val isTouchdown: Boolean get() = this == TD_CATCH || this == TD_PASS || this == TD_RUN || this == TD_RETURN || this == DEF_TD
}

/** The game's score after a touchdown. */
internal data class FantasyScoreLine(val awayAbbr: String, val awayScore: Int, val homeAbbr: String, val homeScore: Int)

/** One starter's part in one play. [points] are hundredths; [score] is set on touchdowns only. */
internal data class FantasyPlayLine(
    val playId: String,
    val playerId: String,
    val playerName: String,
    val action: FantasyAction,
    val yards: Int,
    val points: Int,
    val score: FantasyScoreLine?,
    val wallclockMs: Long?
)

/** [gameId]: the app's own id of the real game, for the score delay. [atMs]: when the play happened, or was seen. */
internal data class FantasyPopup(val line: FantasyPlayLine, val gameId: String, val atMs: Long)

/** What a player with [roles] did on a play; null when it is nothing to tell (a tackle). */
internal fun fantasyAction(kind: FantasyPlayKind, roles: Set<FantasyRole>, defenseTd: Boolean): FantasyAction? {
    if (defenseTd && FantasyRole.SCORER in roles) return FantasyAction.TD_RETURN
    val action = when (kind) {
        FantasyPlayKind.PASS_COMPLETE -> when {
            FantasyRole.RECEIVER in roles -> FantasyAction.CATCH
            FantasyRole.PASSER in roles -> FantasyAction.PASS
            else -> null
        }
        FantasyPlayKind.PASS_TOUCHDOWN -> when {
            FantasyRole.RECEIVER in roles -> FantasyAction.TD_CATCH
            FantasyRole.PASSER in roles -> FantasyAction.TD_PASS
            else -> null
        }
        FantasyPlayKind.RUSH -> FantasyAction.RUN.takeIf { FantasyRole.RUSHER in roles }
        FantasyPlayKind.RUSH_TOUCHDOWN -> FantasyAction.TD_RUN.takeIf { FantasyRole.RUSHER in roles }
        FantasyPlayKind.FIELD_GOAL_GOOD -> FantasyAction.FIELD_GOAL.takeIf { FantasyRole.KICKER in roles }
        FantasyPlayKind.FIELD_GOAL_MISSED -> FantasyAction.MISSED_FIELD_GOAL.takeIf { FantasyRole.KICKER in roles }
        FantasyPlayKind.INTERCEPTION -> FantasyAction.INTERCEPTION_THROWN.takeIf { FantasyRole.PASSER in roles }
        FantasyPlayKind.FUMBLE_LOST -> when {
            FantasyRole.FUMBLER in roles -> FantasyAction.FUMBLE_LOST
            FantasyRole.RECEIVER in roles -> FantasyAction.CATCH
            FantasyRole.RUSHER in roles -> FantasyAction.RUN
            FantasyRole.PASSER in roles -> FantasyAction.PASS
            else -> null
        }
        FantasyPlayKind.SACK, FantasyPlayKind.OTHER -> null
    }
    return action ?: FantasyAction.EXTRA_POINT.takeIf { FantasyRole.PAT_SCORER in roles }
}

/** One line for every starter with a part in [play]. */
internal fun fantasyPlayLines(play: FantasyPlay, starters: List<FantasyStarterRef>, scoring: Map<String, Long>, game: SportsEvent): List<FantasyPlayLine> =
    starters.mapNotNull { starter ->
        val action: FantasyAction
        val points: Int
        if (starter.athleteId == null) {
            if (!play.isDefenseOrSpecialTeamsTd || play.teamId != starter.teamId) return@mapNotNull null
            action = FantasyAction.DEF_TD
            points = fantasyDefenseTdPoints(play, scoring)
        } else {
            action = fantasyAction(play.kind, play.rolesOf(starter.athleteId), play.isDefenseOrSpecialTeamsTd) ?: return@mapNotNull null
            points = fantasyPlayPoints(play, starter.athleteId, scoring, starter.position)
        }
        FantasyPlayLine(
            playId = play.id,
            playerId = starter.playerId,
            playerName = starter.shortName,
            action = action,
            yards = play.yards,
            points = points,
            score = if (action.isTouchdown) scoreLine(play, game) else null,
            wallclockMs = play.wallclockMs
        )
    }

private fun scoreLine(play: FantasyPlay, game: SportsEvent): FantasyScoreLine? = FantasyScoreLine(
    awayAbbr = game.away?.team?.abbr ?: return null,
    awayScore = play.awayScore ?: return null,
    homeAbbr = game.home?.team?.abbr ?: return null,
    homeScore = play.homeScore ?: return null
)

/** A pop-up is for 1 point or more, in hundredths. */
private const val POPUP_MIN_POINTS = 100

/** A play that comes to light this late is old news. */
private const val POPUP_MAX_AGE_MS = 5 * 60_000L

/** The pop-ups of [lines], new ones of game [gameId]. */
internal fun fantasyPopups(lines: List<FantasyPlayLine>, gameId: String, nowMs: Long): List<FantasyPopup> =
    lines.filter { it.points >= POPUP_MIN_POINTS && (it.wallclockMs == null || nowMs - it.wallclockMs <= POPUP_MAX_AGE_MS) }
        .map { FantasyPopup(it, gameId, it.wallclockMs ?: nowMs) }

/**
 * Which lines are new since the last read. The feed adds the extra point to a touchdown play it already sent, so a play
 * is known per player and action. A game's first read is only remembered: opening a player mid-game tells of no old play.
 */
internal class FantasyPlayTracker {
    private val seen = HashMap<String, MutableSet<String>>()

    fun update(gameId: String, lines: List<FantasyPlayLine>): List<FantasyPlayLine> {
        val keys = seen[gameId]
        if (keys == null) {
            seen[gameId] = lines.mapTo(HashSet()) { key(it) }
            return emptyList()
        }
        return lines.filter { keys.add(key(it)) }
    }

    private fun key(line: FantasyPlayLine) = "${line.playId}|${line.playerId}|${line.action}"

    fun retainOnly(gameIds: Set<String>) { seen.keys.retainAll(gameIds) }

    fun clear() = seen.clear()
}

/** The game id every pop-up has in the card queue, whatever its real game. */
internal const val FANTASY_CARD_GAME_ID = "fantasy"

/**
 * The pop-up as the card queue takes it. One id for all of them: together they get the places one game has in the queue,
 * and none counts as the game being watched. So whoever offers it must take the delay, and whether it may show, from
 * [FantasyPopup.gameId]. The word is only for the order: touchdowns first, then field goals, then the rest with the big plays.
 */
internal fun fantasyCardEvent(popup: FantasyPopup): CardEvent {
    val (kind, word) = when {
        popup.line.action.isTouchdown -> CardKind.SCORE to CardWord.TOUCHDOWN
        popup.line.action == FantasyAction.FIELD_GOAL -> CardKind.SCORE to CardWord.FIELD_GOAL
        else -> CardKind.BIG_PLAY to CardWord.LONG_CATCH
    }
    val game = CardGame(id = FANTASY_CARD_GAME_ID, leagueId = FANTASY_LEAGUE_ID, state = CardGameState.LIVE, startMs = 0L)
    return CardEvent(kind, word, game, popup.atMs, fantasy = popup)
}
