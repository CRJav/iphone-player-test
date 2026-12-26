package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.sports.cards.launchSafely
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A team to choose; [name] is null when neither the team nor its owner has one: the screen numbers it by [rosterId]. */
internal class FantasyTeamRow(val rosterId: Int, val name: String?)

internal enum class FantasyConnectError {
    /** No such user or league, or a text that can't be either. */
    NOT_FOUND,
    /** The user is in no league this season. */
    NO_LEAGUES,
    /** The league hasn't drafted, or is over. */
    LEAGUE_NOT_RUNNING,
    /** Sleeper didn't answer. */
    NO_ANSWER
}

internal sealed interface FantasyConnectState {
    data object Idle : FantasyConnectState
    data object Busy : FantasyConnectState
    /** Only rows that are READY can be picked. */
    class PickLeague(val rows: List<FantasyLeagueRow>) : FantasyConnectState
    class PickTeam(val leagueName: String, val teams: List<FantasyTeamRow>) : FantasyConnectState
    class Error(val kind: FantasyConnectError) : FantasyConnectState
    /** Connected: the dialog can close. */
    data object Done : FantasyConnectState
}

/**
 * From what the viewer types to a connected team: a username, then a league when there is a choice, then the team when it
 * can't be told; or a league's number and then the team. One per dialog, on the dialog's main-thread [scope].
 */
internal class FantasyConnect(private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<FantasyConnectState>(FantasyConnectState.Idle)
    val state: StateFlow<FantasyConnectState> = _state.asStateFlow()

    private var job: Job? = null
    /** Only until the team is known; never saved. */
    private var userId: String? = null
    private var league: SleeperLeague? = null

    fun submit(text: String) = go {
        userId = null
        league = null
        when (val input = fantasyInput(text)) {
            FantasyInput.Invalid -> FantasyConnectState.Error(FantasyConnectError.NOT_FOUND)
            is FantasyInput.LeagueNumber -> byNumber(input.id)
            is FantasyInput.Username -> byName(input.name)
        }
    }

    fun pickLeague(row: FantasyLeagueRow) {
        if (row.availability == FantasyLeagueAvailability.READY) go { teamsOf(row.league) }
    }

    fun pickTeam(team: FantasyTeamRow) {
        val chosen = league ?: return
        go { connect(chosen, team.rosterId, team.name) }
    }

    private fun go(step: suspend () -> FantasyConnectState) {
        job?.cancel()
        _state.value = FantasyConnectState.Busy
        job = scope.launchSafely { _state.value = step() }
    }

    private suspend fun byName(name: String): FantasyConnectState {
        val user = SleeperSource.user(name) ?: return noAnswer
        val id = parseSleeperUser(user)?.userId ?: return FantasyConnectState.Error(FantasyConnectError.NOT_FOUND)
        userId = id
        val season = SleeperSource.state()?.let(::parseSleeperState)?.season ?: return noAnswer
        val leagues = SleeperSource.leagues(id, season) ?: return noAnswer
        val rows = fantasyLeagueRows(parseSleeperLeagues(leagues).orEmpty())
        if (rows.isEmpty()) return FantasyConnectState.Error(FantasyConnectError.NO_LEAGUES)
        val only = fantasyAutoPickLeague(rows) ?: return FantasyConnectState.PickLeague(rows)
        return teamsOf(only)
    }

    private suspend fun byNumber(id: String): FantasyConnectState {
        val found = parseSleeperLeague(SleeperSource.league(id) ?: return noAnswer)
        if (found == null || (found.sport != null && found.sport != "nfl")) return FantasyConnectState.Error(FantasyConnectError.NOT_FOUND)
        if (fantasyLeagueAvailability(found) != FantasyLeagueAvailability.READY) return FantasyConnectState.Error(FantasyConnectError.LEAGUE_NOT_RUNNING)
        return teamsOf(found)
    }

    /** Connects the user's own team, or asks which one it is. */
    private suspend fun teamsOf(chosen: SleeperLeague): FantasyConnectState {
        league = chosen
        val rosters = SleeperSource.rosters(chosen.leagueId)?.let(::parseSleeperRosters)
        if (rosters.isNullOrEmpty()) return noAnswer
        val users = SleeperSource.users(chosen.leagueId)?.let(::parseSleeperLeagueUsers).orEmpty()
        val own = userId?.let { fantasyRosterOf(rosters, it) }
        if (own != null) return connect(chosen, own.rosterId, fantasyTeamName(own.rosterId, rosters, users))
        return FantasyConnectState.PickTeam(chosen.name, rosters.sortedBy { it.rosterId }.map { FantasyTeamRow(it.rosterId, fantasyTeamName(it.rosterId, rosters, users)) })
    }

    private suspend fun connect(chosen: SleeperLeague, rosterId: Int, teamName: String?): FantasyConnectState {
        FantasyLive.connect(FantasyConnection(chosen.leagueId, chosen.name, rosterId, teamName))
        return FantasyConnectState.Done
    }

    private val noAnswer: FantasyConnectState get() = FantasyConnectState.Error(FantasyConnectError.NO_ANSWER)
}
