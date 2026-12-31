package com.nuvio.app.features.trailer

import androidx.compose.runtime.mutableStateOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoTrailerTest {
    private val source = TrailerPlaybackSource("https://example.com/a")
    private val trailer = AutoTrailer(mutableStateOf(false), "x")

    @Test
    fun stoppedBeforeItsPictureItMayStartAgain() {
        trailer.start(source)
        trailer.stop()
        assertNull(trailer.source)
        assertFalse(trailer.over)
        trailer.start(source)
        assertEquals(source, trailer.source)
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
    fun endedWhileItWasLookedForItIsOver() {
        trailer.end()
        assertTrue(trailer.over)
        trailer.start(source)
        assertNull(trailer.source)
    }
}
