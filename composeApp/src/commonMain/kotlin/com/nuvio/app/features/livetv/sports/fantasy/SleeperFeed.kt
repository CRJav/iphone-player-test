package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.data.liveTvJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/*
 * Sleeper's public read API: what its answers say, nothing about fetching them. It needs no sign-in. Points are whole
 * hundredths and scoring weights whole ten-thousandths, so nothing is ever added up in floating point.
 */

internal data class SleeperUser(val userId: String)

internal data class SleeperLeague(
    val leagueId: String,
    val name: String,
    /** `pre_draft`, `drafting`, `in_season`, `complete`, or a word not known here. */
    val status: String,
    val season: String,
    /** "nfl"; null when the answer doesn't say. */
    val sport: String?,
    /** `scoring_settings` in ten-thousandths of a point, e.g. `rec` 10000, `pass_yd` 400. */
    val scoring: Map<String, Long>
)

internal data class SleeperRoster(val rosterId: Int, val ownerId: String?, val coOwners: List<String>, val players: List<String>)

internal data class SleeperLeagueUser(val userId: String, val displayName: String?, val teamName: String?)

internal data class SleeperMatchup(
    val rosterId: Int,
    /** Rosters with the same id play each other this week; null on a bye. */
    val matchupId: Int?,
    /** League-scored total, in hundredths. */
    val points: Int,
    /** The week's lineup in slot order; "0" is an empty slot. */
    val starters: List<String>,
    /** League-scored points per slot, in [starters] order, in hundredths. */
    val startersPoints: List<Int>,
    val playersPoints: Map<String, Int>
)

/** [seasonStartDate]: "2030-09-05". */
internal data class SleeperState(val season: String, val week: Int, val seasonType: String, val seasonStartDate: String?)

internal data class SleeperPlayer(
    val playerId: String,
    val fullName: String?,
    val firstName: String?,
    val lastName: String?,
    val position: String?,
    val team: String?,
    val espnId: String?
) {
    /** A team defense has no full name: its city and name are the first and last one. Null when nothing is known. */
    val displayName: String?
        get() = fullName ?: listOfNotNull(firstName, lastName).joinToString(" ").ifBlank { null }

    /** The pop-up's name: the last name, or the team's name for a defense. */
    val shortName: String
        get() = lastName ?: displayName.orEmpty()
}

private fun root(body: String): JsonElement? = runCatching { liveTvJson.parseToJsonElement(body) }.getOrNull()

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

