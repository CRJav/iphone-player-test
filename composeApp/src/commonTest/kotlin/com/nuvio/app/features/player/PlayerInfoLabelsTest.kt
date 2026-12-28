package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerInfoLabelsTest {

    @Test
    fun theLabelsComeInTheirOrder() {
        val info = PlayerMediaInfo(
            videoCodec = "HEVC", videoWidth = 3840, videoHeight = 1600,
            audioCodec = "E-AC-3", audioChannels = 6, hdr = listOf("HDR10"),
        )
        assertEquals(listOf("4K", "HDR10", "HEVC", "DD+", "5.1"), playerInfoLabels(info))
    }

    @Test
    fun whatThePlayerDoesNotReportIsLeftOut() {
        assertTrue(playerInfoLabels(PlayerMediaInfo()).isEmpty())
        // Ten bits and 4K alone are no HDR.
        val info = PlayerMediaInfo(videoCodec = "HEVC", videoWidth = 3840, videoHeight = 2160, bitDepth = 10)
        assertEquals(listOf("4K", "HEVC"), playerInfoLabels(info))
        assertEquals(listOf("AVC"), playerInfoLabels(PlayerMediaInfo(videoCodec = "AVC", videoWidth = 1920)))
    }

    @Test
    fun dolbyVisionIsNotAlsoCalledHdr10() {
        assertEquals(listOf("Dolby Vision"), playerInfoLabels(PlayerMediaInfo(hdr = listOf("DV", "HDR10"))))
        assertEquals(listOf("HLG"), playerInfoLabels(PlayerMediaInfo(hdr = listOf("HLG"))))
    }

    @Test
    fun atmosAndMasterAudioOnlyWhenReported() {
        val atmos = PlayerMediaInfo(audioCodec = "TrueHD", audioProfiles = listOf("Dolby TrueHD + Dolby Atmos"), audioChannels = 8)
        assertEquals(listOf("TrueHD", "Atmos", "7.1"), playerInfoLabels(atmos))
        assertEquals(listOf("DTS"), playerInfoLabels(PlayerMediaInfo(audioCodec = "DTS")))
        assertEquals(listOf("DTS-HD MA"), playerInfoLabels(PlayerMediaInfo(audioCodec = "DTS", audioProfiles = listOf("DTS-HD MA"))))
    }

    @Test
    fun theYearIsTheFirstOne() {
        assertEquals("2019", playerInfoYear("2019-2024"))
        assertEquals("2026", playerInfoYear("2026"))
        assertNull(playerInfoYear("soon"))
        assertNull(playerInfoYear(null))
    }
}
