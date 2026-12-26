package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.core.network.readBoundedResponseBody
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A client that keeps nothing of what it asks: the addresses hold a username or a league's number. */
internal expect fun createSleeperHttpClient(): HttpClient

/**
 * Asks Sleeper. Its addresses name a user or a league, so what goes wrong here is only ever null: no error text leaves
 * this object, and nothing is logged.
 */
internal object SleeperSource {
    private const val API = "https://api.sleeper.app/v1"
    private const val STATS = "https://api.sleeper.com/stats/nfl"
    const val PLAYERS_URL = "$API/players/nfl"

    private val client by lazy { createSleeperHttpClient() }

    /** [name] is a username or a user's id. "null" when there is no such user. */
    suspend fun user(name: String): String? = get("$API/user/$name")
    suspend fun leagues(userId: String, season: String): String? = get("$API/user/$userId/leagues/nfl/$season")
    suspend fun league(leagueId: String): String? = get("$API/league/$leagueId")
    suspend fun rosters(leagueId: String): String? = get("$API/league/$leagueId/rosters")
    suspend fun users(leagueId: String): String? = get("$API/league/$leagueId/users")
    suspend fun matchups(leagueId: String, week: Int): String? = get("$API/league/$leagueId/matchups/$week")
    suspend fun state(): String? = get("$API/state/nfl")
    suspend fun stats(season: String, week: Int): String? = get("$STATS/$season/$week?season_type=regular")

    /** The answer's text; "null" (Sleeper's own word) for something that doesn't exist; null when it couldn't be read. */
    private suspend fun get(url: String): String? = try {
        client.prepareGet(url) { header("Accept", "application/json") }.execute { response ->
            when (response.status.value) {
                in 200..299 -> readBoundedResponseBody(response.bodyAsChannel(), response.contentLength())
                404 -> "null"
                else -> null
            }
        }
    } catch (e: CancellationException) {
        // A timeout can come as one too: only the caller's own end goes on.
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    }
}
