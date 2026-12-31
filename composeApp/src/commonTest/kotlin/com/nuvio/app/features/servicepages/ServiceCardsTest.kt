package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType.MOVIE
import com.nuvio.app.features.collection.TmdbCollectionMediaType.TV
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.originalVideoLanguages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ServiceCardsTest {
    private var profile = 1
    private var language = "en"
    private var time = 1_000L
    private val asked = mutableListOf<Int>()
    private var answer: suspend (Int) -> ServiceCardDetails? = { ServiceCardDetails(overview = "About $it") }

    private fun title(id: Int, type: String = "movie") = MetaPreview(id = "tmdb:$id", type = type, name = "T$id")

    private fun TestScope.store() = ServiceCardStore(
        profileId = { profile },
        language = { language },
        now = { time },
        scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
        fetch = { _, id, _ ->
            asked += id
            answer(id)
        },
    )

    private fun ServiceCardStore.overviews() = details.value.values.map { it.overview }

    @Test
    fun everyoneWhoAsksSharesOneRequest() = runTest {
        val gate = CompletableDeferred<Unit>()
        answer = {
            gate.await()
            ServiceCardDetails(overview = "About $it")
        }
        val store = store()
        store.request(title(1))
        advanceUntilIdle()
        store.request(title(1))
        gate.complete(Unit)
        advanceUntilIdle()
        store.request(title(1))
        store.request(MetaPreview(id = "tt1", type = "movie", name = "No TMDB id"))
        advanceUntilIdle()

        assertEquals(listOf(1), asked)
        assertEquals(ServiceCardDetails(overview = "About 1"), store.details.value[title(1).serviceTitleKey()])
    }

    @Test
    fun aTitleIsTriedTwiceAtMost() = runTest {
        answer = { error("no answer") }
        val store = store()
        repeat(4) {
            store.request(title(1))
            advanceUntilIdle()
        }
        assertEquals(listOf(1, 1), asked)
        assertTrue(store.details.value.isEmpty())
    }

    @Test
    fun anOpeningAWhileLaterAllowsTwoMoreTries() = runTest {
        answer = { error("no answer") }
        val store = store()
        fun tries(): Int {
            asked.clear()
            repeat(3) {
                store.request(title(1))
                advanceUntilIdle()
            }
            return asked.size
        }
        assertEquals(2, tries())
        time += FAILURE_WAIT_MS - 1
        store.open()
        assertEquals(0, tries(), "too early")
        time += 1
        assertEquals(0, tries(), "only an opening allows it")
        store.open()
        assertEquals(2, tries())

        time += FAILURE_WAIT_MS
        store.open()
        answer = { ServiceCardDetails(overview = "About $it") }
        assertEquals(1, tries())
        assertEquals(listOf<String?>("About 1"), store.overviews())
    }

    @Test
    fun theTitlesAskedForLongestAgoAreDropped() = runTest {
        val store = store()
        (1..ServiceCardStore.MAX_CARDS).forEach { store.request(title(it)) }
        store.request(title(1))
        store.request(title(100))
        advanceUntilIdle()
        assertEquals(ServiceCardStore.MAX_CARDS, store.details.value.size)
        assertTrue("About 1" in store.overviews())
        assertTrue("About 2" !in store.overviews())
        assertTrue("About 100" in store.overviews())
    }

    @Test
    fun anotherProfileOrLanguageStartsEmpty() = runTest {
        val gate = CompletableDeferred<Unit>()
        answer = {
            gate.await()
            ServiceCardDetails(overview = "Old")
        }
        val store = store()
        store.request(title(1))
        advanceUntilIdle()
        profile = 2
        store.open()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(store.details.value.isEmpty(), "the first profile's answer comes too late")

        store.request(title(1))
        advanceUntilIdle()
        assertEquals(1, store.details.value.size)
        language = "de"
        store.open()
        assertTrue(store.details.value.isEmpty())
    }

    @Test
    fun aFilmsAnswerIsRead() {
        val body = """
            {"id":1,"overview":" A film. ","runtime":101,"genres":[{"id":18,"name":"Drama"},{"id":35,"name":"Comedy"}],
             "images":{"logos":[{"file_path":"/en.png","iso_639_1":"en"},{"file_path":"/de.png","iso_639_1":"de"}]},
             "release_dates":{"results":[
               {"iso_3166_1":"DE","release_dates":[{"certification":"12"}]},
               {"iso_3166_1":"US","release_dates":[{"certification":""},{"certification":"PG-13"}]}]},
             "videos":{"results":[
               {"id":"a","key":"en1","name":"Trailer","site":"YouTube","type":"Trailer","official":true,"iso_639_1":"en"},
               {"id":"b","key":"de1","name":"Clip","site":"YouTube","type":"Clip","official":true,"iso_639_1":"de"}]}}
        """.trimIndent()

        val german = parseServiceCard(body, MOVIE, "de")
        assertEquals("https://image.tmdb.org/t/p/w500/de.png", german.logo)
        assertEquals(101, german.runtimeMinutes)
        assertNull(german.seasons)
        assertEquals("PG-13", german.certification)
        assertEquals(listOf("Drama", "Comedy"), german.genres)
        assertEquals("A film.", german.overview)
        assertEquals("de1", german.trailer?.key)
        assertEquals("en1", parseServiceCard(body, MOVIE, "fr").trailer?.key)
    }

    @Test
    fun theTrailersComeInTheOrderTheyAreTried() {
        fun video(key: String, type: String, language: String) =
            """{"id":"$key","key":"$key","name":"$key","site":"YouTube","type":"$type","official":true,"iso_639_1":"$language"}"""
        val body = """{"original_language":"pl","videos":{"results":[${
            listOf(
                video("pl1", "Trailer", "pl"),
                video("en2", "Teaser", "en"),
                video("en1", "Trailer", "en"),
                video("de1", "Clip", "de"),
            ).joinToString(",")
        }]}}"""
        val details = parseServiceCard(body, MOVIE, "de")
        assertEquals("pl", details.originalLanguage)
        assertEquals(listOf("de1", "en1", "en2"), details.trailers.map { it.key })
        assertEquals(listOf("en1", "en2", "pl1"), parseServiceCard(body, MOVIE, "fr").trailers.map { it.key })
    }

    @Test
    fun aTitleWithoutATrailerIsAskedForInItsOwnLanguageOnce() {
        val details = parseServiceCard("""{"original_language":"pl","videos":{"results":[]}}""", MOVIE, "de")
        assertEquals(emptyList(), details.trailers)
        assertEquals("pl", originalVideoLanguages(details.originalLanguage, asked = "de,en,null"))
        val videos = """{"id":1,"results":[{"id":"a","key":"pl1","name":"Zwiastun","site":"YouTube","type":"Trailer","iso_639_1":"pl"}]}"""
        assertEquals(listOf("pl1"), parseCardTrailers(videos, "de").map { it.key })

        assertNull(originalVideoLanguages("de", asked = "de,de-DE,en,null"), "it was among those asked for")
        assertNull(originalVideoLanguages("pt", asked = "pt-BR"))
        assertNull(originalVideoLanguages("xx", asked = "en"))
        assertNull(originalVideoLanguages(null, asked = "en"))
        // The title page asks for the user's language only.
        assertEquals("en", originalVideoLanguages("en", asked = "de-DE"))
        assertEquals("zh,cn", originalVideoLanguages("cn", asked = "en"))
    }

    @Test
    fun aShowsAnswerIsReadAndAnotherCountrysRatingIsNot() {
        val show = parseServiceCard(
            """{"number_of_seasons":3,"episode_run_time":[50],"content_ratings":{"results":[{"iso_3166_1":"DE","rating":"16"}]}}""",
            TV,
            "en",
        )
        assertEquals(ServiceCardDetails(seasons = 3), show)
        val american = """{"content_ratings":{"results":[{"iso_3166_1":"US","rating":"TV-MA"}]}}"""
        assertEquals("TV-MA", parseServiceCard(american, TV, "en").certification)
        assertFailsWith<Exception> { parseServiceCard("<html>", TV, "en") }
    }

    @Test
    fun oneRequestAsksForEverything() {
        val film = serviceCardQuery(MOVIE, "de")
        assertEquals("videos,images,release_dates", film["append_to_response"])
        assertEquals("de,en,null", film["include_image_language"])
        assertEquals("de,en,null", film["include_video_language"])
        assertEquals("videos,images,content_ratings", serviceCardQuery(TV, "de")["append_to_response"])
    }

    @Test
    fun aTitleIsFailedUntilItIsAskedForAgain() = runTest {
        val key = title(1).serviceTitleKey()
        answer = { null }
        val store = store()
        store.request(title(1))
        assertTrue(store.failed.value.isEmpty(), "under way")
        advanceUntilIdle()
        assertEquals(setOf(key), store.failed.value)
        store.request(title(1))
        assertTrue(store.failed.value.isEmpty(), "under way again")
        advanceUntilIdle()
        store.request(title(1))
        advanceUntilIdle()
        assertEquals(listOf(1, 1), asked)
        assertEquals(setOf(key), store.failed.value, "nobody tries any more")

        store.open()
        assertEquals(setOf(key), store.failed.value, "too early")
        time += FAILURE_WAIT_MS
        store.open()
        assertTrue(store.failed.value.isEmpty())
        answer = { ServiceCardDetails(overview = "About $it") }
        store.request(title(1))
        advanceUntilIdle()
        assertTrue(store.failed.value.isEmpty())
        assertEquals(1, store.details.value.size)
    }

    @Test
    fun afterAMovementOnlyTitlesWithoutATryLeftStayFailed() = runTest {
        answer = { null }
        val store = store()
        store.request(title(1))
        store.request(title(2))
        advanceUntilIdle()
        store.request(title(2))
        advanceUntilIdle()
        assertEquals(setOf(title(1).serviceTitleKey(), title(2).serviceTitleKey()), store.failed.value)
        store.forgetFailedWithTriesLeft()
        assertEquals(setOf(title(2).serviceTitleKey()), store.failed.value)
        // The try that was left is still only one.
        store.request(title(1))
        advanceUntilIdle()
        store.forgetFailedWithTriesLeft()
        assertEquals(2, store.failed.value.size)
    }

    @Test
    fun clearingForgetsWhatFailed() = runTest {
        answer = { error("no answer") }
        val store = store()
        store.request(title(1))
        advanceUntilIdle()
        assertEquals(1, store.failed.value.size)
        store.clear()
        assertTrue(store.failed.value.isEmpty())
    }
}
