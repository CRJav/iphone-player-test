package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NewPlayerDesignTest {

    @Test
    fun theSwitchIsOnUntilTheViewerChooses() {
        assertTrue(PlayerSettingsUiState().newPlayerDesign)
    }

    @Test
    fun onlyFilmsAndEpisodesOnAnIphoneGetIt() {
        for (kind in PlayerKind.entries) {
            assertEquals(kind == PlayerKind.FILM_OR_EPISODE, usesNewPlayerDesign(enabled = true, kind = kind, iphone = true), "$kind")
            assertFalse(usesNewPlayerDesign(enabled = true, kind = kind, iphone = false), "$kind")
            assertFalse(usesNewPlayerDesign(enabled = false, kind = kind, iphone = true), "$kind")
        }
    }

    @Test
    fun recordingsClipsAndCatchUpKeepTheOldPlayer() {
        // A recording has its own provider id; catch-up and a sports clip have Live TV's.
        for (ownedByLiveTv in listOf(false, true)) {
            val kind = playerKindOf(false, ownedByLiveTv, "livetv", "livetv")
            assertFalse(usesNewPlayerDesign(enabled = true, kind = kind, iphone = true))
        }
    }
}
