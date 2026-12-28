package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.tracking.TrackingListStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The expected texts are what the TV app writes for the same entries. */
class AccountHistoryPushTest {
    private val time = TURNED_ON + 5L

    private fun json(text: String): JsonElement = historyJson.parseToJsonElement(text)

    private fun episode(id: String) = movie(id, time).copy(
        contentType = "series", parentMetaType = "series", videoId = "$id:1:3", seasonNumber = 1, episodeNumber = 3,
    )

    private fun onDemand(id: String) = movie(id, time).copy(
        videoId = "livetv-ondemand:movie:list:7", providerAddonId = "livetv-ondemand",
    )

    @Test
    fun progressLooksLikeTheTvs() {
        // An older key that the phone kept is not sent.
        val movie = HistoryPush.progress(movie("tt1", time).copy(progressKey = "old key"))
        assertEquals(
            json(
                """{"content_id":"tt1","content_type":"movie","video_id":"tt1","position":5000,"duration":90000,
                "last_watched":$time,"progress_key":"tt1"}""",
            ),
            movie?.value,
        )
        assertEquals(
            json(
                """{"content_id":"tt2","content_type":"series","video_id":"tt2:1:3","season":1,"episode":3,
                "position":5000,"duration":90000,"last_watched":$time,"progress_key":"tt2_s1e3"}""",
            ),
            HistoryPush.progress(episode("tt2"))?.value,
        )
    }

    @Test
    fun aWatchedMarkLooksLikeTheTvs() {
        assertEquals(
            json(
                """{"content_id":"tt1","content_type":"movie","title":"Made up","season":null,"episode":null,
                "watched_at":$time}""",
            ),
            HistoryPush.watched(mark("tt1", time), null)?.value,
        )
        assertEquals(json("""{"content_id":"tt1"}"""), HistoryKey.watched("tt1", null, null).toDeleteJson())
        assertEquals(
            json("""{"content_id":"tt1","season":1,"episode":3}"""),
            HistoryKey.watched("tt1", 1, 3).toDeleteJson(),
        )
    }

    @Test
    fun aLibraryTitleLooksLikeTheTvs() {
        val item = LibraryItem(
            id = "tt1", type = "movie", name = "Made up", poster = "custom", rawPosterUrl = "own", logo = "logo",
            imdbRating = "7.5", genres = listOf("Drama"), posterShape = PosterShape.Landscape, savedAtEpochMs = time,
            status = TrackingListStatus.WATCHING, statusUpdatedAt = time + 1,
        )
        assertEquals(
            json(
                """{"content_id":"tt1","content_type":"movie","name":"Made up","poster":"own","poster_shape":"LANDSCAPE",
                "background":null,"description":null,"release_info":null,"imdb_rating":7.5,"genres":["Drama"],
                "addon_base_url":null,"added_at":$time,"status":"watching","status_updated_at":${time + 1}}""",
            ),
            HistoryPush.library(item)?.value,
        )
        // As the TV dates it: with the title itself, and "plan to watch" when nothing else is known.
        val plain = assertNotNull(HistoryPush.library(item.copy(status = null, statusUpdatedAt = 0L))).value
        assertEquals(JsonPrimitive("plantowatch"), plain["status"])
        assertEquals(JsonPrimitive(time), plain["status_updated_at"])
        assertEquals(
            json("""{"content_id":"tt1","content_type":"movie"}"""),
            HistoryKey.library("tt1", "movie").toDeleteJson(),
        )
    }

    @Test
    fun theParametersOfAWriteAreTheTvs() {
        val names = AccountWrite.entries.associateWith { accountWriteParams(testLink, it, JsonArray(emptyList())).keys }
        assertEquals(setOf("p_profile_id", "p_entries"), names[AccountWrite.PUSH_PROGRESS])
        assertEquals(setOf("p_profile_id", "p_items"), names[AccountWrite.PUSH_WATCHED])
        assertEquals(setOf("p_profile_id", "p_items"), names[AccountWrite.PUSH_LIBRARY])
        listOf(AccountWrite.DELETE_PROGRESS, AccountWrite.DELETE_WATCHED, AccountWrite.DELETE_LIBRARY).forEach {
            assertEquals(setOf("p_profile_id", "p_keys"), names[it])
        }
    }

    @Test
    fun everyEntryGoesUpUnderItsOwnId() {
        assertEquals(HistoryKey.progress("tmdb:7"), HistoryPush.progress(movie("tmdb:7", time))?.key)
        assertEquals(HistoryKey.progress("tmdb:7_s1e3"), HistoryPush.progress(episode("tmdb:7"))?.key)
        val mark = HistoryPush.watched(mark("tmdb:7", time), movie("tmdb:7", time))
        assertEquals(HistoryKey.watched("tmdb:7", null, null), mark?.key)
        assertEquals(WaitingRule.NEWEST, mark?.rule)
    }

    @Test
    fun phoneOnlyEntriesAreNeverSent() {
        listOf(
            onDemand("tmdb:7"),
            onDemand("livetv-ondemand:movie:list:7"),
            movie("srv1:home:5", time),
            movie("tt1", time).copy(videoId = "srv1:home:5"),
            movie("channel", time).copy(contentType = "livetv", parentMetaType = "livetv"),
            movie("tt1", time).copy(providerAddonId = "livetv"),
            movie("file", time).copy(contentType = "cloud", parentMetaType = "cloud"),
            movie("", time),
            movie("two words", time),
            movie("tt1", time).copy(lastPositionMs = 1L, durationMs = 1L),
        ).forEachIndexed { index, entry ->
            assertNull(HistoryPush.progress(entry), "entry $index")
        }
        // The mark has lost where it came from; the playback still knows.
        assertNull(HistoryPush.watched(mark("tmdb:7", time), onDemand("tmdb:7")))
        assertNull(HistoryPush.watched(mark("tmdb:7", time).copy(videoId = "livetv-ondemand:movie:list:7"), null))
        assertNull(HistoryPush.library(LibraryItem(id = "srv1:home:5", type = "movie", name = "Made up", savedAtEpochMs = time)))
    }

    @Test
    fun onDemandWithAnImdbIdGetsTheTitlesOwnVideoId() {
        val sent = assertNotNull(HistoryPush.progress(onDemand("tt2")))
        assertEquals(HistoryKey.progress("tt2"), sent.key)
        assertTrue("\"video_id\":\"tt2\"" in sent.value.toString())
        assertTrue("livetv" !in sent.value.toString())
    }

    @Test
    fun aTapOnOneEpisodeNamesNoOtherOne() {
        fun row(key: String, episode: Int) = historyRow(
            HistoryKind.PROGRESS,
            historyJson.parseToJsonElement(
                """{"content_id":"tt1","content_type":"series","video_id":"v","season":1,"episode":$episode,
                "last_watched":1,"progress_key":"$key"}""",
            ) as kotlinx.serialization.json.JsonObject,
        )
        val rows = listOf(row("tt1", 4), row("tt1_s1e3", 3), row("tt1_s1e4", 4), row("older key", 3))
        assertEquals(listOf("tt1_s1e3", "older key"), progressKeysToDelete("tt1", 1, 3, rows).map { it.id })
        assertEquals(
            setOf("tt1", "tt1_s1e3", "tt1_s1e4", "older key"),
            progressKeysToDelete("tt1", null, null, rows).map { it.id }.toSet(),
        )
        assertEquals(listOf("tt2"), progressKeysToDelete("tt2", null, null, rows).map { it.id })
    }
}
