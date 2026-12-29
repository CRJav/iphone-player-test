package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionSourceType
import com.nuvio.app.isIphone

/**
 * The eight services with a page of their own. [providerIds] are TMDB's watch providers for the US, checked against
 * TMDB on 2026-12-29; every request of a page uses this one set. [seriesNetworkId] is the TMDB network of the service's
 * own series. A wrong network could only shorten that row, because the row asks for the providers as well.
 *
 * Peacock's and Paramount+'s networks come from TMDB's daily network export of 2026-12-29. That 4330 is the US
 * Paramount+ is likely, not proven.
 */
internal enum class StreamingService(
    val title: String,
    val providerIds: List<Int>,
    val seriesNetworkId: Int,
) {
    NETFLIX("Netflix", listOf(8), 213),
    PRIME_VIDEO("Prime Video", listOf(9), 1024),
    HULU("Hulu", listOf(15), 453),
    DISNEY_PLUS("Disney+", listOf(337), 2739),
    APPLE_TV("Apple TV", listOf(350), 2552),
    HBO_MAX("HBO Max", listOf(1899), 49),
    PEACOCK("Peacock", listOf(386, 387), 3353),
    PARAMOUNT_PLUS("Paramount+", listOf(2303, 2616), 4330),
}

/**
 * The service whose page a tap on [folder] opens; null keeps the folder's present page. Without a TMDB key the page
 * would have nothing to show.
 */
internal fun servicePageFor(
    collection: Collection?,
    folder: CollectionFolder,
    enabled: Boolean,
    hasTmdbKey: Boolean,
    iphone: Boolean = isIphone,
): StreamingService? =
    if (iphone && enabled && hasTmdbKey) streamingServiceOf(collection, folder) else null

/**
 * The service [folder] stands for, or null when that isn't certain. A folder with a service's exact name counts in any
 * collection, as long as its sources name no other service. Under another name it counts by its sources alone, and
 * only in the "Streaming Services" collection: elsewhere a folder like "Crime on Hulu" is the user's own list.
 */
internal fun streamingServiceOf(collection: Collection?, folder: CollectionFolder): StreamingService? {
    val inServicesCollection = collection?.title?.trim().equals(SERVICES_COLLECTION, ignoreCase = true)
    val title = folder.title.trim().lowercase().replace(SPACES, " ")
    val titled = SERVICE_TITLES[title]
    val named = servicesNamedBy(folder.resolvedSources) ?: return null
    return when {
        named.size > 1 -> null
        titled == null -> named.singleOrNull()?.takeIf { inServicesCollection }
        named.isEmpty() -> titled.takeIf { title != AMBIGUOUS_TITLE || inServicesCollection }
        else -> titled.takeIf { it in named }
    }
}

/** The services whose ids are in [sources]; null when there is an id or a region these pages don't know. */
private fun servicesNamedBy(sources: List<CollectionSource>): Set<StreamingService>? {
    val services = mutableSetOf<StreamingService>()
    for (source in sources) {
        if (source.isTmdb) {
            if (!source.usesWatchProviders) continue
            val filters = source.filters ?: continue
            val region = filters.watchRegion?.trim().orEmpty()
            if (region.isNotEmpty() && !region.equals(SERVICE_REGION, ignoreCase = true)) return null
            val ids = filters.withWatchProviders?.takeIf { it.isNotBlank() } ?: continue
            ids.split('|', ',').forEach { id -> services += serviceWithId(id.trim().toIntOrNull()) ?: return null }
        } else {
            val catalogId = source.addonCatalogSource()?.catalogId ?: continue
            val id = AIO_STREAMING_CATALOG_ID.matchEntire(catalogId.trim())?.groupValues?.get(2) ?: continue
            services += serviceWithId(id.toIntOrNull()) ?: return null
        }
    }
    return services
}

/** Lists, persons and film series don't filter by service, whatever their filters say. */
private val CollectionSource.usesWatchProviders: Boolean
    get() = when (tmdbSourceType?.uppercase()) {
        TmdbCollectionSourceType.LIST.name,
        TmdbCollectionSourceType.COLLECTION.name,
        TmdbCollectionSourceType.PERSON.name,
        TmdbCollectionSourceType.DIRECTOR.name -> false
        else -> true
    }

private fun serviceWithId(id: Int?): StreamingService? {
    if (id == null) return null
    return StreamingService.entries.firstOrNull { id in it.providerIds } ?: OTHER_IDS[id]
}

internal const val SERVICE_REGION = "US"
private const val SERVICES_COLLECTION = "Streaming Services"
private val SPACES = Regex("\\s+")

/** The plans with advertising have ids of their own. They help to recognize a folder and are never asked for. */
private val OTHER_IDS = mapOf(
    1796 to StreamingService.NETFLIX,
    2100 to StreamingService.PRIME_VIDEO,
)

/**
 * AIOMetadata's streaming catalogs: `tmdb.discover.<movie|series>.streaming_<service>_<TMDB provider id>_<index>`,
 * with or without a suffix after a dot.
 */
private val AIO_STREAMING_CATALOG_ID =
    Regex("""^tmdb\.discover\.(?:movie|series|tv)\.streaming_([a-z0-9]+(?:_[a-z0-9]+)*?)_(\d+)_(\d+)(?:\..*)?$""")

/** Also an ordinary word, so without ids it needs the services collection around it. */
private const val AMBIGUOUS_TITLE = "max"

private val SERVICE_TITLES = mapOf(
    "netflix" to StreamingService.NETFLIX,
    "disney+" to StreamingService.DISNEY_PLUS,
    "disney plus" to StreamingService.DISNEY_PLUS,
    "apple tv+" to StreamingService.APPLE_TV,
    "apple tv" to StreamingService.APPLE_TV,
    "apple tv plus" to StreamingService.APPLE_TV,
    "prime video" to StreamingService.PRIME_VIDEO,
    "amazon prime video" to StreamingService.PRIME_VIDEO,
    "amazon prime" to StreamingService.PRIME_VIDEO,
    AMBIGUOUS_TITLE to StreamingService.HBO_MAX,
    "hbo max" to StreamingService.HBO_MAX,
    "hulu" to StreamingService.HULU,
    "peacock" to StreamingService.PEACOCK,
    "peacock tv" to StreamingService.PEACOCK,
    "paramount+" to StreamingService.PARAMOUNT_PLUS,
    "paramount plus" to StreamingService.PARAMOUNT_PLUS,
)
