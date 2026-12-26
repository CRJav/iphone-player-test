package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals

/** The channel to open is always on provider "p"; "q" is any other one. */
class StreamGuardTest {

    private val allow = StreamDecision(StreamVerdict.ALLOW)
    private val closeFirst = StreamDecision(StreamVerdict.ALLOW_AFTER_CLOSING_OWN)
    private val full = StreamDecision(StreamVerdict.BLOCKED, StreamBlock.PROVIDER_FULL)
    private val unknown = StreamDecision(StreamVerdict.BLOCKED, StreamBlock.COUNT_UNKNOWN)

    private fun decide(playing: String?, max: Int?, active: Int?, own: Int = 0) =
        StreamGuard.decide("p", playing, mapOf("p" to ProviderStreams(max, active, own)))

    @Test
    fun anotherDeviceIsNeverThrownOff() {
        assertEquals(full, decide(playing = null, max = 1, active = 1)) // the TV watches, this phone is idle
        assertEquals(full, decide(playing = "q", max = 1, active = 1))
        assertEquals(full, decide(playing = "p", max = 1, active = 2, own = 1)) // both are on it already
        assertEquals(full, decide(playing = "q", max = 2, active = 3))
    }

    @Test
    fun aFreeStreamOfAnotherProviderIsTaken() {
        assertEquals(allow, decide(playing = null, max = 1, active = 0))
        assertEquals(allow, decide(playing = "q", max = 2, active = 1))
    }

    @Test
    fun thePlayersOwnStreamClosesFirstEvenWithRoom() {
        assertEquals(closeFirst, decide(playing = "p", max = 1, active = 1, own = 1))
        assertEquals(closeFirst, decide(playing = "p", max = 2, active = 2, own = 1)) // the TV has the other one
        assertEquals(closeFirst, decide(playing = "p", max = 5, active = 1, own = 1))
    }

    @Test
    fun aCountThatLagsBehindThePlayerStillWorks() {
        assertEquals(closeFirst, decide(playing = "p", max = 1, active = 0, own = 1))
        assertEquals(closeFirst, decide(playing = "p", max = 1, active = 1, own = 0)) // our own count was made too early
    }

    @Test
    fun aStreamJustClosedThatIsStillCountedReadsAsAnothers() {
        assertEquals(full, decide(playing = "q", max = 1, active = 1, own = 0))
    }

    @Test
    fun anUnknownCountIsOneConnection() {
        for ((max, active) in listOf(null to null, 0 to 0, null to 1, 2 to null, 2 to -1)) {
            assertEquals(closeFirst, decide("p", max, active), "$max $active")
            assertEquals(unknown, decide("q", max, active), "$max $active")
            assertEquals(unknown, decide(null, max, active), "$max $active")
        }
        assertEquals(unknown, StreamGuard.decide("p", "q", emptyMap()))
        assertEquals(closeFirst, StreamGuard.decide("p", "p", emptyMap()))
    }

    @Test
    fun aRecordingKeepsItsPlace() {
        assertEquals(full, decide(playing = "q", max = 1, active = 1, own = 1))
        assertEquals(full, decide(playing = "q", max = 1, active = 0, own = 1)) // not in the provider's count yet
        assertEquals(allow, decide(playing = "q", max = 2, active = 1, own = 1))
        assertEquals(closeFirst, decide(playing = "p", max = 2, active = 2, own = 2))
        assertEquals(full, decide(playing = "p", max = 2, active = 3, own = 2)) // and the TV has one
    }

    @Test
    fun onlyTheWantedProviderCounts() {
        val providers = mapOf("p" to ProviderStreams(max = 1, active = 0), "q" to ProviderStreams(max = 1, active = 1, own = 1))
        assertEquals(allow, StreamGuard.decide("p", "q", providers))
    }
}
