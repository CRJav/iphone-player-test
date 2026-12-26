package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.data.liveTvJson
import com.nuvio.app.features.livetv.sports.SportsDates
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * The play list of one live game, as the feed's core service gives it: `plays?limit=25&page=<n>` answers `count`,
 * `pageIndex`, `pageSize`, `pageCount` and `items`, oldest play first. Only the newest page is worth reading. A page past
 * the end answers no items and the real `pageCount` in a few hundred bytes, so asking for page 1000 is a cheap way to
 * learn the newest page number (a full page is about 6 KB compressed). This file reads the text; it makes no request.
 */

/** Plays per page asked of the feed. */
internal const val PLAYS_PAGE_SIZE: Int = 25

/** A page number past any real page, see above. */
internal const val PLAYS_PROBE_PAGE: Int = 1000

/** Page requests for one game in one round, at most: a probe, the newest page, and a couple of pages that filled since. */
internal const val PLAYS_MAX_REQUESTS_PER_ROUND: Int = 4

private const val CORE_API_BASE: String = "https://sports.core.api.espn.com/v2/sports"

internal fun isFootballPlayLeague(leagueId: String): Boolean = leagueId == "football/nfl" || leagueId == "football/college-football"

internal fun isBasketballPlayLeague(leagueId: String): Boolean = leagueId == "basketball/nba"

internal fun isBaseballPlayLeague(leagueId: String): Boolean = leagueId == "baseball/mlb"

internal fun isHockeyPlayLeague(leagueId: String): Boolean = leagueId == "hockey/nhl"

internal fun isSoccerLeague(leagueId: String): Boolean = leagueId.startsWith("soccer/")

/** The leagues with a play list this app can judge: NFL, college football, NBA, MLB, NHL and every soccer league. */
internal fun hasPlayList(leagueId: String): Boolean =
    isFootballPlayLeague(leagueId) || isBasketballPlayLeague(leagueId) || isBaseballPlayLeague(leagueId) ||
        isHockeyPlayLeague(leagueId) || isSoccerLeague(leagueId)

/** Page [page] of a game's play list. [espnId] is the feed's id ([CardGame.espnId]), not the app's. */
internal fun corePlaysUrl(leagueId: String, espnId: String, page: Int): String {
    val sport = leagueId.substringBefore('/')
    val league = leagueId.substringAfter('/')
    return "$CORE_API_BASE/$sport/leagues/$league/events/$espnId/competitions/$espnId/plays?limit=$PLAYS_PAGE_SIZE&page=$page"
}

/**
 * The page to ask after [askedPage] answered [pageCount]: the next one while newer pages exist (one filled since the last
 * round), the newest when [askedPage] is past the end, null when it was the newest or the game has no plays yet.
 */
internal fun nextPlaysPage(askedPage: Int, pageCount: Int): Int? = when {
    pageCount <= 0 -> null
    askedPage > pageCount -> pageCount
    askedPage < pageCount -> maxOf(askedPage, 0) + 1
    else -> null
}

/** What a basketball play says beyond the common fields: [clockSeconds] are left in the period, [pointsAttempted] is 0 for a play that is no shot, 1 for a free throw. */
internal data class BasketballFields(
    val period: Int,
    val clockSeconds: Double?,
    val shootingPlay: Boolean,
    val pointsAttempted: Int
)

/**
 * What a soccer play says beyond the common fields. [x] and [y] are 0..100 of the pitch, seen from the shooting team: the
 * goal it attacks is at X 100, in both halves.
 */
internal data class SoccerFields(
    val x: Double?,
    val y: Double?,
    val penaltyKick: Boolean,
    val ownGoal: Boolean,
    val shootout: Boolean
)

/** One play, trimmed to what the rules read. */
internal data class CorePlay(
    val id: String,
    /** The order of the plays in the game. */
    val sequence: Long,
    /** The kind of play in the feed's words: "Pass Reception", "Sack", "Shot On Target", "Play Result"... */
    val typeText: String?,
    /** The short sentence when the feed has one, else the long one. */
    val text: String,
    val longText: String = "",
    /** Football: yards gained, negative for a loss. */
    val yards: Int = 0,
    val scoringPlay: Boolean = false,
    val scoreValue: Int? = null,
    val isTurnover: Boolean = false,
    /** The team the feed credits: the scoring team, the intercepting team, but on a sack the team that was sacked. */
    val teamId: String? = null,
    /** Football: the team with the ball at the snap, and at the end of the play. */
    val startTeamId: String? = null,
    val endTeamId: String? = null,
    val startDown: Int? = null,
    val startDistance: Int? = null,
    /** 1 with the same team is a first down. */
    val endDown: Int? = null,
    /** The score after the play. */
    val awayScore: Int? = null,
    val homeScore: Int? = null,
    /** When it happened, when the feed says so. */
    val wallclockMs: Long? = null,
    /** Hockey counts its clock up: seconds played in the period. */
    val period: Int? = null,
    val clockSeconds: Int? = null,
    /** Hockey: "penalty-shot" among others. */
    val strength: String? = null,
    val shotInfo: String? = null,
    /** Baseball: shared by the pitches and the result of one plate appearance. */
    val atBatId: String? = null,
    /** Baseball: the feed gave a spot where the ball was hit to, so it was put in play. */
    val hitSpot: Boolean = false,
    val basketball: BasketballFields? = null,
    val soccer: SoccerFields? = null
)

