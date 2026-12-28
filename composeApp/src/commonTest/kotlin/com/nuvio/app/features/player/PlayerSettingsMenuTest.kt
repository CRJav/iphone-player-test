package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerSettingsMenuTest {

    private fun rows(
        hasSources: Boolean = true,
        offersParty: Boolean = true,
        inParty: Boolean = false,
        more: List<PlayerMoreRow> = listOf(PlayerMoreRow.VIDEO_SETTINGS),
    ) = playerMenuRows(hasSources, offersParty, inParty, more)

    @Test
    fun allRowsInTheOrderOfTheDrawing() {
        assertEquals(
            listOf(
                PlayerMenuRow.AUDIO, PlayerMenuRow.SUBTITLES, PlayerMenuRow.SOURCE, PlayerMenuRow.SPEED,
                PlayerMenuRow.SLEEP_TIMER, PlayerMenuRow.WATCH_PARTY, PlayerMenuRow.MORE,
            ),
            rows(),
        )
    }

    @Test
    fun whatDoesNotApplyIsLeftOut() {
        assertFalse(PlayerMenuRow.SOURCE in rows(hasSources = false))
        assertFalse(PlayerMenuRow.WATCH_PARTY in rows(offersParty = false))
        assertFalse(PlayerMenuRow.MORE in rows(more = emptyList()))
        assertEquals(
            listOf(PlayerMenuRow.AUDIO, PlayerMenuRow.SUBTITLES, PlayerMenuRow.SPEED, PlayerMenuRow.SLEEP_TIMER),
            rows(hasSources = false, offersParty = false, more = emptyList()),
        )
    }

    @Test
    fun aWatchPartyHidesTheSleepTimerOnly() {
        assertEquals(rows() - PlayerMenuRow.SLEEP_TIMER, rows(inParty = true))
    }

    @Test
    fun moreOptionsEachOnTheirOwnCondition() {
        assertTrue(playerMoreRows(false, false, false, false, false).isEmpty())
        assertEquals(PlayerMoreRow.entries.toList(), playerMoreRows(true, true, true, true, true))
        assertEquals(listOf(PlayerMoreRow.CHAPTERS), playerMoreRows(true, false, false, false, false))
        assertEquals(listOf(PlayerMoreRow.VIDEO_SETTINGS), playerMoreRows(false, true, false, false, false))
        assertEquals(listOf(PlayerMoreRow.EXTERNAL_PLAYER), playerMoreRows(false, false, true, false, false))
        assertEquals(listOf(PlayerMoreRow.SUBMIT_INTRO), playerMoreRows(false, false, false, true, false))
        assertEquals(listOf(PlayerMoreRow.SWITCH_ENGINE), playerMoreRows(false, false, false, false, true))
    }
}
