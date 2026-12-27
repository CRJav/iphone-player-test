package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.data.liveTvJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SportsSettingsEditTest {
    private fun json(raw: String) = liveTvJson.parseToJsonElement(raw) as JsonObject

    @Test
    fun phoneEditsPreserveTvSettingsAndOpaqueFutureFieldsAcrossRoundTrips() {
        val saved = """{"pinnedScores":false,"hideScores":false,"scoreDelaySeconds":45,
            "future":{"nested":[true,null,{"id":9007199254740993,"ratio":0.1234567890123456789}]},
            "futureNull":null,"futureList":["keep",2]}"""
        val first = editSportsSettingsJson(saved) { it.copy(hideScores = true) }
        val second = editSportsSettingsJson(first) { it.copy(preferredGroups = setOf("us sports", "espn+")) }
        val original = json(saved)
        val result = json(second)
        for (key in listOf("pinnedScores", "future", "futureNull", "futureList")) {
            assertEquals(original[key], result[key], key)
        }
        val typed = SportsSettings.fromJson(second)
        assertEquals(true, typed.hideScores)
        assertEquals(45, typed.scoreDelaySeconds)
        assertEquals(setOf("us sports", "espn+"), typed.preferredGroups)
    }

    @Test
    fun typedValuesRemainCanonicalWhileUnrecognizedKeysSurvive() {
        val updated = json(editSportsSettingsJson("""{"hideScores":"true","scoreDelaySeconds":-5,"onlyMyChannels":true,"newOption":false}""") {
            it.copy(hideScores = false)
        })
        assertEquals(JsonPrimitive(false), updated["hideScores"])
        assertEquals(JsonPrimitive(0), updated["scoreDelaySeconds"])
        assertEquals(JsonPrimitive(true), updated["onlyMyChannels"])
        assertEquals(JsonPrimitive(false), updated["newOption"])
    }

    @Test
    fun aLiveGamePlaysAtATapUntilAnotherModeIsPicked() {
        assertEquals(SportsAutoplayMode.IMMEDIATE, SportsSettings.fromJson("{}").gameAutoplay)
        // An edit of something else saves no choice.
        assertFalse("gameAutoplay" in json(editSportsSettingsJson("{}") { it.copy(hideScores = true) }))
        for (mode in SportsAutoplayMode.entries) {
            assertEquals(mode, SportsSettings.fromJson(editSportsSettingsJson("{}") { it.copy(gameAutoplayChoice = mode) }).gameAutoplay)
        }
    }

    @Test
    fun invalidOrMissingSavedSettingsStillAllowAnEdit() {
        for (raw in listOf(null, "", "broken", "[]", "null")) {
            val edited = SportsSettings.fromJson(editSportsSettingsJson(raw) { it.copy(preferredGroups = setOf("sport")) })
            assertEquals(SportsSettings(preferredGroups = setOf("sport")), edited)
        }
    }

    @Test
    fun editingOneSnapshotDoesNotCarryOpaqueFieldsToAnotherSnapshot() {
        val first = json(editSportsSettingsJson("""{"pinnedScores":false,"future":"first"}""") { it.copy(hideScores = true) })
        val second = json(editSportsSettingsJson("""{"future":"second"}""") { it.copy(hideScores = true) })
        assertEquals(JsonPrimitive(false), first["pinnedScores"])
        assertEquals(JsonPrimitive("second"), second["future"])
        assertFalse("pinnedScores" in second)
    }

    @Test
    fun cardSettingsHaveTheirDefaultsAndSurviveARoundTrip() {
        val defaults = SportsSettings.fromJson(null)
        assertEquals(false, defaults.scoreCards)
        assertEquals(emptyMap<String, String>(), defaults.cardChoices)
        assertEquals(15, defaults.cardSeconds)
        assertEquals(false, defaults.bigPlaysWhileFollowing)
        assertEquals(false, defaults.followOnlyMyLeagues)
        assertEquals(3, defaults.followQuietMinutes)
        assertEquals(emptyList<String>(), defaults.followOrder)
        assertEquals(true, defaults.switchInWindow)
        assertEquals(false, defaults.goalNotificationsAway)
        assertEquals(false, defaults.gameNotificationsAway)
        val chosen = SportsSettings(
            scoreCards = true, cardChoices = mapOf("football/nfl" to "ALL|BIG", "soccer" to "SCORES|NONE"),
            cardSeconds = 7, bigPlaysWhileFollowing = true, followOnlyMyLeagues = true, followQuietMinutes = 1,
            followOrder = listOf("nba", "nfl"),
            switchInWindow = false, goalNotificationsAway = true, gameNotificationsAway = true,
        )
        assertEquals(chosen, SportsSettings.fromJson(chosen.toJson()))
    }

    @Test
    fun theQuietTimeTakesOverTheOldSwitch() {
        fun minutes(raw: String) = SportsSettings.fromJson(raw).followQuietMinutes
        assertEquals(3, minutes("""{"scoreCards":true}"""))
        assertEquals(3, minutes("""{"followQuietMoves":true}"""))
        assertEquals(0, minutes("""{"followQuietMoves":false}"""))
        // The new key wins, also when its value is none of the choices.
        for (choice in listOf(0, 1, 2, 3, 5)) assertEquals(choice, minutes("""{"followQuietMoves":false,"followQuietMinutes":$choice}"""))
        for (other in listOf("4", "-1", "60", "null", "[]", "\"soon\"")) assertEquals(3, minutes("""{"followQuietMoves":false,"followQuietMinutes":$other}"""))
        // Any edit leaves only the new key.
        val edited = json(editSportsSettingsJson("""{"followQuietMoves":false}""") { it.copy(hideScores = true) })
        assertEquals(JsonPrimitive(0), edited["followQuietMinutes"])
        assertFalse("followQuietMoves" in edited)
    }

    @Test
    fun unknownCardChoicesAndTimesAreIgnored() {
        val read = SportsSettings.fromJson("""{"scoreCards":true,"cardSeconds":12,"cardChoices":{
            "football/nfl":"BIG|SCORES","hockey/nhl":"LOUD|NONE","baseball/mlb":"BIG","basketball/nba":"","soccer":"ALL|BIG|NONE"}}""")
        assertEquals(true, read.scoreCards)
        assertEquals(15, read.cardSeconds)
        assertEquals(mapOf("football/nfl" to "BIG|SCORES"), read.cardChoices)
    }
}
