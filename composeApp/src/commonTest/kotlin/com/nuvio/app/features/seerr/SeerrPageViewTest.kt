package com.nuvio.app.features.seerr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeerrPageViewTest {
    private val request = SeerrPageButton.Title(SeerrButton.Request(SeerrSend.Film))
    private val known = SeerrTitleState(title = SeerrStatus())

    private fun view(
        state: SeerrTitleState?,
        signedIn: Boolean = true,
        wasSignedIn: Boolean = true,
        isSeries: Boolean = false,
        isJellyfinSeries: Boolean = false,
    ) = seerrPageView(signedIn, wasSignedIn, state, isSeries, isJellyfinSeries)

    @Test
    fun signedOutShowsNothing() {
        assertEquals(SeerrPageView.Hidden, view(known, signedIn = false, wasSignedIn = false))
        assertEquals(SeerrPageView.Hidden, view(known, signedIn = false))
        assertEquals(SeerrPageView.Hidden, view(null, signedIn = false))
    }

    @Test
    fun aRefusedSessionIsNamedOnlyOnThePageWhereItHappened() {
        val refused = SeerrTitleState(signedOut = true)
        assertEquals(SeerrPageView.SignInAgain, view(refused, signedIn = false))
        // The same title, opened again before the next sign-in.
        assertEquals(SeerrPageView.Hidden, view(refused, signedIn = false, wasSignedIn = false))
        // Another page that was open at the time.
        assertEquals(SeerrPageView.Hidden, view(null, signedIn = false))
    }

    @Test
    fun checkingNeverOffersARequest() {
        val checking = SeerrPageView.Shown(button = SeerrPageButton.Checking)
        assertEquals(checking, view(null))
        assertEquals(checking, view(SeerrTitleState(checking = true)))
        assertEquals(checking, view(known.copy(checking = true)))
    }

    @Test
    fun unreachableOffersOnlyAnotherTry() {
        assertEquals(
            SeerrPageView.Shown(button = SeerrPageButton.Unreachable),
            view(SeerrTitleState(unreachable = true)),
        )
    }

    @Test
    fun aRefusedRequestKeepsItsButton() {
        assertEquals(SeerrPageView.Shown(button = request, refused = true), view(known.copy(refused = true)))
    }

    @Test
    fun aBlocklistedTitleShowsNothing() {
        assertEquals(
            SeerrPageView.Hidden,
            view(SeerrTitleState(title = SeerrStatus(status = SeerrAvailability.BLOCKLISTED))),
        )
    }

    @Test
    fun aSeriesInPartKeepsItsSeasonsWhileChecking() {
        val state = SeerrTitleState(
            title = SeerrStatus(
                status = SeerrAvailability.PARTIALLY_AVAILABLE,
                seasons = listOf(SeerrSeason(1, SeerrAvailability.AVAILABLE)),
                allSeasons = listOf(1, 2),
            ),
        )
        val rest = SeerrPageButton.Title(SeerrButton.Request(SeerrSend.Seasons(listOf(2))))
        assertEquals(SeerrPageView.Shown(listOf(1), rest, isRest = true), view(state, isSeries = true))
        assertEquals(
            SeerrPageView.Shown(listOf(1), SeerrPageButton.Checking, isRest = true),
            view(state.copy(checking = true), isSeries = true),
        )
    }

    @Test
    fun aSeriesOpenedFromJellyfinHasNoButtonThatLeadsToItself() {
        fun onItsPage(title: SeerrStatus) =
            view(SeerrTitleState(title = title), isSeries = true, isJellyfinSeries = true)
        assertEquals(SeerrPageView.Hidden, onItsPage(SeerrStatus(status = SeerrAvailability.AVAILABLE)))
        val inPart = SeerrStatus(
            status = SeerrAvailability.PARTIALLY_AVAILABLE,
            seasons = listOf(SeerrSeason(1, SeerrAvailability.AVAILABLE)),
            allSeasons = listOf(1, 2),
        )
        val rest = SeerrPageButton.Title(SeerrButton.Request(SeerrSend.Seasons(listOf(2))))
        assertEquals(SeerrPageView.Shown(button = rest, isRest = true), onItsPage(inPart))
        assertEquals(SeerrPageView.Hidden, onItsPage(inPart.copy(allSeasons = listOf(1))))
    }

    @Test
    fun readsOnlyMarkedIds() {
        assertEquals(603, seerrTmdbId("tmdb:603"))
        assertEquals(603, seerrTmdbId("tmdb:movie:603"))
        assertEquals(1399, seerrTmdbId("tmdb:1399:1:2"))
        listOf("603", "tmdb:", "tmdb:0", "tvdb:603", "tt0133093", "").forEach { assertNull(seerrTmdbId(it)) }
        assertEquals("tt0133093", seerrImdbId("tt0133093:1:2"))
        listOf(null, "", "603", "ttx", "tmdb:603").forEach { assertNull(seerrImdbId(it)) }
    }
}