/** One page of the play list; [plays] oldest first. */
internal data class CorePlaysPage(val count: Int, val pageIndex: Int, val pageCount: Int, val plays: List<CorePlay>)

private val TEAM_REF = Regex("""/teams/(\d+)""")

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject.number(key: String): Double? = text(key)?.toDoubleOrNull()
private fun JsonObject.whole(key: String): Int? = number(key)?.toInt()
private fun JsonObject.flag(key: String): Boolean = text(key) == "true"
private fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject

private fun teamIdOf(team: JsonObject?): String? = team?.text("\$ref")?.let { TEAM_REF.find(it)?.groupValues?.get(1) }

/** A page of the play list; null when the text is not one. A play that can't be put in order is skipped. */
internal fun parseCorePlaysPage(body: String): CorePlaysPage? {
    val root = runCatching { liveTvJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    val items = root["items"] as? JsonArray ?: return null
    val pageSize = root.whole("pageSize") ?: PLAYS_PAGE_SIZE
    val before = ((root.whole("pageIndex") ?: 1) - 1).coerceAtLeast(0).toLong() * pageSize
    val plays = items.mapIndexedNotNull { i, item -> (item as? JsonObject)?.let { corePlayOf(it, before + i + 1) } }.sortedBy { it.sequence }
    return CorePlaysPage(
        count = root.whole("count") ?: plays.size,
        pageIndex = root.whole("pageIndex") ?: 0,
        pageCount = root.whole("pageCount") ?: 0,
        plays = plays
    )
}

/**
 * A play's place in the game. Baseball starts `sequenceNumber` again in every at-bat, but its play ids only grow. Soccer
 * has no `sequenceNumber` at all (every soccer play has the `penaltyKick` flag): the place in the list stands in.
 */
private fun sequenceOf(o: JsonObject, id: String, atBatId: String?, listPlace: Long): Long? {
    if (atBatId != null) id.toLongOrNull()?.let { return it }
    o.text("sequenceNumber")?.toLongOrNull()?.let { return it }
    return if (o.containsKey("penaltyKick")) listPlace else null
}

private fun corePlayOf(o: JsonObject, listPlace: Long): CorePlay? {
    val id = o.text("id") ?: return null
    val atBatId = o.text("atBatId")
    val sequence = sequenceOf(o, id, atBatId, listPlace) ?: return null
    val start = o.child("start")
    val end = o.child("end")
    return CorePlay(
        id = id,
        sequence = sequence,
        typeText = o.child("type")?.text("text"),
        text = o.text("shortText") ?: o.text("text").orEmpty(),
        longText = o.text("text").orEmpty(),
        yards = o.whole("statYardage") ?: 0,
        scoringPlay = o.flag("scoringPlay"),
        scoreValue = o.whole("scoreValue"),
        isTurnover = o.flag("isTurnover"),
        teamId = teamIdOf(o.child("team")),
        startTeamId = teamIdOf(start?.child("team")),
        endTeamId = teamIdOf(end?.child("team")),
        startDown = start?.whole("down"),
        startDistance = start?.whole("distance"),
        endDown = end?.whole("down"),
        awayScore = o.whole("awayScore"),
        homeScore = o.whole("homeScore"),
        wallclockMs = SportsDates.parseIso(o.text("wallclock")),
        period = o.child("period")?.whole("number"),
        clockSeconds = o.child("clock")?.whole("value"),
        strength = o.child("strength")?.text("abbreviation"),
        shotInfo = o.child("shotInfo")?.text("abbreviation"),
        atBatId = atBatId,
        hitSpot = o.child("hitCoordinate")?.let { it.number("x") != null && it.number("y") != null } ?: false,
        basketball = basketballFieldsOf(o),
        soccer = soccerFieldsOf(o)
    )
}

private fun basketballFieldsOf(o: JsonObject): BasketballFields? {
    val attempted = o.whole("pointsAttempted") ?: return null
    val period = o.child("period")?.whole("number") ?: return null
    return BasketballFields(period, o.child("clock")?.number("value"), o.flag("shootingPlay"), attempted)
}

private fun soccerFieldsOf(o: JsonObject): SoccerFields? {
    val f = SoccerFields(o.number("fieldPositionX"), o.number("fieldPositionY"), o.flag("penaltyKick"), o.flag("ownGoal"), o.flag("shootout"))
    return f.takeIf { it.x != null || it.y != null || it.penaltyKick || it.ownGoal || it.shootout }
}
