package com.nuvio.app.features.trailer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrailerSoundTest {
    private var stored = false
    private var saves = 0

    /** A new one stands for a restart of the app: only [stored] remains. */
    private fun appStart() = TrailerSoundState(load = { stored }, save = { stored = it; saves++ })

    @Test
    fun `a trailer sounds when nothing else plays`() {
        val state = appStart()
        state.trailerStarts(otherAudioPlaying = false)
        assertFalse(state.muted.value)
        assertEquals(TrailerSession.Mixes, state.sound.value.session)
    }

    @Test
    fun `muted before the first trailer has asked`() = assertTrue(appStart().muted.value)

    @Test
    fun `other audio mutes the trailer and that is never saved`() {
        val state = appStart()
        state.trailerStarts(otherAudioPlaying = true)
        assertTrue(state.muted.value)
        assertEquals(TrailerSession.Quiet, state.sound.value.session)
        assertEquals(0, saves)

        state.trailerStarts(otherAudioPlaying = false)
        assertFalse(state.muted.value)
    }

    @Test
    fun `a tap over other audio takes the sound for this trailer only`() {
        val state = appStart()
        state.trailerStarts(otherAudioPlaying = true)
        state.tap(otherAudioPlaying = true)
        assertFalse(state.muted.value)
        assertEquals(TrailerSession.TakesOver, state.sound.value.session)
        assertFalse(stored)

        state.trailerStarts(otherAudioPlaying = true)
        assertTrue(state.muted.value)
    }

    @Test
    fun `sound turned off stays off after a restart until it is turned on`() {
        appStart().apply {
            trailerStarts(otherAudioPlaying = false)
            tap(otherAudioPlaying = false)
            assertTrue(muted.value)
        }
        appStart().apply {
            trailerStarts(otherAudioPlaying = false)
            assertTrue(muted.value)
            tap(otherAudioPlaying = false)
            assertFalse(muted.value)
        }
        appStart().apply {
            trailerStarts(otherAudioPlaying = false)
            assertFalse(muted.value)
        }
    }

    @Test
    fun `music that began while the sound was off is paused by the tap`() {
        stored = true
        val state = appStart()
        state.trailerStarts(otherAudioPlaying = false)
        state.tap(otherAudioPlaying = true)
        assertEquals(TrailerSession.TakesOver, state.sound.value.session)
        assertFalse(stored)
    }

    @Test
    fun `music that starts while the trailer sounds mutes it without saving`() {
        val state = appStart()
        state.trailerStarts(otherAudioPlaying = false)
        state.otherAudioStarted()
        assertTrue(state.muted.value)
        assertEquals(TrailerSession.Quiet, state.sound.value.session)
        assertEquals(0, saves)
    }

    @Test
    fun `turning the sound off again gives it back to the other audio`() {
        val state = appStart()
        state.trailerStarts(otherAudioPlaying = true)
        state.tap(otherAudioPlaying = true)
        state.tap(otherAudioPlaying = false)
        assertEquals(TrailerSession.Quiet, state.sound.value.session)
        assertTrue(stored)
    }
}
