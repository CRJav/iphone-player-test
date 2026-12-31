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
    private val trailer = AutoTrailer(mutableStateOf(false), "x", dropAddress = { dropped += it })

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

    @Test
    fun withoutAFirstPictureItHasMissed() {
        trailer.giveUp()
        assertTrue(trailer.missed)
        val other = AutoTrailer(mutableStateOf(false), "x", dropAddress = {})
        other.start(source)
        assertFalse(other.missed)
        other.failed()
        assertTrue(other.missed)
    }

    @Test
    fun stoppedItHasNotMissed() {
        trailer.start(source)
        trailer.stop()
        assertFalse(trailer.missed)
        trailer.start(source)
        trailer.ready()
        trailer.stop()
        assertFalse(trailer.missed)
    }

    @Test
    fun afterItsPictureNothingIsAMiss() {
        trailer.start(source)
        trailer.ready()
        trailer.failed()
        trailer.giveUp()
        assertFalse(trailer.missed)
        val hadItsTurn = AutoTrailer(mutableStateOf(true), "x", dropAddress = {})
        hadItsTurn.giveUp()
        assertFalse(hadItsTurn.missed)
    }
}
