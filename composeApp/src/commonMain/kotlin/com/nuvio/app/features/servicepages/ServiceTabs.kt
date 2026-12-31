package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType

/** The tabs that show the page's rows. My list isn't one of them: it is the row of kind [ServiceRowKind.MY_LIST]. */
internal enum class ServiceTab(val mediaType: TmdbCollectionMediaType?) {
    HOME(null),
    SHOWS(TmdbCollectionMediaType.TV),
    MOVIES(TmdbCollectionMediaType.MOVIE),
}

/** The only type this row can hold; null when it can hold both, or when that shows only once it has loaded. */
internal val ServiceRow.onlyMediaType: TmdbCollectionMediaType?
    get() = when (kind) {
        ServiceRowKind.TOP_FILMS -> TmdbCollectionMediaType.MOVIE
        ServiceRowKind.TOP_SHOWS, ServiceRowKind.OWN_SERIES -> TmdbCollectionMediaType.TV
        ServiceRowKind.GENRE -> genre?.mediaType
        ServiceRowKind.CONTINUE_WATCHING,
        ServiceRowKind.POPULAR,
        ServiceRowKind.NEW_RELEASES,
        ServiceRowKind.BECAUSE_YOU_WATCHED,
        ServiceRowKind.MY_LIST -> null
    }

/**
 * The rows of [tab] with only its titles, in the page's order. The screen requests these and no others: a row that can
 * hold only the other type isn't among them. A row that loaded and has nothing for this tab is
 * [ServiceRowState.Hidden], like an empty one, so that the screen closes both in the same way.
 */
internal fun ServicePageState.rowsOf(tab: ServiceTab): List<ServicePageRow> {
    val rows = rows.filter { it.row.kind != ServiceRowKind.MY_LIST }
    val mediaType = tab.mediaType ?: return rows
    return rows.filter { it.row.onlyMediaType == null || it.row.onlyMediaType == mediaType }.map { row ->
        val ready = row.state as? ServiceRowState.Ready ?: return@map row
        val items = ready.items.filter { historyMediaType(it.title.type) == mediaType }
        // Only a Top 10 has open places, and it is all of one type.
        val isEmpty = items.isEmpty() && ready.openPlaces.isEmpty()
        row.copy(state = if (isEmpty) ServiceRowState.Hidden else ready.copy(items = items))
    }
}
