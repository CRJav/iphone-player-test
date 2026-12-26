package com.nuvio.app.features.livetv.home

import com.nuvio.app.features.livetv.ondemand.VodItem
import com.nuvio.app.features.livetv.ondemand.VodKind
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpoilerFreeReplayTest {
    private val item = VodItem("provider", VodKind.MOVIE, "1", "Reds beat Blues", "https://example.com/a.jpg", "group", "mp4", null, null, null, 0L)

    private fun saved(title: String, poster: String? = null) = WatchProgressEntry(
        contentType = "movie", parentMetaId = "m", parentMetaType = "movie", videoId = "v", title = title, poster = poster,
        lastPositionMs = 1L, durationMs = 2L, lastUpdatedEpochMs = 3L,
    )

    @Test
    fun aReplaySavedUnderItsOwnNameKeepsIt() {
        val shown = spoilerFreeReplay(item, saved("Reds – Blues"))
        assertEquals("Reds – Blues", shown.name)
        assertNull(shown.icon)
        assertEquals(item.uid, shown.uid)
    }

    @Test
    fun anyOtherFilmStaysAsItIs() {
        assertEquals(item, spoilerFreeReplay(item, saved("A matched title", poster = "https://example.com/b.jpg")))
        assertEquals(item, spoilerFreeReplay(item, saved(item.displayTitle)))
    }
}