private fun JsonElement?.strings(): List<String> =
    (this as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()

private fun <T> JsonElement?.numberMap(convert: (Double) -> T): Map<String, T> {
    val out = HashMap<String, T>()
    (this as? JsonObject)?.forEach { (key, value) -> (value as? JsonPrimitive)?.doubleOrNull?.let { out[key] = convert(it) } }
    return out
}

private fun hundredths(points: Double): Int = (points * 100).roundToInt()

private fun <T> objects(body: String, item: (JsonObject) -> T?): List<T>? =
    (root(body) as? JsonArray)?.mapNotNull { element -> (element as? JsonObject)?.let(item) }

/** `/v1/user/<name>`; null for an unknown name (Sleeper answers `null`). */
internal fun parseSleeperUser(body: String): SleeperUser? =
    (root(body) as? JsonObject)?.text("user_id")?.let(::SleeperUser)

private fun leagueOf(o: JsonObject): SleeperLeague? {
    val id = o.text("league_id") ?: return null
    return SleeperLeague(
        leagueId = id,
        name = o.text("name").orEmpty(),
        status = o.text("status").orEmpty(),
        season = o.text("season").orEmpty(),
        sport = o.text("sport"),
        scoring = o["scoring_settings"].numberMap { (it * 10_000).roundToLong() }
    )
}

/** `/v1/user/<id>/leagues/nfl/<season>`. */
internal fun parseSleeperLeagues(body: String): List<SleeperLeague>? = objects(body, ::leagueOf)

/** `/v1/league/<id>`; null for an unknown number. */
internal fun parseSleeperLeague(body: String): SleeperLeague? = (root(body) as? JsonObject)?.let(::leagueOf)

/** `/v1/league/<id>/rosters`. */
internal fun parseSleeperRosters(body: String): List<SleeperRoster>? = objects(body) { o ->
    o.number("roster_id")?.let { SleeperRoster(it.toInt(), o.text("owner_id"), o["co_owners"].strings(), o["players"].strings()) }
}

/** `/v1/league/<id>/users`. */
internal fun parseSleeperLeagueUsers(body: String): List<SleeperLeagueUser>? = objects(body) { o ->
    o.text("user_id")?.let { SleeperLeagueUser(it, o.text("display_name"), (o["metadata"] as? JsonObject)?.text("team_name")?.trim()) }
}

/** `/v1/league/<id>/matchups/<week>`. */
internal fun parseSleeperMatchups(body: String): List<SleeperMatchup>? = objects(body) { o ->
    o.number("roster_id")?.let { id ->
        SleeperMatchup(
            rosterId = id.toInt(),
            matchupId = o.number("matchup_id")?.toInt(),
            points = hundredths(o.number("points") ?: 0.0),
            // Every place is kept, also one without a value: [startersPoints] goes by the same order.
            starters = (o["starters"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull ?: "0" } ?: emptyList(),
            startersPoints = (o["starters_points"] as? JsonArray)?.map { hundredths((it as? JsonPrimitive)?.doubleOrNull ?: 0.0) } ?: emptyList(),
            playersPoints = o["players_points"].numberMap(::hundredths)
        )
    }
}

/** `/v1/state/nfl`: the current season and week. */
internal fun parseSleeperState(body: String): SleeperState? {
    val o = root(body) as? JsonObject ?: return null
    return SleeperState(
        season = o.text("season") ?: return null,
        week = o.number("week")?.toInt() ?: return null,
        seasonType = o.text("season_type") ?: "regular",
        seasonStartDate = o.text("season_start_date")
    )
}

private val PLAYER_ID = Regex(""""player_id"\s*:\s*"([^"]+)"""")

/**
 * The weekly stats of [playerIds], by player id. The list has a row for every player of the league (over 2,000), so the
 * rows are cut out of the text first and only the wanted ones are parsed. Null when the text is not such a list.
 */
internal fun parseSleeperStats(body: String, playerIds: Set<String>): Map<String, Map<String, Double>>? {
    if (body.firstOrNull { !it.isWhitespace() } != '[') return null
    val out = HashMap<String, Map<String, Double>>()
    val whole = forEachTopObject(body) { from, to ->
        val row = body.substring(from, to)
        if (PLAYER_ID.findAll(row).any { it.groupValues[1] in playerIds }) {
            val o = root(row) as? JsonObject
            val id = o?.text("player_id")
            if (o != null && id != null && id in playerIds) out[id] = o["stats"].numberMap { it }
        }
    }
    return if (whole) out else null
}

/** Calls [row] with the place of every object directly inside the list [text]; false when the text ends part-way. */
private inline fun forEachTopObject(text: String, row: (from: Int, to: Int) -> Unit): Boolean {
    var depth = 0
    var from = 0
    var inString = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (inString) {
            if (c == '\\') i++ else if (c == '"') inString = false
        } else when (c) {
            '"' -> inString = true
            '[', '{' -> {
                if (depth == 1) from = i
                depth++
            }
            ']', '}' -> {
                depth--
                if (depth == 1 && c == '}') row(from, i + 1)
            }
        }
        i++
    }
    return depth == 0 && !inString
}

// ---- Connecting ----

/** What the viewer typed to connect. */
internal sealed interface FantasyInput {
    class LeagueNumber(val id: String) : FantasyInput
    class Username(val name: String) : FantasyInput
    /** Can't be either, so nothing is asked. */
    data object Invalid : FantasyInput
}

private const val LEAGUE_NUMBER_MIN_DIGITS = 12
private val USERNAME = Regex("[A-Za-z0-9_.-]{1,64}")

/** Only digits, and at least 12 of them: a league's number. Anything else that is safe in an address: a username. */
internal fun fantasyInput(text: String): FantasyInput {
    val t = text.trim()
    return when {
        !USERNAME.matches(t) || t.all { it == '.' } -> FantasyInput.Invalid
        t.length >= LEAGUE_NUMBER_MIN_DIGITS && t.all { it in '0'..'9' } -> FantasyInput.LeagueNumber(t)
        else -> FantasyInput.Username(t)
    }
}

internal enum class FantasyLeagueAvailability { READY, NOT_DRAFTED, FINISHED }

internal data class FantasyLeagueRow(val league: SleeperLeague, val availability: FantasyLeagueAvailability)

/** Only the states known to have no games are refused: a word not known here may be the playoffs'. */
internal fun fantasyLeagueAvailability(league: SleeperLeague): FantasyLeagueAvailability = when (league.status) {
    "pre_draft", "drafting" -> FantasyLeagueAvailability.NOT_DRAFTED
    "complete" -> FantasyLeagueAvailability.FINISHED
    else -> FantasyLeagueAvailability.READY
}

/** The list to choose from: the leagues that can be chosen first. */
internal fun fantasyLeagueRows(leagues: List<SleeperLeague>): List<FantasyLeagueRow> =
    leagues.map { FantasyLeagueRow(it, fantasyLeagueAvailability(it)) }
        .sortedBy { if (it.availability == FantasyLeagueAvailability.READY) 0 else 1 }

/** The league taken without asking: the only one that can be chosen. */
internal fun fantasyAutoPickLeague(rows: List<FantasyLeagueRow>): SleeperLeague? =
    rows.filter { it.availability == FantasyLeagueAvailability.READY }.singleOrNull()?.league

/** The roster [userId] owns, or owns together with someone. */
internal fun fantasyRosterOf(rosters: List<SleeperRoster>, userId: String): SleeperRoster? =
    rosters.firstOrNull { it.ownerId == userId } ?: rosters.firstOrNull { userId in it.coOwners }

/** The name of roster [rosterId]'s team, else its owner's; null when neither is known. */
internal fun fantasyTeamName(rosterId: Int, rosters: List<SleeperRoster>, users: List<SleeperLeagueUser>): String? {
    val owner = rosters.firstOrNull { it.rosterId == rosterId }?.ownerId ?: return null
    val user = users.firstOrNull { it.userId == owner } ?: return null
    return user.teamName ?: user.displayName
}
