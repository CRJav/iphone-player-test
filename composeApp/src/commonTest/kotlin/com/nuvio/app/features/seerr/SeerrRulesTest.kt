package com.nuvio.app.features.seerr

import com.nuvio.app.features.seerr.SeerrAvailability.AVAILABLE
import com.nuvio.app.features.seerr.SeerrAvailability.BLOCKLISTED
import com.nuvio.app.features.seerr.SeerrAvailability.DELETED
import com.nuvio.app.features.seerr.SeerrAvailability.PARTIALLY_AVAILABLE
import com.nuvio.app.features.seerr.SeerrAvailability.PENDING
import com.nuvio.app.features.seerr.SeerrAvailability.PROCESSING
import com.nuvio.app.features.seerr.SeerrAvailability.UNKNOWN
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class SeerrRulesTest {
    private val download = SeerrDownload(42, null)

    private fun film(title: SeerrStatus) = assertIs<SeerrView.Single>(seerrView(title, isSeries = false)).button
    private fun sendsForFilm(title: SeerrStatus) = seerrMaySend(title, isSeries = false, rest = false)

    /** Seasons 1 to [count], where [seasons] says what Seerr knows of some of them. */
    private fun series(count: Int, vararg seasons: SeerrSeason, status: SeerrAvailability = PARTIALLY_AVAILABLE) =
        SeerrStatus(status = status, seasons = seasons.toList(), allSeasons = (1..count).toList())

    @Test
    fun filmThatSeerrNeverSawOrThatWasDeletedCanBeRequested() {
        listOf(SeerrStatus(), SeerrStatus(status = DELETED), SeerrStatus(status = DELETED, status4k = DELETED)).forEach {
            assertEquals(SeerrButton.Request(SeerrSend.Film), film(it))
            assertEquals(SeerrSend.Film, sendsForFilm(it))
        }
    }

    @Test
    fun filmThatIsThereOrOnItsWayIsNeverSent() {
        val shown = mapOf(
            SeerrStatus(status = AVAILABLE) to SeerrButton.InJellyfin,
            SeerrStatus(status = PARTIALLY_AVAILABLE) to SeerrButton.InJellyfin,
            SeerrStatus(status = PENDING) to SeerrButton.Waiting,
            SeerrStatus(status = PROCESSING) to SeerrButton.Waiting,
            SeerrStatus(status = PROCESSING, download = download) to SeerrButton.Downloading(download),
            SeerrStatus(openRequests = listOf(SeerrOpenRequest())) to SeerrButton.Waiting,
        )
        shown.forEach { (title, button) ->
            assertEquals(button, film(title))
            assertNull(sendsForFilm(title))
        }
    }

    @Test
    fun filmOnlyThereIn4kCountsAsThere() {
        listOf(UNKNOWN, PENDING, PROCESSING, DELETED).forEach { standard ->
            val title = SeerrStatus(status = standard, status4k = AVAILABLE)
            assertEquals(SeerrButton.InJellyfin, film(title))
            assertNull(sendsForFilm(title))
        }
    }

    @Test
    fun filmOnlyRequestedIn4kCountsAsRequested() {
        listOf(SeerrStatus(status4k = PENDING), SeerrStatus(status4k = PROCESSING)).forEach {
            assertEquals(SeerrButton.Waiting, film(it))
            assertNull(sendsForFilm(it))
        }
    }

    @Test
    fun blocklistedTitleHasNoButton() {
        listOf(true, false).forEach { isSeries ->
            assertEquals(SeerrView.Hidden, seerrView(SeerrStatus(status = BLOCKLISTED), isSeries))
            assertNull(seerrMaySend(SeerrStatus(status = BLOCKLISTED), isSeries, rest = false))
        }
    }

    @Test
    fun seriesWithNothingYetAsksForAllSeasons() {
        val title = SeerrStatus(allSeasons = listOf(1, 2, 3))
        assertEquals(SeerrView.Single(SeerrButton.Request(SeerrSend.AllSeasons)), seerrView(title, isSeries = true))
        assertEquals(SeerrSend.AllSeasons, seerrMaySend(title, isSeries = true, rest = false))
    }

    @Test
    fun partialSeriesAsksForTheMissingSeasonsOnly() {
        val title = series(5, SeerrSeason(0, AVAILABLE), SeerrSeason(1, AVAILABLE), SeerrSeason(3, PARTIALLY_AVAILABLE), SeerrSeason(4, PROCESSING))
        val rest = SeerrSend.Seasons(listOf(2, 5))
        assertEquals(SeerrView.Partial(listOf(1, 3), SeerrButton.Request(rest)), seerrView(title, isSeries = true))
        assertEquals(rest, seerrMaySend(title, isSeries = true, rest = true))
        // "Request" was pressed, but by now some of it is there: nothing is sent.
        assertNull(seerrMaySend(title, isSeries = true, rest = false))
    }

    @Test
    fun seasonOnlyThereIn4kIsNotMissing() {
        val title = series(3, SeerrSeason(1, AVAILABLE), SeerrSeason(2, PROCESSING, status4k = AVAILABLE))
        assertEquals(
            SeerrView.Partial(listOf(1, 2), SeerrButton.Request(SeerrSend.Seasons(listOf(3)))),
            seerrView(title, isSeries = true),
        )
    }

    @Test
    fun seasonOnlyRequestedIn4kIsNotMissing() {
        val byStatus = series(3, SeerrSeason(1, AVAILABLE), SeerrSeason(2, UNKNOWN, status4k = PENDING))
        val byRequest = series(3, SeerrSeason(1, AVAILABLE)).copy(openRequests = listOf(SeerrOpenRequest(setOf(2))))
        listOf(byStatus, byRequest).forEach {
            assertEquals(SeerrSend.Seasons(listOf(3)), seerrMaySend(it, isSeries = true, rest = true))
        }
    }

    @Test
    fun restThatIsAlreadyRequestedShowsItsState() {
        val waiting = series(2, SeerrSeason(1, AVAILABLE), SeerrSeason(2, PENDING))
        assertEquals(SeerrView.Partial(listOf(1), SeerrButton.Waiting), seerrView(waiting, isSeries = true))
        val loading = waiting.copy(download = download)
        assertEquals(SeerrView.Partial(listOf(1), SeerrButton.Downloading(download)), seerrView(loading, isSeries = true))
        val complete = series(2, SeerrSeason(1, AVAILABLE), SeerrSeason(2, PARTIALLY_AVAILABLE))
        assertEquals(SeerrView.Partial(listOf(1, 2), null), seerrView(complete, isSeries = true))
        listOf(waiting, loading, complete).forEach { assertNull(seerrMaySend(it, isSeries = true, rest = true)) }
    }

    @Test
    fun nothingIsMissingWhenItIsUnclearWhatIsBeingProcessed() {
        val processing = series(3, SeerrSeason(1, AVAILABLE), status = PROCESSING)
        assertEquals(emptyList(), processing.missingSeasons())
        val unnamed = series(3, SeerrSeason(1, AVAILABLE)).copy(openRequests = listOf(SeerrOpenRequest()))
        assertEquals(emptyList(), unnamed.missingSeasons())
    }

    @Test
    fun whatWasSentReadsAsRequested() {
        assertEquals(SeerrButton.Waiting, film(SeerrStatus().afterSending(SeerrSend.Film)))
        val all = SeerrStatus(allSeasons = listOf(1, 2)).afterSending(SeerrSend.AllSeasons)
        assertEquals(SeerrView.Single(SeerrButton.Waiting), seerrView(all, isSeries = true))
        val rest = series(3, SeerrSeason(1, AVAILABLE)).afterSending(SeerrSend.Seasons(listOf(2, 3)))
        assertEquals(SeerrView.Partial(listOf(1), SeerrButton.Waiting), seerrView(rest, isSeries = true))
    }

    @Test
    fun namesSeasonsWithTheirGaps() {
        assertEquals("1", seerrSeasonNumbers(listOf(1)))
        assertEquals("1–2", seerrSeasonNumbers(listOf(2, 1)))
        assertEquals("1, 3", seerrSeasonNumbers(listOf(1, 3)))
        assertEquals("1–3, 5", seerrSeasonNumbers(listOf(1, 2, 3, 5)))
    }

    @Test
    fun keepsAnAnswerForTenMinutes() {
        assertTrue(seerrAnswerIsFresh(askedAtMs = 1_000, nowMs = 1_000 + 599_999))
        assertFalse(seerrAnswerIsFresh(askedAtMs = 1_000, nowMs = 1_000 + 600_000))
        assertFalse(seerrAnswerIsFresh(askedAtMs = 1_000, nowMs = 0))
    }

    @Test
    fun pollsOnlyWhileDownloading() {
        assertTrue(seerrMayPoll(SeerrStatus(status = PROCESSING, download = download), isSeries = false))
        assertTrue(seerrMayPoll(SeerrStatus(status4k = PROCESSING, download = download), isSeries = false))
        assertTrue(seerrMayPoll(series(2, SeerrSeason(1, AVAILABLE)).copy(download = download), isSeries = true))
        assertFalse(seerrMayPoll(SeerrStatus(status = PROCESSING), isSeries = false))
        assertFalse(seerrMayPoll(SeerrStatus(status = AVAILABLE, download = download), isSeries = false))
        assertEquals(listOf(20_000L, 20_000L, 60_000L), listOf(0, 2, 3).map(::seerrPollDelayMs))
    }

    @Test
    fun countsTheMinutesLeft() {
        val now = Instant.parse("2026-01-01T12:00:00Z").toEpochMilliseconds()
        fun left(iso: String?) = SeerrDownload(1, iso).minutesLeft(now)
        assertEquals(6, left("2026-01-01T12:05:01Z"))
        assertEquals(0, left("2026-01-01T12:00:59.000Z"))
        assertNull(left("2026-01-01T11:59:00Z"))
        assertNull(left("soon"))
        assertNull(left(null))
    }

    @Test
    fun normalizesAddresses() {
        assertEquals("https://seerr.example", normalizeSeerrAddress(" seerr.example/ "))
        assertEquals("http://seerr.example:5055", normalizeSeerrAddress("HTTP://seerr.example:5055/"))
        assertEquals("https://media.example/seerr", normalizeSeerrAddress("https://media.example/seerr/?a=b"))
        val withLogin = "https://" + "name:word" + "@" + "seerr.example"
        listOf("", "   ", "ftp://seerr.example", "https://", "see rr.example", withLogin).forEach {
            assertNull(normalizeSeerrAddress(it), it)
        }
    }

    @Test
    fun findsTheSessionCookie() {
        val own = "connect.sid=s%3Aabc.def; Path=/; Expires=Thu, 01 Jan 2099 00:00:00 GMT; HttpOnly"
        assertEquals("connect.sid=s%3Aabc.def", seerrSessionCookie(listOf("other=1; Path=/", own)))
        assertEquals("connect.sid=s%3Aabc.def", seerrSessionCookie(listOf("other=1; Path=/, $own")))
        assertNull(seerrSessionCookie(listOf("my-connect.sid=x", "other=1")))
        assertNull(seerrSessionCookie(emptyList()))
    }
}
