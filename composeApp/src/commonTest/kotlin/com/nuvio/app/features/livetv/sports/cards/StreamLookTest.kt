package com.nuvio.app.features.livetv.sports.cards

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StreamLookTest {
    private val asked = ArrayList<String>()

    private fun look(playing: String?, counts: Map<String, Pair<Int?, Int?>>, asks: Int = 2, own: Map<String, Int> = emptyMap(), countable: (String) -> Boolean = { true }) =
        StreamLook(playing, own, asks, countable) { asked += it; counts[it] ?: Pair(null, null) }

    @Test
    fun eachProviderIsAskedOnceAndNoMoreThanAllowed() = runTest {
        val look = look("home", mapOf("a" to Pair(1, 1), "b" to Pair(1, 0), "c" to Pair(1, 0)))
        assertEquals(StreamDecision(StreamVerdict.BLOCKED, StreamBlock.PROVIDER_FULL), look.decide("a"))
        look.decide("a")
        assertEquals(StreamVerdict.ALLOW, look.decide("b").verdict)
        // A third request isn't made, so its room is unknown.
        assertEquals(StreamDecision(StreamVerdict.BLOCKED, StreamBlock.COUNT_UNKNOWN), look.decide("c"))
        assertEquals(listOf("a", "b"), asked)
    }

    @Test
    fun thePlayersOwnStreamMakesRoom() = runTest {
        assertEquals(StreamVerdict.ALLOW_AFTER_CLOSING_OWN, look("a", mapOf("a" to Pair(1, 1))).decide("a").verdict)
        assertEquals(StreamVerdict.BLOCKED, look("a", mapOf("a" to Pair(1, 2))).decide("a").verdict)
    }

    @Test
    fun aProviderThatCannotBeAskedIsUnknown() = runTest {
        assertEquals(StreamVerdict.ALLOW_AFTER_CLOSING_OWN, look("list", emptyMap()) { false }.decide("list").verdict)
        assertEquals(StreamBlock.COUNT_UNKNOWN, look("a", emptyMap()) { false }.decide("list").reason)
        // After a failure the player holds nothing: someone else may have taken the place.
        assertEquals(StreamBlock.COUNT_UNKNOWN, look(null, emptyMap()) { false }.decide("list").reason)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun aRecordingTakesItsPlace() = runTest {
        assertEquals(StreamVerdict.BLOCKED, look(null, mapOf("a" to Pair(1, 0)), own = mapOf("a" to 1)).decide("a").verdict)
    }

    @Test
    fun aProviderJustLeftIsLookedAtOnceMore() {
        val closed = JustClosed<String>()
        closed.left("a", 1_000L)
        assertEquals(31_000L, closed.lookAgainAt("a", 5_000L))
        assertNull(closed.lookAgainAt("b", 5_000L))
        // By then the count is not ours any more.
        assertNull(closed.lookAgainAt("a", 31_000L))
    }

    @Test
    fun aFullProviderJustLeftPlaysAsSoonAsItHasRoom() = runTest {
        val looks = ArrayList<Long>()
        val answer = lookAgainForRoom(mapOf("a" to 28_000L), { currentTime }, { true }) { provider ->
            looks += currentTime
            if (currentTime >= 10_000L) "play on $provider" else null
        }
        assertEquals("play on a", answer)
        assertEquals(listOf(5_000L, 10_000L), looks)
    }

    @Test
    fun aProviderThatStaysFullIsLookedAtUntilItsCountCanBeTrusted() = runTest {
        val looks = ArrayList<Pair<String, Long>>()
        val answer = lookAgainForRoom<String, String>(mapOf("a" to 12_000L, "b" to 4_000L), { currentTime }, { true }) {
            looks += it to currentTime
            null
        }
        assertNull(answer)
        assertEquals(listOf("a" to 5_000L, "b" to 5_000L, "a" to 10_000L, "a" to 12_000L), looks)
    }

    @Test
    fun withNoProviderJustLeftNothingWaits() = runTest {
        assertNull(lookAgainForRoom<String, String>(emptyMap(), { currentTime }, { true }) { error("not looked at") })
        assertEquals(0L, currentTime)
    }

    @Test
    fun aCancelledStartLooksNoMore() = runTest {
        var looks = 0
        val answer = lookAgainForRoom<String, String>(mapOf("a" to 30_000L), { currentTime }, { currentTime < 7_000L }) {
            looks++
            null
        }
        assertNull(answer)
        assertEquals(1, looks)
        assertEquals(7_000L, currentTime)
        // Cancelled while the provider was being asked: its answer doesn't start anything.
        var wanted = true
        assertNull(lookAgainForRoom(mapOf("a" to 30_000L), { currentTime }, { wanted }) { wanted = false; "play" })
    }
}
