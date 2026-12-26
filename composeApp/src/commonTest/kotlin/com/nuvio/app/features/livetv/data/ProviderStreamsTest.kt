package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.PlaylistSource
import com.nuvio.stalker.StalkerConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderStreamsTest {
    private fun xtream(id: String, server: String, user: String = "user1", pass: String = "pass1") =
        PlaylistSource(id = id, name = id, url = "", xtreamServer = server, xtreamUsername = user, xtreamPassword = pass)
    private fun m3u(id: String, url: String) = PlaylistSource(id = id, name = id, url = url)

    /** Made-up addresses with a login are put together here: the source holds none in one piece. */
    private fun address(server: String, vararg path: String, query: Map<String, String> = emptyMap()): String =
        (listOf(server) + path).joinToString("/") +
            if (query.isEmpty()) "" else query.entries.joinToString("&", prefix = "?") { (name, value) -> "$name=$value" }

    private fun info(raw: String) = liveTvJson.parseToJsonElement(raw) as JsonObject

    @Test
    fun countsAreReadOnlyWhenThePanelSaysThem() {
        assertEquals(ProviderStreamCount(1, 0), ProviderStreamCount.of(info("""{"auth":1,"max_connections":"1","active_cons":"0"}""")))
        assertEquals(ProviderStreamCount(3, 2), ProviderStreamCount.of(info("""{"max_connections":3,"active_cons":2}""")))
        assertEquals(ProviderStreamCount(null, 1), ProviderStreamCount.of(info("""{"max_connections":"0","active_cons":"1"}""")))
        // No count of open streams is unknown, not "none open".
        assertFalse(ProviderStreamCount.of(info("""{"max_connections":"1","active_cons":null}""")).known)
        assertEquals(ProviderStreamCount.UNKNOWN, ProviderStreamCount.of(info("""{"auth":0,"max_connections":"1","active_cons":"0"}""")))
        assertEquals(ProviderStreamCount.UNKNOWN, ProviderStreamCount.of(null))
    }

    @Test
    fun onlyAKnownCountIsFull() {
        assertTrue(ProviderStreamCount(1, 1).isFull())
        assertFalse(ProviderStreamCount(2, 1).isFull())
        assertFalse(ProviderStreamCount(1, null).isFull(own = 1))
        assertFalse(ProviderStreamCount.UNKNOWN.isFull())
        // A recording that just began and isn't counted yet.
        assertTrue(ProviderStreamCount(1, 0).isFull(own = 1))
    }

    @Test
    fun playlistsWithTheSameServerAndUserAreOneProvider() {
        val lists = listOf(
            xtream("a", "http://tv.example:8080"), xtream("b", "https://TV.example:8443/"), xtream("c", "http://tv.example:8080", user = "user2"),
            m3u("d", address("http://tv.example:8080", "get.php", query = mapOf("username" to "user1", "password" to "pass1", "type" to "m3u_plus"))),
        )
        fun of(id: String, url: String) = StreamProvider.of(id, url, lists)
        val a = of("a", address("http://tv.example:8080", "live", "user1", "pass1", "1.ts"))
        assertTrue(a.countable)
        assertEquals(a, of("b", address("https://tv.example:8443", "live", "user1", "pass1", "2.ts")))
        assertEquals(a, of("d", address("http://tv.example:8080", "user1", "pass1", "3")))
        assertNotEquals(a, of("c", address("http://tv.example:8080", "live", "user2", "pass1", "1.ts")))
    }

    @Test
    fun anM3uIsKnownByTheLoginInItsLinks() {
        val short = m3u("m", "https://short.example/list")
        val alone = StreamProvider.of("m", address("http://play.example", "live", "user1", "pass1", "5.m3u8"), listOf(short))
        assertEquals("http://play.example", alone.login?.server)
        // The same login on another address of the provider: the account of the Xtream playlist.
        val main = xtream("x", "http://tv.example")
        assertEquals(StreamProvider.of("x", "", listOf(main)),
            StreamProvider.of("m", address("http://play.example", "live", "user1", "pass1", "5.m3u8"), listOf(short, main)))
        // One plain playlist: one provider, nothing to ask.
        val plain = StreamProvider.of("m", "https://cdn.example/news/index.m3u8", listOf(short))
        assertEquals(plain, StreamProvider.of("m", "https://cdn.example/films/index.m3u8", listOf(short)))
        assertFalse(plain.countable)
    }

    @Test
    fun portalsAddonsAndStrangersAreNeverAsked() {
        val portal = PlaylistSource("p", "Portal", "", providerKind = "stalker",
            stalker = StalkerConfig("https://portal.example.invalid/c/", "02:00:00:00:00:01"))
        val addon = PlaylistSource("ad", "Addon", "https://addon.example/manifest.json", providerKind = PlaylistSource.ADDON_TYPE)
        val lists = listOf(portal, addon, xtream("x", "http://tv.example"))
        assertNull(StreamProvider.of("p", "stalker://live/1", lists).login)
        assertNull(StreamProvider.of("ad", address("http://other.example", "live", "u", "p", "1.ts"), lists).login)
        assertNull(StreamProvider.of("sports", address("http://other.example", "live", "u", "p", "1.ts"), lists).login)
        assertTrue(StreamProvider.of("sports", address("http://tv.example", "live", "user1", "pass1", "1.ts"), lists).countable)
    }

    @Test
    fun aProviderNeverPrintsItsLogin() {
        val p = StreamProvider.of("x", "", listOf(xtream("x", "http://tv.example")))
        for (secret in listOf("user1", "pass1", "tv.example")) {
            assertFalse(secret in p.toString())
            assertFalse(secret in p.login.toString())
        }
    }

    private val provider = StreamProvider.of("x", "", listOf(xtream("x", "http://tv.example")))

    @Test
    fun callersShareOneRequestAndItsAnswerIsKeptBriefly() = runTest {
        var clock = 0L
        var asked = 0
        val gate = CompletableDeferred<Unit>()
        val counts = ProviderStreamCounts(backgroundScope, { clock }) { asked++; gate.await(); ProviderStreamCount(1, asked) }
        val gaveUp = launch { counts.fresh(provider) }
        val waiting = async { counts.fresh(provider) }
        runCurrent()
        gaveUp.cancel()
        gate.complete(Unit)
        assertEquals(ProviderStreamCount(1, 1), waiting.await())
        clock = 14_999L
        assertEquals(1, counts.fresh(provider).active)
        clock = 15_000L
        assertEquals(2, counts.fresh(provider).active)
        assertEquals(2, asked)
    }

    @Test
    fun failuresAndSilenceAreUnknownAndKeptToo() = runTest {
        var asked = 0
        val failing = ProviderStreamCounts(backgroundScope, { 0L }) { asked++; error("no answer") }
        assertEquals(ProviderStreamCount.UNKNOWN, failing.fresh(provider))
        assertEquals(ProviderStreamCount.UNKNOWN, failing.fresh(provider))
        assertEquals(1, asked)
        val silent = ProviderStreamCounts(backgroundScope, { 0L }) { awaitCancellation() }
        assertEquals(ProviderStreamCount.UNKNOWN, silent.fresh(provider))
    }

    @Test
    fun askingAgainSkipsTheKeptAnswer() = runTest {
        var asked = 0
        val counts = ProviderStreamCounts(backgroundScope, { 0L }) { ProviderStreamCount(1, asked++) }
        assertEquals(0, counts.fresh(provider).active)
        assertEquals(1, counts.again(provider).active)
        assertEquals(1, counts.fresh(provider).active)
    }

    private fun account(user: String) = StreamProvider.of(user, "", listOf(xtream(user, "http://tv.example", user)))
    private val full = ProviderStreamCount(1, 1)
    private val free = ProviderStreamCount(1, 0)

    private fun TestScope.roomWith(
        overLimit: Boolean = false,
        own: Int = 0,
        lookAgainAt: (StreamProvider) -> Long? = { null },
        ask: suspend (StreamProvider, Boolean) -> ProviderStreamCount,
    ) = BackupRoom(account("failed"), overLimit, { own }, lookAgainAt, { currentTime }, ask)

    @Test
    fun aBackupOnTheFailedAccountIsLeftOutOnlyAfterTheConnectionLimit() = runTest {
        val usual = roomWith { _, _ -> error("not asked") }
        assertFalse(usual.leavesOut(account("failed")))
        assertFalse(usual.leftOut)
        val limited = roomWith(overLimit = true) { _, _ -> free }
        assertTrue(limited.leavesOut(account("failed")))
        assertTrue(limited.leftOut)
        assertFalse(limited.leavesOut(account("other")))
        assertFalse(limited.askAgain())
    }

    @Test
    fun onlyAnAccountKnownToBeFullIsLeftOut() = runTest {
        var asked = 0
        val room = roomWith { provider, _ -> asked++; if (provider == account("full")) full else ProviderStreamCount.UNKNOWN }
        assertFalse(room.leavesOut(account("silent")))
        assertTrue(room.leavesOut(account("full")))
        assertTrue(room.leavesOut(account("full")))
        assertEquals(2, asked)
        // Another pane's stream that the provider doesn't count yet.
        assertTrue(roomWith(own = 1) { _, _ -> free }.leavesOut(account("other")))
    }

    @Test
    fun allQuestionsTogetherWaitTwoSecondsAtMost() = runTest {
        val room = roomWith { provider, _ -> delay(if (provider == account("a")) 1_500L else 1_000L); full }
        assertTrue(room.leavesOut(account("a")))
        // Its answer would come too late: unknown, so it is tried.
        assertFalse(room.leavesOut(account("b")))
        assertEquals(2_000L, currentTime)
    }

    @Test
    fun anAnswerThatIsThereCountsWithTheTimeUsedUp() = runTest {
        val room = roomWith { provider, _ -> if (provider == account("slow")) awaitCancellation() else full }
        assertFalse(room.leavesOut(account("slow")))
        assertTrue(room.leavesOut(account("kept")))
    }

    @Test
    fun anAccountJustLeftIsAskedOnceMoreAfterTheLag() = runTest {
        val asks = ArrayList<Pair<Long, Boolean>>()
        val room = roomWith(lookAgainAt = { if (it == account("left")) 30_000L else null }) { _, again ->
            asks += currentTime to again
            if (again) free else full
        }
        assertTrue(room.leavesOut(account("left")))
        assertTrue(room.leavesOut(account("other")))
        assertTrue(room.askAgain())
        assertEquals(listOf(0L to false, 0L to false, 30_000L to true), asks)
        assertFalse(room.leavesOut(account("left")))
        assertTrue(room.leavesOut(account("other")))
        assertFalse(room.askAgain())
    }

    @Test
    fun anAccountStillFullAfterTheLagStaysOut() = runTest {
        var asked = 0
        val room = roomWith(lookAgainAt = { 30_000L }) { _, _ -> asked++; full }
        assertTrue(room.leavesOut(account("left")))
        assertFalse(room.askAgain())
        assertFalse(room.askAgain())
        assertTrue(room.leavesOut(account("left")))
        assertEquals(2, asked)
    }

    @Test
    fun aCancelledCheckIsNotAnUnknownAnswer() = runTest {
        val room = roomWith { _, _ -> awaitCancellation() }
        assertFailsWith<TimeoutCancellationException> { withTimeout(500L) { room.leavesOut(account("other")) } }
    }

    @Test
    fun afterTheLimitAChannelIsNotTriedAgainWithoutAnOldStreamOfThisPhone() = runTest {
        val never: suspend () -> ProviderStreamCount = { error("not asked") }
        assertFalse(RetryAfterLimit.mayRetry(null, { 0 }, { currentTime }, never))
        assertFalse(RetryAfterLimit.mayRetry(0L, { 0 }, { currentTime }, never))
        assertEquals(0L, currentTime)
        // Left long after the channel was picked: the app reopened it itself after it was cut off.
        assertNull(RetryAfterLimit.oldStreamUntil(lookAgainAt = 630_000L, pickedAt = 0L))
        assertNull(RetryAfterLimit.oldStreamUntil(lookAgainAt = null, pickedAt = 0L))
    }

    @Test
    fun afterAChannelChangeItIsTriedOnceMoreUnlessOthersHoldTheStreams() = runTest {
        val until = RetryAfterLimit.oldStreamUntil(lookAgainAt = 31_000L, pickedAt = 0L)
        assertEquals(31_000L, until)
        suspend fun may(count: ProviderStreamCount, own: Int = 0) = RetryAfterLimit.mayRetry(until, { own }, { 0L }) { count }
        assertTrue(may(free))
        assertEquals(RetryAfterLimit.WAIT_MS, currentTime)
        assertTrue(may(ProviderStreamCount.UNKNOWN))
        // The one stream counted can be the old one.
        assertTrue(may(full))
        assertFalse(may(ProviderStreamCount(1, 2)))
        assertTrue(may(ProviderStreamCount(2, 3), own = 1))
        assertTrue(RetryAfterLimit.mayRetry(until, { 0 }, { 0L }) { awaitCancellation() })
    }
}
