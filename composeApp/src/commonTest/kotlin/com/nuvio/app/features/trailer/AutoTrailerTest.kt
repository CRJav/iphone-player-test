package com.nuvio.app.features.trailer

import androidx.compose.runtime.mutableStateOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoTrailerTest {
    private val source = TrailerPlaybackSource("https://example.com/a")
    private val dropped = mutableListOf<String>()
    private var droppedForCertain: Boolean? = null
    private val trailer = AutoTrailer(mutableStateOf(false), "x", dropAddress = ::drop)

    private fun drop(address: String, isCertain: Boolean) {
        dropped += address
        droppedForCertain = isCertain
    }

    @Test
    fun stoppedBeforeItsPictureItMayStartAgain() {
        trailer.start(source)
        trailer.stop()
        assertNull(trailer.source)
        assertFalse(trailer.over)
        trailer.start(source)
        assertEquals(source, trailer.source)
        assertEquals(emptyList(), dropped, "a player or another trailer says nothing against the address")
    }

    @Test
    fun stoppedAfterItsPictureItIsOver() {
        trailer.start(source)
        trailer.ready()
        assertTrue(trailer.showing)
        trailer.stop()
        assertFalse(trailer.showing)
        assertTrue(trailer.over)
        trailer.start(source)
        assertNull(trailer.source)
    }

    @Test
    fun givenUpWhileItWasLookedForItIsOver() {
        trailer.giveUp()
        assertTrue(trailer.over)
        trailer.start(source)
        assertNull(trailer.source)
    }

    @Test
    fun givenUpBeforeItsPictureItIsOverAndKeepsItsAddress() {
        trailer.start(source)
        trailer.giveUp()
        assertNull(trailer.source)
        assertTrue(trailer.over)
        assertEquals(emptyList(), dropped)
    }

    @Test
    fun failedBeforeItsPictureItIsOverAndDropsItsAddress() {
        trailer.start(source)
        trailer.failed()
        assertNull(trailer.source)
        assertTrue(trailer.over)
        assertEquals(listOf(source.videoUrl), dropped)
        trailer.failed()
        assertEquals(1, dropped.size)
    }

    @Test
    fun failedAfterItsPictureItKeepsItsAddress() {
        trailer.start(source)
        trailer.ready()
        trailer.failed()
        assertFalse(trailer.showing)
        assertTrue(trailer.over)
        assertEquals(emptyList(), dropped)
    }

    private fun missAfter(end: AutoTrailer.() -> Unit): TrailerMiss? {
        val other = AutoTrailer(mutableStateOf(false), "x", dropAddress = ::drop)
        other.start(source)
        assertNull(other.miss)
        other.end()
        assertNull(other.source)
        assertTrue(other.over)
        return other.miss
    }

    @Test
    fun nothingToPlayAndAnErrorAreCertainMisses() {
        trailer.foundNothing(isCertain = true)
        assertEquals(TrailerMiss.CERTAIN, trailer.miss)
        assertEquals(TrailerMiss.CERTAIN, missAfter { failed() })
        assertEquals(listOf(source.videoUrl), dropped)
        assertEquals(true, droppedForCertain)
    }

    @Test
    fun aMissingAnswerOrTooLongAWaitIsAnUncertainMiss() {
        trailer.foundNothing(isCertain = false)
        assertEquals(TrailerMiss.UNCERTAIN, trailer.miss)
        assertEquals(TrailerMiss.UNCERTAIN, missAfter { giveUp() })
        assertEquals(emptyList(), dropped)
        assertEquals(TrailerMiss.UNCERTAIN, missAfter { timedOut() })
        assertEquals(listOf(source.videoUrl), dropped, "the address may be why")
        assertEquals(false, droppedForCertain)
    }

    @Test
    fun stoppedItHasNotMissed() {
        trailer.start(source)
        trailer.stop()
        assertNull(trailer.miss)
        trailer.start(source)
        trailer.ready()
        trailer.stop()
        assertNull(trailer.miss)
    }

    @Test
    fun afterItsPictureNothingIsAMiss() {
        trailer.start(source)
        trailer.ready()
        trailer.failed()
        trailer.giveUp()
        assertNull(trailer.miss)
        val hadItsTurn = AutoTrailer(mutableStateOf(true), "x", dropAddress = { _, _ -> })
        hadItsTurn.giveUp()
        assertNull(hadItsTurn.miss)
    }
}
