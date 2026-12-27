package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.data.liveTvJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** The connected team. The username typed isn't kept: the league and the team's place in it are all that is asked for later. */
internal class FantasyConnection(val leagueId: String, val leagueName: String, val rosterId: Int, val teamName: String?)

internal class FantasySaved(val connection: FantasyConnection, val popupsOn: Boolean)

/** Everything fantasy keeps on this phone, in a folder of its own: one connection for the phone, in no backup and no sync. */
internal object FantasyStore {
    const val DIR = "fantasy"
    private const val FILE = "connection.json"
    private const val OFFER_FILE = "fantasy_offer_hidden.txt"

    fun read(): FantasySaved? = LiveTvFiles.readSmall(DIR, FILE)?.let(::fantasySavedOf)

    fun write(saved: FantasySaved) = LiveTvFiles.writeSmall(DIR, FILE, fantasySavedText(saved))

    /** The "Connect Sleeper" card was hidden for good. Not in [DIR]: disconnecting a team doesn't bring it back. */
    fun offerHidden(): Boolean = LiveTvFiles.readSmall(LiveTvDirs.STATE, OFFER_FILE) != null

    fun hideOffer() = LiveTvFiles.writeSmall(LiveTvDirs.STATE, OFFER_FILE, "hidden")

    /** The connection first, then the players' list and whatever else is there. */
    fun deleteAll() {
        LiveTvFiles.delete(DIR, FILE)
        for (name in LiveTvFiles.list(DIR)) LiveTvFiles.delete(DIR, name)
    }
}

internal fun fantasySavedText(saved: FantasySaved): String {
    val c = saved.connection
    return JsonObject(
        mapOf(
            "league" to JsonPrimitive(c.leagueId), "name" to JsonPrimitive(c.leagueName), "roster" to JsonPrimitive(c.rosterId),
            "team" to JsonPrimitive(c.teamName), "popups" to JsonPrimitive(saved.popupsOn)
        )
    ).toString()
}

internal fun fantasySavedOf(text: String): FantasySaved? {
    val o = runCatching { liveTvJson.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
    fun value(key: String) = o[key] as? JsonPrimitive
    val connection = FantasyConnection(
        leagueId = value("league")?.contentOrNull ?: return null,
        leagueName = value("name")?.contentOrNull.orEmpty(),
        rosterId = value("roster")?.intOrNull ?: return null,
        teamName = value("team")?.contentOrNull
    )
    return FantasySaved(connection, value("popups")?.booleanOrNull ?: true)
}
