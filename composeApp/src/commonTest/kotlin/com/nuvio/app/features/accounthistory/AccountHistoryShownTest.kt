package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.tracking.TrackingListStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountHistoryShownTest {
    private fun progress(vararg rows: String) = historyRows(HistoryKind.PROGRESS, rows.joinToString(",", "[", "]"))

    @Test
    fun theAccountsPlacesTakeThePlaceOfThePhonesOwn() {
        val onDemand = movie("tmdb:7", 5).copy(videoId = "livetv-ondemand:movie:1:7", providerAddonId = "livetv-ondemand")
        val shown = progressToShow(
            phone = listOf(movie("tt1", 100, title = "Known here"), movie("tt2", 100), onDemand),
            rows = progress(progressRow("tt1", 200), progressRow("tt3", 50)),
        )
        assertEquals(listOf("tmdb:7", "tt1", "tt3"), shown.map { it.parentMetaId })
        val known = shown.single { it.parentMetaId == "tt1" }
        assertEquals("Known here", known.title)
        assertEquals(200L, known.lastUpdatedEpochMs)
        assertEquals("tt3", shown.last().title)
    }

    @Test
    fun theSamePlaceKeepsWhatThePhoneKnowsAboutIt() {
        val own = movie("tt1", 100).copy(lastSourceUrl = "made-up-source", providerName = "Made up")
        assertEquals(own.copy(progressKey = "tt1"), progressToShow(listOf(own), progress(progressRow("tt1", 100))).single())
        // Another film of the same title hands nothing over.
        val other = own.copy(parentMetaId = "tmdb:1", poster = "made-up-poster")
        val shown = progressToShow(listOf(movie("tt1", 50), other), progress(progressRow("tt1", 100))).single()
        assertEquals("tt1", shown.parentMetaId)
        assertNull(shown.lastSourceUrl)
        assertNull(shown.poster)
    }

    @Test
    fun aPlaceFromAnotherDeviceDoesNotNameThisPhonesSource() {
        val own = movie("tt1", 100).copy(videoId = "livetv-ondemand:movie:1:1", providerAddonId = "livetv-ondemand")
        val shown = progressToShow(listOf(own), progress(progressRow("tt1", 200))).single()
        assertEquals("tt1", shown.videoId)
        assertNull(shown.providerAddonId)
    }

    @Test
    fun whatWaitsShowsAlready() {
        val phone = HistoryFixture()
        phone.pushMovie("tt1")
        phone.deleteMovie("tt2")
        phone.deleteMovie("tt3")
        val rows = progress(
            progressRow("tt1", phone.now - 1), progressRow("tt2", phone.now - 1), progressRow("tt3", phone.now + 1),
        )
        val shown = rowsWithWaiting(HistoryKind.PROGRESS, rows, phone.queue.waiting(testLink))
        assertEquals(listOf("tt1" to phone.now, "tt3" to phone.now + 1), shown.map { it.contentId to it.timeMs })
    }

    @Test
    fun aHiddenEntryComesBackWhenTheAccountsIsNewer() {
        val files = FakeFiles()
        val key = HistoryKey.progress("tt1").identity
        HiddenHistory(files).hide(testLink, mapOf(key to 100L))
        val hidden = HiddenHistory(files)
        assertTrue(hidden.isHidden(testLink, progress(progressRow("tt1", 100)).single()))
        assertFalse(hidden.isHidden(testLink, progress(progressRow("tt2", 100)).single()))
        assertFalse(hidden.isHidden(testLink.copy(profileId = "profile-one"), progress(progressRow("tt1", 100)).single()))

        val newer = progress(progressRow("tt1", 101))
        assertFalse(hidden.isHidden(testLink, newer.single()))
        hidden.forgetOlderThan(testLink, newer)
        assertFalse(HiddenHistory(files).isHidden(testLink, progress(progressRow("tt1", 100)).single()))
    }

    @Test
    fun marksAndTitlesOfTheAccountAreShown() {
        val marks = watchedToShow(
            phone = listOf(mark("tt1", 100).copy(poster = "made-up-poster"), mark("srv1:home:5", 100)),
            rows = historyRows(HistoryKind.WATCHED, "[${watchedRow("tt1", 200)},${watchedRow("tt9", 100, episode = 3)}]"),
        )
        assertEquals(listOf("srv1:home:5", "tt1", "tt9"), marks.map { it.id })
        assertEquals("made-up-poster", marks[1].poster)
        assertEquals(3, marks[2].episode)

        val own = LibraryItem("tt1", "movie", "Made up", savedAtEpochMs = 100, status = TrackingListStatus.COMPLETED)
        val titles = libraryToShow(
            phone = listOf(own, own.copy(id = "tt2")),
            rows = historyRows(HistoryKind.LIBRARY, "[${libraryRow("tt1", 200).dropLast(1)},\"genres\":null}]"),
        )
        assertEquals("tt1", titles.single().id)
        assertEquals(200L, titles.single().savedAtEpochMs)
        assertEquals(TrackingListStatus.COMPLETED, titles.single().status)
    }
}
