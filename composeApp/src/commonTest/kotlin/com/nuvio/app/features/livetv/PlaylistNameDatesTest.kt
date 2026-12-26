package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.data.PlaylistNameDates
import com.nuvio.app.features.livetv.data.PlaylistNameDates.NameDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaylistNameDatesTest {
    private val hour = 3_600_000L
    private val midnight = 1_800_000_000_000L
    private val today = NameDate(2026, 12, 26)

    @Test
    fun readsTheFormsProvidersUse() {
        assertEquals(listOf(NameDate(null, 12, 26)), PlaylistNameDates.datesIn("NBA 01: Trail Blazers vs. Wizards (12.26 1:00 PM ET)"))
        assertEquals(listOf(NameDate(2026, 12, 26)), PlaylistNameDates.datesIn("Flyers vs Rangers (2026-12-26 21:00:00)"))
        assertEquals(listOf(NameDate(null, 12, 26)), PlaylistNameDates.datesIn("NFL | Bears at Lions Dec 26 3:30 PM"))
        assertEquals(listOf(NameDate(null, 9, 5)), PlaylistNameDates.datesIn("NCAAF: Ohio State SEPT 5, 12:00 PM"))
        assertEquals(listOf(NameDate(2026, 12, 26)), PlaylistNameDates.datesIn("PPV: Main Card 26-12-2026"))
    }

    @Test
    fun otherNumbersAreNotDates() {
        listOf("US: ESPN HD", "Movies 24/7", "Radio 5.1", "DOLBY 5.1 HEVC H.265", "Summer 12:30", "News 9-10", "Sky 1080-50", "Event 40-13-2026", "Dec 26", "")
            .forEach { assertTrue(PlaylistNameDates.datesIn(it).isEmpty(), it) }
    }

    @Test
    fun onlyDatesWithoutTodayCount() {
        val old = "NBA 01: Heat vs. Magic (12.25 7:00 PM ET)"
        val leftOver = "Gala (2025-11-19 20:00:00)"
        val ahead = "UFC (2027-01-12 21:00:00)"
        assertTrue(PlaylistNameDates.noneForToday(sequenceOf("ESPN", old, leftOver, ahead), today))
        assertFalse(PlaylistNameDates.noneForToday(sequenceOf(old, ahead, "NBA 02 (12.26 1:00 PM ET)"), today))
        // The same day of another year isn't today.
        assertTrue(PlaylistNameDates.noneForToday(sequenceOf("Gala (2025-12-26 20:00:00)"), today))
        // No dates at all: no reason for anything.
        assertFalse(PlaylistNameDates.noneForToday(sequenceOf("ESPN", "FOX 32"), today))
    }

    @Test
    fun waitsThreeHoursAndSixAfterADownloadToday() {
        fun due(fileMs: Long, now: Long) =
            PlaylistNameDates.dueEarly(sequenceOf("NBA 01 (12.25 7:00 PM ET)"), fileMs, now, midnight, today)
        // Downloaded late yesterday.
        assertFalse(due(midnight - hour, midnight + 2 * hour - 1))
        assertTrue(due(midnight - hour, midnight + 2 * hour))
        // Downloaded today and still nothing for today.
        assertFalse(due(midnight + 2 * hour, midnight + 8 * hour - 1))
        assertTrue(due(midnight + 2 * hour, midnight + 8 * hour))
    }
}
