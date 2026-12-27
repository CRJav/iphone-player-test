package com.nuvio.app.features.livetv.home

import com.nuvio.app.features.livetv.sports.SportsAutoplayMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeSavedRowsCodecTest {
    @Test fun savedKindsKeepTheirIdentityPositionAndNamesAcrossThePortableRowCodec() {
        val rows = listOf(HomeLiveRow.downloads().copy(id = "saved-downloads", title = "Offline", after = "continue"),
            HomeLiveRow.recordings().copy(id = "saved-recordings", title = "Saved TV", after = "livetv_saved-downloads"))
        val restored = HomeLiveRow.decode(HomeLiveRow.encode(rows))
        assertEquals(rows, restored)
        assertTrue(restored.all { it.isKnown && it.isSavedRow })
    }

    @Test fun aSportsRowsTapKeepsOnlyAChoiceYouMade() {
        fun saved(fields: String) = HomeLiveRow.decode("""[{"id":"row","kind":"sports","source":"",$fields}]""").single()
        fun restored(row: HomeLiveRow) = HomeLiveRow.decode(HomeLiveRow.encode(listOf(row))).single()

        // Every row was saved with false, chosen or not: it follows Game Autoplay, also after it's saved again.
        val old = saved(""""playsGame":false""")
        for (row in listOf(old, restored(old), restored(old.copy(title = "Renamed")))) {
            assertFalse(row.playsGame); assertFalse(row.opensGamePage)
            assertTrue(row.tapPlays(SportsAutoplayMode.IMMEDIATE)); assertTrue(row.tapPlays(SportsAutoplayMode.CHECK))
            assertFalse(row.tapPlays(SportsAutoplayMode.OFF))
        }
        // The game page, chosen here, stays.
        val page = restored(old.copy(opensGamePage = true))
        assertTrue(page.opensGamePage)
        SportsAutoplayMode.entries.forEach { assertFalse(page.tapPlays(it)) }
        // Play, chosen here or saved by an older version, plays in every mode.
        for (row in listOf(saved(""""playsGame":true"""), restored(old.copy(playsGame = true)), saved(""""playsGame":true,"opensGamePage":true"""))) {
            assertTrue(row.playsGame); assertFalse(row.opensGamePage)
            SportsAutoplayMode.entries.forEach { assertTrue(row.tapPlays(it)) }
        }
    }

    @Test fun editingAKnownRowDoesNotDropANewerDevicesUnknownKind() {
        val unknown = HomeLiveRow("future", "future-tv-kind", "future:source", title = "Other device row", after = "continue", shape = "future-shape")
        val known = HomeLiveRow.channels("favorites").copy(id = "known")
        val original = HomeLiveRow.encode(listOf(unknown, known))
        val edited = HomeLiveRow.decode(original).map { if (it.id == known.id) it.copy(title = "Edited") else it }
        val restored = HomeLiveRow.decode(HomeLiveRow.encode(edited))
        assertEquals(unknown, restored.first())
        assertFalse(restored.first().isKnown); assertFalse(restored.first().isSavedRow)
        assertEquals("Edited", restored.last().title)
    }
}
