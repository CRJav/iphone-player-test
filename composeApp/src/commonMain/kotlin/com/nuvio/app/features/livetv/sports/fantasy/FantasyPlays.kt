package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.data.liveTvJson
import com.nuvio.app.features.livetv.sports.SportsDates
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * The feed's play list read for fantasy: the same pages the big-play cards read, but here with the athletes of every
 * play. A type that isn't named below is OTHER and makes no pop-up.
 */

internal enum class FantasyPlayKind { PASS_COMPLETE, PASS_TOUCHDOWN, RUSH, RUSH_TOUCHDOWN, FIELD_GOAL_GOOD, FIELD_GOAL_MISSED, INTERCEPTION, FUMBLE_LOST, SACK, OTHER }

internal enum class FantasyRole { PASSER, RECEIVER, RUSHER, KICKER, PAT_SCORER, FUMBLER, SCORER, RETURNER, RECOVERER, OTHER }

internal data class FantasyParticipant(val athleteId: String, val role: FantasyRole)

internal data class FantasyPlay(
    val id: String,
    /** The play's place in the game. */
    val sequence: Long,
    val kind: FantasyPlayKind,
    /** Negative for a loss. */
    val yards: Int,
    /** The score after the play. */
    val awayScore: Int?,
    val homeScore: Int?,
    val scoringPlay: Boolean,
    /** When it happened, when the feed says so. */
    val wallclockMs: Long?,
    val participants: List<FantasyParticipant>,
    /** The scoring team, when the play names one. */
    val teamId: String? = null,
    /** The team with the ball at the snap or kick. */
    val startTeamId: String? = null,
    /** 6 for a touchdown. */
    val scoreValue: Int = 0,
    /** The feed's own word for the type; a kick's wording decides the special teams' points. */
    val typeText: String = ""
) {
    /** A touchdown by the team that didn't have the ball at the start; the type's text alone is unreliable. */
    val isDefenseOrSpecialTeamsTd: Boolean
        get() = scoringPlay && scoreValue == 6 && teamId != null && startTeamId != null && teamId != startTeamId

    /** Of the special teams (a kickoff, a punt, a blocked or missed field goal) rather than the defense. */
    val isKickReturnTd: Boolean
        get() = typeText.contains("Kickoff", ignoreCase = true) || typeText.contains("Punt", ignoreCase = true) ||
            typeText.contains("Field Goal", ignoreCase = true)

    fun rolesOf(athleteId: String): Set<FantasyRole> =
        participants.filter { it.athleteId == athleteId }.mapTo(HashSet()) { it.role }
}

/** One page of a game's play list; [plays] oldest first. */
internal data class FantasyPlaysPage(val pageCount: Int, val plays: List<FantasyPlay>)

/** An athlete on a team's roster, for a Sleeper player without the feed's own id. */
internal data class FantasyAthlete(val id: String, val fullName: String, val position: String?, val teamAbbr: String)

private val ATHLETE_REF = Regex("""/athletes/(\d+)""")
private val TEAM_REF = Regex("""/teams/(\d+)""")

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.whole(key: String): Int? = text(key)?.toDoubleOrNull()?.toInt()

private fun objectOf(body: String): JsonObject? = runCatching { liveTvJson.parseToJsonElement(body) }.getOrNull() as? JsonObject

/** A page of the play list; null when the text is not one. */
internal fun parseFantasyPlaysPage(body: String): FantasyPlaysPage? {
    val root = objectOf(body) ?: return null
    val items = root["items"] as? JsonArray ?: return null
    return FantasyPlaysPage(root.whole("pageCount") ?: 0, items.mapNotNull { (it as? JsonObject)?.let(::playOf) }.sortedBy { it.sequence })
}

private fun playOf(o: JsonObject): FantasyPlay? {
    val id = o.text("id") ?: return null
    val type = (o["type"] as? JsonObject)?.text("text")
    return FantasyPlay(
        id = id,
        sequence = o.text("sequenceNumber")?.toLongOrNull() ?: 0L,
        kind = kindOf(type),
        yards = o.whole("statYardage") ?: 0,
        awayScore = o.whole("awayScore"),
        homeScore = o.whole("homeScore"),
        scoringPlay = o.text("scoringPlay") == "true",
        wallclockMs = SportsDates.parseIso(o.text("wallclock")),
        participants = (o["participants"] as? JsonArray).orEmpty().mapNotNull(::participantOf),
        teamId = teamIdOf(o["team"]),
        startTeamId = teamIdOf((o["start"] as? JsonObject)?.get("team")),
        scoreValue = o.whole("scoreValue") ?: 0,
        typeText = type.orEmpty()
    )
}

private fun participantOf(element: JsonElement): FantasyParticipant? {
    val p = element as? JsonObject ?: return null
    val ref = (p["athlete"] as? JsonObject)?.text("\$ref") ?: return null
    val id = ATHLETE_REF.find(ref)?.groupValues?.get(1) ?: return null
    return FantasyParticipant(id, roleOf(p.text("type")))
}

private fun teamIdOf(team: JsonElement?): String? =
    (team as? JsonObject)?.text("\$ref")?.let { TEAM_REF.find(it)?.groupValues?.get(1) }

private fun kindOf(type: String?): FantasyPlayKind = when (type) {
    "Pass Reception" -> FantasyPlayKind.PASS_COMPLETE
    "Passing Touchdown" -> FantasyPlayKind.PASS_TOUCHDOWN
    "Rush" -> FantasyPlayKind.RUSH
    "Rushing Touchdown" -> FantasyPlayKind.RUSH_TOUCHDOWN
    "Field Goal Good" -> FantasyPlayKind.FIELD_GOAL_GOOD
    // A blocked kick is a miss for the kicker.
    "Field Goal Missed", "Blocked Field Goal" -> FantasyPlayKind.FIELD_GOAL_MISSED
    "Pass Interception Return", "Interception Return Touchdown" -> FantasyPlayKind.INTERCEPTION
    "Fumble Recovery (Opponent)" -> FantasyPlayKind.FUMBLE_LOST
    "Sack" -> FantasyPlayKind.SACK
    else -> FantasyPlayKind.OTHER
}

private fun roleOf(type: String?): FantasyRole = when (type) {
    "passer" -> FantasyRole.PASSER
    "receiver" -> FantasyRole.RECEIVER
    "rusher" -> FantasyRole.RUSHER
    "kicker" -> FantasyRole.KICKER
    "patScorer" -> FantasyRole.PAT_SCORER
    "fumbler" -> FantasyRole.FUMBLER
    "scorer" -> FantasyRole.SCORER
    "returner" -> FantasyRole.RETURNER
    "recoverer" -> FantasyRole.RECOVERER
    else -> FantasyRole.OTHER
}

/** A team's roster (`athletes[].items[]`); null when the text is not one. */
internal fun parseFantasyTeamRoster(body: String): List<FantasyAthlete>? {
    val root = objectOf(body) ?: return null
    val team = (root["team"] as? JsonObject)?.text("abbreviation") ?: return null
    val groups = root["athletes"] as? JsonArray ?: return null
    return groups.flatMap { group -> ((group as? JsonObject)?.get("items") as? JsonArray).orEmpty() }.mapNotNull { element ->
        val a = element as? JsonObject ?: return@mapNotNull null
        val id = a.text("id") ?: return@mapNotNull null
        val name = a.text("fullName") ?: a.text("displayName") ?: return@mapNotNull null
        FantasyAthlete(id, name, (a["position"] as? JsonObject)?.text("abbreviation"), team)
    }
}
