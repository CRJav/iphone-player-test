package com.nuvio.app.features.livetv

import com.nuvio.app.features.livetv.data.PlaylistNameDates
import com.nuvio.app.features.livetv.data.PlaylistNameDates.NameDate
import com.nuvio.app.features.livetv.data.PlaylistReadAgain
import com.nuvio.app.features.livetv.data.PlaylistReadAgain.Answer
import com.nuvio.app.features.livetv.model.LiveChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PlaylistNameDatesTest {
    private val hour = 3_600_000L
    private val midnight = 1_800_000_000_000L
    private val today = NameDate(2026, 12, 26)

    private fun channel(name: String, group: String = "Events") = LiveChannel(
        key = "$group/$name", sourceId = "p", sourceName = "P", name = name, tvgId = null, tvgName = null, logo = null,
        groupId = "p::$group", group = group, number = 1, url = "",
    )

    private fun withoutToday(vararg names: String) = PlaylistNameDates.seriesWithoutToday(names.asSequence().map { channel(it) }, today)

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
        assertEquals(listOf("NBA", "Events"), withoutToday("ESPN", old, leftOver, ahead))
        // Today's name anywhere in the series, before or after the old ones.
        assertEquals(emptyList<String>(), withoutToday(old, "NBA 02 (12.26 1:00 PM ET)"))
        assertEquals(emptyList<String>(), withoutToday("NBA 02 (12.26 1:00 PM ET)", old))
        assertEquals(emptyList<String>(), withoutToday(leftOver, ahead, "Boxing (2026-12-26 21:00:00)"))
        // The same day of another year isn't today.
        assertEquals(listOf("Events"), withoutToday("Gala (2025-12-26 20:00:00)"))
        // No dates at all: no reason for anything.
        assertEquals(emptyList<String>(), withoutToday("ESPN", "FOX 32", "NBA 05:"))
    }

    @Test
    fun aSeriesIsThePrefixBeforeTheChannelNumber() {
        assertEquals("NBA", PlaylistNameDates.prefixOf("NBA 04: Nets vs. Knicks (12.27 6:00 PM ET)"))
        assertEquals("NBA", PlaylistNameDates.prefixOf("NBA 01 (12.25 7:00 PM ET)"))
        assertEquals("NFL", PlaylistNameDates.prefixOf("NFL | 05"))
        assertEquals("NFL", PlaylistNameDates.prefixOf("NFL | 05 Bears at Lions (12.26 1:00 PM ET)"))
        assertEquals("ESPN+", PlaylistNameDates.prefixOf("ESPN+ 12: Drake at Butler (2026-12-26 21:00:00)"))
        // The numbers of a date, a time or a team aren't a channel's.
        listOf("NFL | Bears at Lions Dec 26 3:30 PM", "Flyers vs Rangers (2026-12-26 21:00:00)", "NBA 7:30 PM Heat (12.26 7:30 PM)",
            "Philadelphia 76ers at Heat (12.26 7:00 PM ET)", "Bayern vs Mainz 05 (2026-12-26 15:30:00)")
            .forEach { assertNull(PlaylistNameDates.prefixOf(it), it) }
    }

    @Test
    fun oneSeriesWithTodaysNamesDoesNotHideAnother() {
        val nfl = channel("NFL 01: Bears at Lions (12.26 1:00 PM ET)")
        val oldNba = channel("NBA 04: Nets vs. Knicks (12.25 6:00 PM ET)")
        fun series(vararg channels: LiveChannel) = PlaylistNameDates.seriesWithoutToday(channels.asSequence(), today)
        assertEquals(listOf("NBA"), series(nfl, oldNba))
        assertEquals(emptyList<String>(), series(nfl, oldNba, channel("nba | 05 Heat at Magic (12.26 7:00 PM ET)")))
        // The same prefix in another group is another series.
        assertEquals(listOf("NBA"), series(oldNba, channel("NBA 04: Nets vs. Knicks (12.26 6:00 PM ET)", group = "US Sports")))
        // Without a channel number the group is the series.
        assertEquals(listOf("PPV"), series(nfl, channel("Main Card (2026-12-25 21:00:00)", group = "PPV")))
    }

    @Test
    fun waitsThreeHoursAndSixAfterADownloadToday() {
        // The NFL has names for today, the NBA doesn't: late names or no game today, the waits are the same.
        fun dueSeries(fileMs: Long, now: Long, vararg names: String) =
            PlaylistNameDates.dueEarly(names.asSequence().map { channel(it) }, fileMs, null, now, midnight, today)
        fun due(fileMs: Long, now: Long) =
            dueSeries(fileMs, now, "NFL 01 (12.26 1:00 PM ET)", "NBA 01 (12.25 7:00 PM ET)") == listOf("NBA")
        fun notDue(fileMs: Long, now: Long) =
            dueSeries(fileMs, now, "NFL 01 (12.26 1:00 PM ET)", "NBA 01 (12.25 7:00 PM ET)").isEmpty()
        // Downloaded late yesterday.
        assertTrue(notDue(midnight - hour, midnight + 2 * hour - 1))
        assertTrue(due(midnight - hour, midnight + 2 * hour))
        // Downloaded today and still nothing for today.
        assertTrue(notDue(midnight + 2 * hour, midnight + 8 * hour - 1))
        assertTrue(due(midnight + 2 * hour, midnight + 8 * hour))
        // Names for today everywhere, or no dates: never.
        assertTrue(dueSeries(midnight - 30 * hour, midnight + 8 * hour, "NFL 01 (12.26 1:00 PM ET)", "NBA 01 (12.26 7:00 PM ET)", "ESPN").isEmpty())
        assertTrue(dueSeries(midnight - 30 * hour, midnight + 8 * hour, "ESPN", "NBA 05:").isEmpty())
    }

    @Test
    fun aPlaylistIsReadAgainForAGameOnceInHalfAnHour() {
        val minute = 60_000L
        val now = midnight
        fun answer(fileMin: Int, triedMin: Int? = null, video: Boolean = false) =
            PlaylistReadAgain.answer(now - fileMin * minute, triedMin?.let { now - it * minute }, now, video)
        assertEquals(Answer.NEW_ENOUGH, answer(29))
        assertEquals(Answer.READ, answer(30))
        // A try that failed leaves the file old: it counts all the same.
        assertEquals(Answer.JUST_TRIED, answer(24 * 60, triedMin = 29))
        assertEquals(Answer.READ, answer(24 * 60, triedMin = 30))
        assertEquals(Answer.VIDEO_PLAYING, answer(24 * 60, video = true))
        assertEquals(Answer.NEW_ENOUGH, answer(29, video = true))
        // Never read at all.
        assertEquals(Answer.READ, PlaylistReadAgain.answer(0L, null, now, videoPlaying = false))
    }

    @Test
    fun aFailedTryHoldsTheEarlyReadForAnHour() {
        val minute = 60_000L
        val now = midnight + 8 * hour
        fun due(fileMs: Long, triedMs: Long?, name: String = "NBA 01 (12.25 7:00 PM ET)") =
            PlaylistNameDates.dueEarly(sequenceOf(channel(name)), fileMs, triedMs, now, midnight, today).isNotEmpty()
        // The file stays from the evening before: the server didn't answer.
        val old = midnight - 5 * hour
        assertTrue(due(old, null))
        assertTrue(!due(old, now - 59 * minute))
        assertTrue(due(old, now - 61 * minute))
        // Only with names out of date and a file old enough: 3 hours, or 6 for one from today.
        assertTrue(!due(old, now - 61 * minute, name = "NBA 01 (12.26 7:00 PM ET)"))
        assertTrue(!due(now - 5 * hour, now - 61 * minute))
        assertTrue(due(now - 6 * hour, now - 61 * minute))
        // A try that worked made the file new: the file's hours count, not the hour.
        assertTrue(!due(now - 2 * hour, now - 2 * hour))
        // A tap goes by its half hour only.
        assertEquals(Answer.READ, PlaylistReadAgain.answer(old, now - 31 * minute, now, videoPlaying = false))
    }

    @Test
    fun triesAreKeptOverARestart() {
        val now = midnight
        val text = PlaylistReadAgain.writeTries(mapOf("a.m3u" to now - hour, "b c.m3u" to now, "old.m3u" to now - 24 * hour), now)
        assertEquals(mapOf("a.m3u" to now - hour, "b c.m3u" to now), PlaylistReadAgain.readTries(text, now))
        // The clock was set back: a try ahead of now doesn't count. Nor does anything that isn't one.
        assertEquals(mapOf("a.m3u" to now - hour), PlaylistReadAgain.readTries(text, now - 1))
        assertTrue(PlaylistReadAgain.readTries("\nx\n12\nabc d.m3u", now).isEmpty())
    }

    @Test
    fun fixChannelReadsAgainOnlyWithoutARealChannel() = runTest {
        suspend fun steps(here: Int?, real: Boolean, fresh: Int?): Pair<Int, List<String>> {
            val done = ArrayList<String>()
            val found = PlaylistReadAgain.search(
                here = { done += "here"; here }, real = { real },
                fresh = { done += "fresh"; fresh }, settled = { done += "settled"; 9 })
            return found to done
        }
        assertEquals(2 to listOf("here"), steps(here = 2, real = true, fresh = 5))
        assertEquals(5 to listOf("here", "fresh"), steps(here = 0, real = false, fresh = 5))
        // Only a team's own channel: it looks further, and that one still counts when there is nothing to read.
        assertEquals(5 to listOf("here", "fresh"), steps(here = 1, real = false, fresh = 5))
        assertEquals(1 to listOf("here", "fresh"), steps(here = 1, real = false, fresh = null))
        assertEquals(9 to listOf("here", "fresh", "settled"), steps(here = null, real = false, fresh = null))
    }
}
