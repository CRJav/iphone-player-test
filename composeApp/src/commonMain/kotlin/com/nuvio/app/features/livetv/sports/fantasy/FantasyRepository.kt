package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.SportsPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Answers kept for [keepMs]. When a new one can't be had the old one goes on, and the next try waits. Use from one thread. */
internal class FantasyKept<T : Any>(private val keepMs: Long, private val now: () -> Long = LiveTvClock::nowMs) {
    private class Kept<T>(val value: T, val at: Long)

    private val kept = HashMap<String, Kept<T>>()
    private val failedAt = HashMap<String, Long>()

    suspend fun get(key: String, read: suspend () -> T?): T? {
        val old = kept[key]
        if (old != null && now() - old.at < keepMs) return old.value
        // With nothing to show the next try comes sooner.
        val retryMs = if (old == null) RETRY_EMPTY_MS else RETRY_MS
        val failed = failedAt[key]
        if (failed != null && now() - failed < retryMs) return old?.value
        val value = read()
        if (value == null) {
            failedAt[key] = now()
            return old?.value
        }
        failedAt.remove(key)
        kept[key] = Kept(value, now())
        return value
    }

    /** The next [get] asks again, however short ago the last try failed. */
    fun retryNow() = failedAt.clear()

    fun clear() {
        kept.clear()
        failedAt.clear()
    }

    private companion object {
        const val RETRY_MS = 10 * 60_000L
        const val RETRY_EMPTY_MS = 60_000L
    }
}

/** What the engine asks for that changes slowly, each kept as long as it is good; matchups and stats are the engine's to time. */
internal class FantasyRepository {
    private val states = FantasyKept<SleeperState>(HOUR)
    private val leagues = FantasyKept<SleeperLeague>(6 * HOUR)
    private val users = FantasyKept<List<SleeperLeagueUser>>(6 * HOUR)
    private val rosters = FantasyKept<List<SleeperRoster>>(HOUR)
    private val teams = FantasyKept<List<FantasyAthlete>>(24 * HOUR)

    suspend fun state(): SleeperState? = states.get("") { SleeperSource.state()?.let(::parseSleeperState) }

    suspend fun league(id: String): SleeperLeague? = leagues.get(id) { SleeperSource.league(id)?.let(::parseSleeperLeague) }

    suspend fun users(leagueId: String): List<SleeperLeagueUser> =
        users.get(leagueId) { SleeperSource.users(leagueId)?.let(::parseSleeperLeagueUsers) }.orEmpty()

    suspend fun rosters(leagueId: String): List<SleeperRoster> =
        rosters.get(leagueId) { SleeperSource.rosters(leagueId)?.let(::parseSleeperRosters) }.orEmpty()

    suspend fun matchups(leagueId: String, week: Int): List<SleeperMatchup>? =
        SleeperSource.matchups(leagueId, week)?.let(::parseSleeperMatchups)

    suspend fun stats(season: String, week: Int, playerIds: Set<String>): Map<String, Map<String, Double>>? =
        SleeperSource.stats(season, week)?.let { parseSleeperStats(it, playerIds) }

    /** The players of the feed's team [teamId]; empty when they can't be had. */
    suspend fun teamAthletes(teamId: String): List<FantasyAthlete> = teams.get(teamId) {
        try {
            parseFantasyTeamRoster(SportsPlatform.get("$TEAMS/$teamId/roster"))
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            null
        }
    }.orEmpty()

    /** What failed is asked for again at the next round, without the usual wait. */
    fun retryNow() {
        states.retryNow()
        users.retryNow()
        rosters.retryNow()
    }

    /** Everything of the league; the feed's rosters stay. */
    fun clear() {
        states.clear()
        leagues.clear()
        users.clear()
        rosters.clear()
    }

    private companion object {
        const val HOUR = 60 * 60_000L
        const val TEAMS = "https://site.api.espn.com/apis/site/v2/sports/football/nfl/teams"
    }
}
