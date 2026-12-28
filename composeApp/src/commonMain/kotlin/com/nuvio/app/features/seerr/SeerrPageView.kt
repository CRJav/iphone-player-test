package com.nuvio.app.features.seerr

/** What stands where the request button is, on the page of one title. */
internal sealed interface SeerrPageView {
    data object Hidden : SeerrPageView

    /** Seerr refused the session on this very page. */
    data object SignInAgain : SeerrPageView

    /** [seasons] have their own Jellyfin button; it is empty for a film, and for a series that is there as a whole or not at all. */
    data class Shown(
        val seasons: List<Int> = emptyList(),
        val button: SeerrPageButton?,
        val refused: Boolean = false,
        /** [button] is about the missing seasons of a series that is there in part. */
        val isRest: Boolean = false,
    ) : SeerrPageView
}

internal sealed interface SeerrPageButton {
    data object Checking : SeerrPageButton
    data object Unreachable : SeerrPageButton
    data class Title(val button: SeerrButton) : SeerrPageButton
}

/**
 * [signedIn]: there is a session now. [wasSignedIn]: there was one while this page was open, so a page opened after
 * the session was refused shows nothing, the same as when signed out. [isJellyfinSeries]: this page already is the
 * series in Jellyfin, so there is no button that would lead to it.
 */
internal fun seerrPageView(
    signedIn: Boolean,
    wasSignedIn: Boolean,
    state: SeerrTitleState?,
    isSeries: Boolean,
    isJellyfinSeries: Boolean = false,
): SeerrPageView {
    if (!signedIn) {
        return if (wasSignedIn && state?.signedOut == true) SeerrPageView.SignInAgain else SeerrPageView.Hidden
    }
    // Not asked yet: the question goes out in the same moment.
    if (state == null || state.checking && state.title == null) return SeerrPageView.Shown(button = SeerrPageButton.Checking)
    val title = state.title ?: return SeerrPageView.Shown(button = SeerrPageButton.Unreachable)
    fun shown(button: SeerrButton?): SeerrPageButton? =
        if (state.checking) SeerrPageButton.Checking else button?.let(SeerrPageButton::Title)
    return when (val view = seerrView(title, isSeries)) {
        SeerrView.Hidden -> SeerrPageView.Hidden
        is SeerrView.Single ->
            if (isJellyfinSeries && view.button == SeerrButton.InJellyfin) {
                SeerrPageView.Hidden
            } else {
                SeerrPageView.Shown(button = shown(view.button), refused = state.refused)
            }
        is SeerrView.Partial ->
            if (isJellyfinSeries && view.rest == null) {
                SeerrPageView.Hidden
            } else {
                SeerrPageView.Shown(
                    seasons = if (isJellyfinSeries) emptyList() else view.seasons,
                    button = shown(view.rest),
                    refused = state.refused,
                    isRest = true,
                )
            }
    }
}

/** The TMDB id written in a page's id: "tmdb:603" or "tmdb:movie:603". A bare number can be anyone's id, so it is none. */
internal fun seerrTmdbId(pageId: String): Int? {
    val parts = pageId.trim().split(':')
    if (!parts.first().equals("tmdb", ignoreCase = true)) return null
    val number = parts.drop(1).firstOrNull { it.lowercase() !in TMDB_KINDS } ?: return null
    return number.toIntOrNull()?.takeIf { it > 0 }
}

/** The IMDb id at the start of a page's id: "tt0133093", "tt0133093:1:2". */
internal fun seerrImdbId(pageId: String?): String? = pageId?.trim()?.substringBefore(':')?.takeIf(IMDB_ID::matches)

private val TMDB_KINDS = setOf("movie", "tv", "series")
private val IMDB_ID = Regex("tt\\d+")
