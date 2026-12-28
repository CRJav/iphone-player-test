package com.nuvio.app.features.trailer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoTrailerRulesTest {
    private val wifi = TrailerNetwork(mobileData = false, lowDataMode = false)
    private val fine = TrailerConditions(
        switchedOn = true,
        alsoOnMobileData = true,
        network = wifi,
        playerActive = false,
        vpnProtected = false,
        inFront = true,
        onScreen = true,
    )

    @Test
    fun `plays when nothing forbids it`() = assertTrue(mayPlayTrailer(fine))

    @Test
    fun `each reason alone forbids it`() {
        assertFalse(mayPlayTrailer(fine.copy(switchedOn = false)))
        assertFalse(mayPlayTrailer(fine.copy(network = null)))
        assertFalse(mayPlayTrailer(fine.copy(playerActive = true)))
        assertFalse(mayPlayTrailer(fine.copy(vpnProtected = true)))
        assertFalse(mayPlayTrailer(fine.copy(inFront = false)))
        assertFalse(mayPlayTrailer(fine.copy(onScreen = false)))
    }

    @Test
    fun `mobile data follows its own switch`() {
        val mobile = fine.copy(network = wifi.copy(mobileData = true))
        assertTrue(mayPlayTrailer(mobile))
        assertFalse(mayPlayTrailer(mobile.copy(alsoOnMobileData = false)))
        assertTrue(mayPlayTrailer(fine.copy(alsoOnMobileData = false)))
    }

    @Test
    fun `low data mode forbids it on any network`() {
        assertFalse(mayPlayTrailer(fine.copy(network = wifi.copy(lowDataMode = true))))
        assertFalse(mayPlayTrailer(fine.copy(network = TrailerNetwork(mobileData = true, lowDataMode = true))))
    }

    @Test
    fun `hls comes first`() {
        val chosen = chooseAvPlayerTrailer("hls", listOf(mp4("both", 1080)), listOf(mp4("picture", 1080)), listOf(m4a))
        assertEquals(TrailerPlaybackSource(videoUrl = "hls"), chosen)
    }

    @Test
    fun `a good file with both is not joined from two`() {
        val chosen = chooseAvPlayerTrailer(null, listOf(mp4("small", 360), mp4("both", 720)), listOf(mp4("picture", 1080)), listOf(m4a))
        assertEquals(TrailerPlaybackSource(videoUrl = "both"), chosen)
    }

    @Test
    fun `picture and sound are joined when the file with both is small`() {
        val chosen = chooseAvPlayerTrailer(
            null,
            listOf(mp4("both", 360)),
            listOf(mp4("huge", 2160), mp4("picture", 1080), mp4("less", 480)),
            listOf(TrailerFormat("opus", "webm"), m4a),
        )
        assertEquals(TrailerPlaybackSource(videoUrl = "picture", audioUrl = "sound"), chosen)
    }

    @Test
    fun `without a playable sound the small file with both is used`() {
        val chosen = chooseAvPlayerTrailer(null, listOf(mp4("both", 360)), listOf(mp4("picture", 1080)), listOf(TrailerFormat("opus", "webm")))
        assertEquals(TrailerPlaybackSource(videoUrl = "both"), chosen)
    }

    @Test
    fun `webm vp9 and av1 are no trailer`() {
        val pictures = listOf(TrailerFormat("a", "webm", "vp9", 1080), TrailerFormat("b", "mp4", "av1", 1080))
        assertNull(chooseAvPlayerTrailer(null, emptyList(), pictures, listOf(m4a)))
        assertNull(chooseAvPlayerTrailer("", emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun `an add-on address is judged by its ending`() {
        val host = "https:" + "//media.example/"
        assertTrue(avPlayerMayOpen(host + "trailer.mp4"))
        assertTrue(avPlayerMayOpen(host + "trailer.m3u8?token=a.webm"))
        assertTrue(avPlayerMayOpen(host + "trailer"))
        assertFalse(avPlayerMayOpen(host + "trailer.WEBM?x=1"))
        assertFalse(avPlayerMayOpen(host + "trailer.mkv"))
        assertFalse(avPlayerMayOpen(""))
    }

    private fun mp4(url: String, height: Int) = TrailerFormat(url, "mp4", "avc", height)
    private val m4a = TrailerFormat("sound", "m4a")
}
