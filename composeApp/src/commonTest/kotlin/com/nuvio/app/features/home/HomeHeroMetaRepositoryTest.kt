package com.nuvio.app.features.home

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaExternalRating
import com.nuvio.app.features.details.MetaTrailer
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeHeroMetaRepositoryTest {

    private val preview = MetaPreview(
        id = "tt1",
        type = "series",
        name = "Show",
        imdbRating = "7.1",
        genres = listOf("Drama"),
        runtime = "52 min",
        status = "Continuing",
    )

    @Test
    fun `full meta fills hero fields over catalog values`() {
        val merged = preview.withHeroMeta(
            HomeHeroMeta(
                details = MetaDetails(
                    id = "tt1",
                    type = "series",
                    name = "Show",
                    imdbRating = "8.4",
                    genres = listOf("Crime"),
                    runtime = "58 min",
                    status = "Ended",
                    ageRating = "TV-MA",
                    language = "en",
                ),
            ),
        )

        assertEquals("8.4", merged.imdbRating)
        assertEquals(listOf("Crime"), merged.genres)
        assertEquals("58 min", merged.runtime)
        assertEquals("Ended", merged.status)
        assertEquals("TV-MA", merged.ageRating)
        assertEquals("en", merged.language)
    }

    @Test
    fun `catalog values stay when full meta has gaps`() {
        val merged = preview.withHeroMeta(
            HomeHeroMeta(
                details = MetaDetails(
                    id = "tt1",
                    type = "series",
                    name = "Show",
                    imdbRating = " ",
                    runtime = "",
                ),
            ),
        )

        assertEquals("7.1", merged.imdbRating)
        assertEquals(listOf("Drama"), merged.genres)
        assertEquals("52 min", merged.runtime)
        assertEquals("Continuing", merged.status)
        assertEquals(null, merged.ageRating)
    }

    @Test
    fun `ratings attach without full meta`() {
        val ratings = listOf(MetaExternalRating(source = "imdb", value = 8.4))

        val merged = preview.withHeroMeta(HomeHeroMeta(ratings = ratings))

        assertEquals(ratings, merged.externalRatings)
        assertEquals("7.1", merged.imdbRating)
        assertEquals("52 min", merged.runtime)
    }

    @Test
    fun `the top film offers all its trailers and a name to search for`() {
        fun trailer(key: String, type: String) = MetaTrailer(id = key, key = key, name = key, site = "YouTube", type = type)
        fun film(id: String, trailers: List<MetaTrailer> = emptyList()) =
            HomeHeroMeta(details = MetaDetails(id = id, type = "movie", name = "Film", releaseInfo = "2026", trailers = trailers))
        val metas = mapOf(
            "both" to film("tt1", listOf(trailer("clip", "Clip"), trailer("main", "Trailer"))),
            "only a name" to film("tt2"),
            "own library" to film("library:3"),
            "still loading" to HomeHeroMeta(),
        )

        val offered = heroTrailers(metas, mayUseYouTube = true)

        assertEquals(setOf("both", "only a name"), offered.keys)
        assertEquals(listOf("main", "clip"), offered["both"]?.trailers?.map { it.key })
        assertEquals("Film", offered["both"]?.title?.name)
        assertEquals(2026, offered["only a name"]?.title?.year)
        assertEquals(emptyMap(), heroTrailers(metas, mayUseYouTube = false))
    }
}
