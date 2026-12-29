package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Composable
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.service_genre_action_films
import nuvio.composeapp.generated.resources.service_genre_comedy_films
import nuvio.composeapp.generated.resources.service_genre_comedy_shows
import nuvio.composeapp.generated.resources.service_genre_crime_shows
import nuvio.composeapp.generated.resources.service_genre_drama_shows
import nuvio.composeapp.generated.resources.service_genre_family_films
import nuvio.composeapp.generated.resources.service_genre_sci_fi_shows
import nuvio.composeapp.generated.resources.service_genre_thriller_films
import nuvio.composeapp.generated.resources.service_row_because
import nuvio.composeapp.generated.resources.service_row_continue_watching
import nuvio.composeapp.generated.resources.service_row_keep_watching
import nuvio.composeapp.generated.resources.service_row_my_list
import nuvio.composeapp.generated.resources.service_row_new
import nuvio.composeapp.generated.resources.service_row_own_series
import nuvio.composeapp.generated.resources.service_row_next_watch
import nuvio.composeapp.generated.resources.service_row_popular
import nuvio.composeapp.generated.resources.service_row_top10_films
import nuvio.composeapp.generated.resources.service_row_top10_shows
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The row's title on [service]'s page. A "because you watched" row has none until it is ready. */
@Composable
internal fun ServicePageRow.title(service: StreamingService): String = when (row.kind) {
    ServiceRowKind.CONTINUE_WATCHING -> stringResource(
        if (service == StreamingService.PARAMOUNT_PLUS) {
            Res.string.service_row_keep_watching
        } else {
            Res.string.service_row_continue_watching
        },
    )
    ServiceRowKind.TOP_FILMS -> stringResource(Res.string.service_row_top10_films, service.title)
    ServiceRowKind.TOP_SHOWS -> stringResource(Res.string.service_row_top10_shows, service.title)
    // TMDB's order. Netflix says itself what is popular there, in its Top 10, so nothing else on its page may claim to.
    ServiceRowKind.POPULAR -> if (service == StreamingService.NETFLIX) {
        stringResource(Res.string.service_row_next_watch)
    } else {
        stringResource(Res.string.service_row_popular, service.title)
    }
    ServiceRowKind.NEW_RELEASES -> stringResource(Res.string.service_row_new, service.title)
    ServiceRowKind.OWN_SERIES -> stringResource(Res.string.service_row_own_series, service.title)
    ServiceRowKind.GENRE -> row.genre?.let { stringResource(it.titleRes) }.orEmpty()
    ServiceRowKind.BECAUSE_YOU_WATCHED -> (state as? ServiceRowState.Ready)?.seedTitle
        ?.let { stringResource(Res.string.service_row_because, it) }
        .orEmpty()
    ServiceRowKind.MY_LIST -> stringResource(Res.string.service_row_my_list)
}

private val ServiceGenre.titleRes: StringResource
    get() = when (this) {
        ServiceGenre.ACTION_FILMS -> Res.string.service_genre_action_films
        ServiceGenre.COMEDY_FILMS -> Res.string.service_genre_comedy_films
        ServiceGenre.THRILLER_FILMS -> Res.string.service_genre_thriller_films
        ServiceGenre.FAMILY_FILMS -> Res.string.service_genre_family_films
        ServiceGenre.DRAMA_SHOWS -> Res.string.service_genre_drama_shows
        ServiceGenre.COMEDY_SHOWS -> Res.string.service_genre_comedy_shows
        ServiceGenre.CRIME_SHOWS -> Res.string.service_genre_crime_shows
        ServiceGenre.SCI_FI_SHOWS -> Res.string.service_genre_sci_fi_shows
    }
