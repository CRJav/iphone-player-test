package com.nuvio.app.features.trailer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TrailerAddressesTest {
    private var time = 1_798_721_785_000L
    private var network = TrailerNetwork(mobileData = false, lowDataMode = false)
    private val asked = mutableListOf<String>()
    private val cancelled = mutableListOf<String>()
    private val gates = mutableMapOf<String, CompletableDeferred<TrailerLookup>>()

    private fun playlist(address: String) =
        TrailerLookup(playlist = TrailerPlaybackSource(videoUrl = address), client = "visionos", isCertain = true)

    private fun onlyFiles(address: String) =
        TrailerLookup(files = TrailerPlaybackSource(videoUrl = address), client = "android", isCertain = true)

    private fun TestScope.addresses(beforeAnswer: () -> Unit = {}) = TrailerAddresses(
        scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)),
        now = { time },
        network = { network },
        lookUp = { video ->
            asked += video
            var isDone = false
            try {
                (gates[video]?.await() ?: playlist("hls:$video")).also {
                    isDone = true
                    beforeAnswer()
                }
            } finally {
                if (!isDone) cancelled += video
            }
        },
    )

    private fun hold(vararg videos: String) = videos.forEach { gates[it] = CompletableDeferred() }

    @Test
    fun whoAsksMeanwhileOrLaterSharesOneLookup() = runTest {
        hold("a")
        val addresses = addresses()
        val first = async { addresses.find("a", ahead = true) }
        val second = async { addresses.find("a") }
        runCurrent()
        gates.getValue("a").complete(playlist("hls:a"))
        assertEquals("hls:a", first.await().lookup.playlist?.videoUrl)
        assertTrue(second.await().ahead, "the look-ahead sent it")
        assertEquals("hls:a", addresses.find("a").lookup.playlist?.videoUrl)
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun aLookupEndsOnlyWhenNobodyWaitsAnyMore() = runTest {
        hold("a")
        val addresses = addresses()
        val first = launch { addresses.find("a") }
        val second = launch { addresses.find("a") }
        runCurrent()
        first.cancel()
        runCurrent()
        assertEquals(emptyList(), cancelled)
        second.cancel()
        runCurrent()
        assertEquals(listOf("a"), cancelled)
        gates.clear()
        addresses.find("a")
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun anAddressIsKeptForAnHourAndInItsNetwork() = runTest {
        val addresses = addresses()
        addresses.find("a")
        time += ADDRESS_KEEP_MS - 1
        addresses.find("a")
        assertEquals(1, asked.size)
        time += 1
        addresses.find("a")
        assertEquals(2, asked.size)
        network = TrailerNetwork(mobileData = true, lowDataMode = false)
        addresses.find("a")
        assertEquals(3, asked.size)
        addresses.drop("hls:a")
        addresses.find("a")
        assertEquals(4, asked.size)
    }

    @Test
    fun anAnswerThatComesAsTheLastOneLeavesIsNotLeftBehind() = runTest {
        var waiter: Job? = null
        val addresses = addresses(beforeAnswer = { waiter?.cancel() })
        waiter = launch { addresses.find("a") }
        runCurrent()
        assertEquals(emptyList(), cancelled, "it was answered")
        waiter = null
        addresses.find("a")
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun filesThatCouldNotBePlayedAreNotTriedAgain() = runTest {
        hold("a")
        gates.getValue("a").complete(onlyFiles("file:a"))
        val addresses = addresses()
        assertEquals("file:a", addresses.find("a").lookup.files?.videoUrl)
        addresses.drop("file:a")
        assertEquals(TrailerLookup(client = "android", isCertain = true), addresses.find("a").lookup)
        time += ADDRESS_KEEP_MS - 1
        addresses.find("a")
        assertEquals(listOf("a"), asked)
        time += 1
        assertEquals("file:a", addresses.find("a").lookup.files?.videoUrl)
    }

    @Test
    fun filesThatOnlyTookTooLongLeaveNoCertainAnswer() = runTest {
        hold("a")
        gates.getValue("a").complete(onlyFiles("file:a"))
        val addresses = addresses()
        addresses.find("a")
        addresses.drop("file:a", isCertain = false)
        assertEquals(TrailerLookup(client = "android", isCertain = false), addresses.find("a").lookup)
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun anotherPathForgetsEveryAddress() = runTest {
        val addresses = addresses()
        addresses.pathIs("wifi 1")
        addresses.find("a")
        addresses.pathIs("wifi 1")
        addresses.find("a")
        assertEquals(listOf("a"), asked)
        addresses.pathIs("wifi 2")
        addresses.find("a")
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun anAnswerFromTheOldPathIsGivenButNotKept() = runTest {
        hold("a")
        val addresses = addresses()
        addresses.pathIs("wifi 1")
        val waiter = async { addresses.find("a") }
        runCurrent()
        addresses.pathIs("wifi 2")
        gates.getValue("a").complete(playlist("hls:old"))
        assertEquals("hls:old", waiter.await().lookup.playlist?.videoUrl)
        gates.clear()
        assertEquals("hls:a", addresses.find("a").lookup.playlist?.videoUrl)
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun anUnsureAnswerIsKeptOnlyForAMoment() = runTest {
        val addresses = addresses()
        hold("unsure", "none")
        gates.getValue("unsure").complete(TrailerLookup())
        gates.getValue("none").complete(TrailerLookup(isCertain = true))
        repeat(2) {
            addresses.find("unsure")
            addresses.find("none")
        }
        assertEquals(listOf("unsure", "none"), asked)
        time += ADDRESS_UNSURE_MS - 1
        addresses.find("unsure")
        assertEquals(listOf("unsure", "none"), asked)
        time += 1
        addresses.find("unsure")
        addresses.find("none")
        assertEquals(listOf("unsure", "none", "unsure"), asked)
    }

    @Test
    fun aLookupThatThrowsIsAnUnsureAnswer() = runTest {
        hold("a")
        gates.getValue("a").completeExceptionally(IllegalStateException("no answer"))
        assertEquals(TrailerLookup(), addresses().find("a").lookup)
    }

    @Test
    fun theLookAheadSendsTwoAtOnceAndNothingMoreOnceItIsCancelled() = runTest {
        hold("a", "b", "c", "d")
        val addresses = addresses()
        val page = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val ahead = launch { addresses.lookAhead(listOf("a", "b", "c", "d"), page) { true } }
        runCurrent()
        assertEquals(listOf("a", "b"), asked)
        gates.getValue("a").complete(playlist("hls:a"))
        runCurrent()
        assertEquals(listOf("a", "b", "c"), asked)

        // A scroll: what is under way goes on.
        ahead.cancel()
        gates.getValue("b").complete(playlist("hls:b"))
        runCurrent()
        assertEquals(listOf("a", "b", "c"), asked)
        assertEquals(emptyList(), cancelled)

        // The page is left.
        page.cancel()
        runCurrent()
        assertEquals(listOf("c"), cancelled)

        // Every place is free again.
        gates.clear()
        val next = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        launch { addresses.lookAhead(listOf("a", "c", "d", "e"), next) { true } }
        runCurrent()
        assertEquals(listOf("a", "b", "c", "c", "d", "e"), asked)
    }

    @Test
    fun theLookAheadAsksBeforeEachWhetherItMay() = runTest {
        val addresses = addresses()
        var may = true
        launch {
            addresses.lookAhead(listOf("a", "b"), backgroundScope) { may.also { may = false } }
        }
        runCurrent()
        assertEquals(listOf("a"), asked)
    }

    @Test
    fun anAddressTellsWhenItEnds() {
        val end = 1_798_743_385_000L
        assertEquals(end, addressEnd("https://manifest.example/api/manifest/hls_variant/expire/1798743385/ei/abc"))
        assertEquals(end, addressEnd("https://r1.example/videoplayback?expire=1798743385&ei=abc"))
        assertNull(addressEnd("https://example.com/trailer.mp4"))
        val lookup = playlist("https://manifest.example/expire/1798743385/file")
        assertEquals(time + ADDRESS_KEEP_MS, lookup.keepUntil(time))
        val late = end - ADDRESS_REST_MS - 1
        assertEquals(end - ADDRESS_REST_MS, lookup.keepUntil(late))
        assertFalse(lookup.keepUntil(end) > end)
        val unsure = onlyFiles("https://r1.example/videoplayback?expire=1798743385").copy(isCertain = false)
        assertEquals(time + ADDRESS_UNSURE_MS, unsure.keepUntil(time))
        assertEquals(end - ADDRESS_REST_MS, unsure.keepUntil(late))
    }

    @Test
    fun askingWhetherAnAddressIsKnownStartsNothing() = runTest {
        val addresses = addresses()
        assertFalse(addresses.isKnown("a"))
        runCurrent()
        assertEquals(emptyList(), asked)

        hold("a", "files", "none")
        val waiter = async { addresses.find("a") }
        runCurrent()
        assertFalse(addresses.isKnown("a"), "still under way")
        gates.getValue("a").complete(playlist("hls:a"))
        waiter.await()
        assertTrue(addresses.isKnown("a"))
        gates.getValue("files").complete(onlyFiles("file:a"))
        gates.getValue("none").complete(TrailerLookup(isCertain = true))
        addresses.find("files")
        addresses.find("none")
        assertTrue(addresses.isKnown("files"))
        assertFalse(addresses.isKnown("none"))

        network = TrailerNetwork(mobileData = true, lowDataMode = false)
        assertFalse(addresses.isKnown("a"))
        network = TrailerNetwork(mobileData = false, lowDataMode = false)
        time += ADDRESS_KEEP_MS
        assertFalse(addresses.isKnown("a"))
        assertEquals(listOf("a", "files", "none"), asked)
    }
}
