package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerWindowTest {

    @Test
    fun awayNeedsAWindowAndTheBackground() {
        assertEquals(WindowKind.NONE, windowKind(windowOpen = false, background = true))
        assertEquals(WindowKind.IN_APP, windowKind(windowOpen = true, background = false))
        assertEquals(WindowKind.AWAY, windowKind(windowOpen = true, background = true))
    }

    @Test
    fun theSurfaceStaysOnlyForTheChannelOpenedInTheWindow() {
        val first = surface("one", 0)
        val second = surface("two", 1)
        val window = WindowSurface(composedAs = first, plays = second)
        assertEquals(second, surfaceKeyFor(second, null))
        assertEquals(first, surfaceKeyFor(second, window))
        // A reconnect, and going back to the first channel in the player: a new engine each.
        assertEquals(surface("two", 2), surfaceKeyFor(surface("two", 2), window))
        assertEquals(surface("one", 1), surfaceKeyFor(surface("one", 1), window))
    }

    @Test
    fun aGiveUpGoesBackToTheLastChannelThatPlayed() {
        val last = LastPlayed<String>()
        // A plays, B and its second channel C don't.
        last.leaving("A")
        last.leaving("B")
        assertEquals("A", last.take())
        assertNull(last.take())
        // A, then B plays, then C doesn't.
        last.leaving("A")
        last.forget()
        last.leaving("B")
        assertEquals("B", last.take())
        last.leaving("A")
        last.forget()
        assertNull(last.take())
    }

    @Test
    fun theSilentStandInIsNoSound() {
        assertTrue(windowHasSound("audiounit", hasAudioTrack = true))
        assertFalse(windowHasSound("null", hasAudioTrack = true))
        assertFalse(windowHasSound("", hasAudioTrack = true))
        assertTrue(windowHasSound("", hasAudioTrack = false))
    }

    @Test
    fun theLogKeepsNoAddress() {
        assertEquals("error at <link> now", awayLogText("error at http://example.test/a/b.ts\nnow"))
        assertEquals("host <link> with <login>", awayLogText("host example.test:80/a with token=abc"))
        assertEquals("Newcastle - Man City: no switch (locked)", awayLogText("Newcastle - Man City: no switch (locked)"))
    }

    private fun surface(name: String, generation: Int) =
        SurfaceKey(PlaybackKey(sourceIdentity = name, videoId = name, seasonNumber = null, episodeNumber = null), generation)
}
