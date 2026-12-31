package com.nuvio.app.features.trailer

import com.nuvio.app.features.details.MetaTrailer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TrailerFinderTest {
    private val answers = mutableMapOf<String, TrailerLookup>()
    private val asked = mutableListOf<String>()
    private val queries = mutableListOf<String>()
    private var videos: List<TrailerVideo>? = emptyList()
    private val title = TrailerTitle("Frozen Kingdom", year = 2013)
    private val finder = finder()

    private fun finder(mayUseYouTube: Boolean = true) = TrailerFinder(
        lookUp = { videoUrl ->
            val id = videoUrl.substringAfter("v=")
            asked += id
            if (id == "slow") awaitCancellation()
            TrailerAddress(answers[id] ?: TrailerLookup(isCertain = true))
        },
        search = {
            queries += it
            videos
        },
        mayUseYouTube = mayUseYouTube,
    )

    private fun trailer(key: String, url: String? = null) = MetaTrailer(id = key, key = key, name = key, site = "YouTube", url = url)

    private fun found(id: String) = TrailerVideo(id, "Frozen Kingdom Official Trailer", "Someone", 120)

    private fun playable(vararg ids: String) = ids.forEach {
        answers[it] = TrailerLookup(playlist = TrailerPlaybackSource("hls:$it"), client = "visionos", isCertain = true)
    }

    private fun onlyFiles(vararg ids: String) = ids.forEach {
        answers[it] = TrailerLookup(files = TrailerPlaybackSource("file:$it", audioUrl = "sound:$it"), client = "android", isCertain = true)
    }

    private suspend fun find(vararg keys: String) = finder.find(keys.map { trailer(it) }) { title }

    @Test
    fun theFirstTrailerWithAPlaylistPlaysAndNoMoreThanThreeAreTried() = runTest {
        onlyFiles("a")
        playable("b", "d")
        val second = find("a", "b", "c")
        assertEquals("hls:b", second.source?.videoUrl)
        assertEquals("trailer 2", second.note)
        assertEquals(listOf("a", "b"), asked)
        assertEquals(emptyList(), queries)

        asked.clear()
        assertEquals("file:a", find("a", "x", "y", "d").source?.videoUrl)
        assertEquals(listOf("a", "x", "y"), asked)
    }

    @Test
    fun filesComeAfterTheSearchAndOfTheFirstTrailerThatHadAny() = runTest {
        onlyFiles("b", "c")
        assertEquals("file:b", find("a", "b", "c").source?.videoUrl)
        assertEquals(1, queries.size)

        val fresh = finder()
        videos = listOf(found("s1"), found("s2"))
        playable("s2")
        val searched = fresh.find(listOf(trailer("b"))) { title }
        assertEquals("hls:s2", searched.source?.videoUrl)
        assertEquals("found by search", searched.note)
    }

    @Test
    fun aDirectAddressPlaysAsItIs() = runTest {
        val direct = finder.find(listOf(trailer("a", url = "https://example.com/a.mp4"))) { title }
        assertEquals("https://example.com/a.mp4", direct.source?.videoUrl)
        assertEquals(emptyList(), asked)
        playable("b")
        val next = finder.find(listOf(trailer("a", url = "https://example.com/a.webm"), trailer("b"))) { title }
        assertEquals("hls:b", next.source?.videoUrl)
    }

    @Test
    fun aTitleIsSearchedForOnce() = runTest {
        videos = listOf(found("a"), found("s1"), found("s2"), found("s3"), found("s4"))
        assertNull(find("a").source)
        assertEquals(listOf("a", "s1", "s2", "s3"), asked, "the known one isn't tried again and three are the most")
        assertNull(find("a").source)
        assertEquals(1, queries.size, "that there is none is remembered")

        val fresh = finder()
        playable("s1")
        repeat(2) { assertEquals("hls:s1", fresh.find(emptyList()) { title }.source?.videoUrl) }
        assertEquals(2, queries.size)
    }

    @Test
    fun anUnsureEndIsNotRemembered() = runTest {
        videos = null
        assertNull(find().source)
        videos = listOf(found("s1"))
        answers["s1"] = TrailerLookup()
        assertNull(find().source)
        assertEquals(2, queries.size)
        playable("s1")
        assertEquals("hls:s1", find().source?.videoUrl)
        assertEquals(3, queries.size)
    }

    @Test
    fun aSearchWithoutAnAnswerIsNotNothingToPlay() = runTest {
        assertEquals("nothing to play", finder().find(listOf(trailer("a"))) { title }.note)
        videos = null
        assertEquals("no answer", finder().find(listOf(trailer("a"))) { title }.note)

        videos = listOf(found("s1"))
        answers["s1"] = TrailerLookup()
        assertEquals("no answer", find("a").note, "the found video's lookup was unsure")
        playable("s1")
        assertEquals("found by search", find("a").note)
        queries.clear()
        answers["s1"] = TrailerLookup()
        assertEquals("no answer", find("a").note, "the remembered one's too")
        answers["s1"] = TrailerLookup(isCertain = true)
        assertEquals("nothing to play", find("a").note)
        assertEquals(emptyList(), queries)
    }

    @Test
    fun withoutATitleOrYouTubeNothingIsSearchedFor() = runTest {
        assertEquals("nothing to play", finder.find(listOf(trailer("a"))) { null }.note)
        assertNull(finder(mayUseYouTube = false).find(listOf(trailer("a"))) { title }.source)
        assertEquals(listOf("a"), asked)
        assertEquals(emptyList(), queries)
        answers["b"] = TrailerLookup()
        assertEquals("no answer", finder.find(listOf(trailer("b"))) { null }.note)
    }

    @Test
    fun beforeEveryRequestItIsAskedWhetherItMayGoOn() = runTest {
        videos = listOf(found("s1"))
        for (requests in 0..3) {
            asked.clear()
            queries.clear()
            var left = requests
            assertNull(finder().find(listOf(trailer("a")), mayGoOn = { left-- > 0 }) { title }.source)
            assertEquals(requests, asked.size + queries.size)
        }
    }

    @Test
    fun oneLimitHoldsForEverythingAndFilesAreStillLeft() = runTest {
        onlyFiles("a")
        assertEquals("file:a", find("a", "slow").source?.videoUrl)
        assertEquals(TrailerFinder.FIND_LIMIT_MS, currentTime)
        assertEquals("no answer", find("slow").note)
        assertNull(finder.find(emptyList()) { awaitCancellation() }.source, "the page never finished loading")
    }

    @Test
    fun onlyNothingToPlayIsCertain() = runTest {
        assertTrue(finder().find(listOf(trailer("a"))) { title }.isCertain)
        assertFalse(finder().find(listOf(trailer("slow"))) { title }.isCertain, "too late")
        videos = null
        val unanswered = finder().find(listOf(trailer("a"))) { title }
        assertEquals("no answer", unanswered.note)
        assertFalse(unanswered.isCertain)
    }
}
