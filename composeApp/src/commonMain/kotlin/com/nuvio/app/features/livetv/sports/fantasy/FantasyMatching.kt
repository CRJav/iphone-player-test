package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent

/*
 * Which athlete and which game of the feed belong to a Sleeper player: by the feed's id when Sleeper has it, otherwise
 * by the full name on the same team, and the position when two share a name. A team defense goes by its team.
 */

internal const val FANTASY_LEAGUE_ID = "football/nfl"
internal const val FANTASY_DEFENSE = "DEF"

/** The one team the two spell differently. */
private val SLEEPER_TO_FEED_TEAM = mapOf("WAS" to "WSH")
private val SLEEPER_TO_FEED_POSITION = mapOf("K" to "PK")

private val NAME_SUFFIXES = setOf("jr", "sr", "ii", "iii", "iv", "v")
private val NAME_PUNCTUATION = Regex("[.'’\\-]")
private val NAME_SPACES = Regex("\\s+")

internal fun fantasyFeedTeam(sleeperTeam: String): String = sleeperTeam.uppercase().let { SLEEPER_TO_FEED_TEAM[it] ?: it }

internal fun fantasyNormalName(name: String): String =
    name.lowercase().replace(NAME_PUNCTUATION, "").split(NAME_SPACES).filter { it.isNotBlank() && it !in NAME_SUFFIXES }.joinToString(" ")

/** [player]'s id in the feed; null for a defense, without a team, or when no name or more than one fits. */
internal fun fantasyMatchAthlete(player: SleeperPlayer, athletes: List<FantasyAthlete>): String? {
    if (player.position == FANTASY_DEFENSE) return null
    player.espnId?.let { return it }
    val team = player.team?.let(::fantasyFeedTeam) ?: return null
    val name = fantasyNormalName(player.displayName ?: return null)
    val same = athletes.filter { it.teamAbbr.equals(team, ignoreCase = true) && fantasyNormalName(it.fullName) == name }
    if (same.size <= 1) return same.firstOrNull()?.id
    val position = player.position?.let { SLEEPER_TO_FEED_POSITION[it] ?: it } ?: return null
    return same.filter { it.position == position }.singleOrNull()?.id
}

private fun SportsEvent.sideOf(feedTeam: String): Side? = sides.firstOrNull { it.team.abbr.equals(feedTeam, ignoreCase = true) }

/** [sleeperTeam]'s game that starts in [window]; postponed ones don't count. */
internal fun fantasyGameOf(sleeperTeam: String?, games: List<SportsEvent>, window: LongRange): SportsEvent? {
    val team = sleeperTeam?.let(::fantasyFeedTeam) ?: return null
    return games.filter { it.leagueId == FANTASY_LEAGUE_ID && it.startMs in window && it.state != GameState.OFF && it.sideOf(team) != null }
        .minByOrNull { it.startMs }
}

/** The NFL games in [games] a player of [starters] has a team in. */
internal fun fantasyStarterGames(games: List<SportsEvent>, starters: List<SleeperPlayer>): List<SportsEvent> {
    val teams = starters.mapNotNullTo(HashSet()) { it.team?.let(::fantasyFeedTeam) }
    return games.filter { g -> g.leagueId == FANTASY_LEAGUE_ID && teams.any { g.sideOf(it) != null } }
}

/** The feed's ids of the teams in [games] whose roster must be read: those of starters without an id of their own. */
internal fun fantasyRostersNeeded(starters: List<SleeperPlayer>, games: List<SportsEvent>): Set<String> {
    val teams = starters.filter { it.espnId == null && it.position != FANTASY_DEFENSE }.mapNotNullTo(HashSet()) { it.team?.let(::fantasyFeedTeam) }
    return teams.mapNotNullTo(HashSet()) { team -> games.firstNotNullOfOrNull { it.sideOf(team) }?.team?.id }
}

/** A starter as the play list knows him: [athleteId], or for a team defense [teamId]. [position]: for the points that go by it. */
internal data class FantasyStarterRef(
    val playerId: String,
    val shortName: String,
    val athleteId: String?,
    val teamId: String?,
    val position: String? = null
)

/** The starters of [games] that can be found in the play list; the others only show in the list of the team. */
internal fun fantasyStarterRefs(starters: List<SleeperPlayer>, games: List<SportsEvent>, athletes: List<FantasyAthlete>): List<FantasyStarterRef> =
    starters.mapNotNull { player ->
        if (player.position == FANTASY_DEFENSE) {
            val team = player.team?.let(::fantasyFeedTeam) ?: return@mapNotNull null
            val id = games.firstNotNullOfOrNull { it.sideOf(team) }?.team?.id ?: return@mapNotNull null
            FantasyStarterRef(player.playerId, player.shortName, null, id)
        } else {
            fantasyMatchAthlete(player, athletes)?.let { FantasyStarterRef(player.playerId, player.shortName, it, null, player.position) }
        }
    }
