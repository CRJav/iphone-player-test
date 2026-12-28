package com.nuvio.app.features.tmdb

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TmdbTitleExtrasTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val answer = json.decodeFromString<TmdbTitleExtrasResponse>(
        """
        {
          "id": 1,
          "watch/providers": { "results": {
            "US": {
              "link": "ignored",
              "buy": [
                { "provider_id": 1, "provider_name": "Alpha", "display_priority": 0 },
                { "provider_id": 4, "provider_name": "Delta", "display_priority": 2 }
              ],
              "rent": [ { "provider_id": 1, "provider_name": "Alpha", "display_priority": 0 } ],
              "ads": [ { "provider_id": 3, "provider_name": "Gamma", "display_priority": 1 } ],
              "free": [ { "provider_id": 5, "provider_name": "Echo", "display_priority": 9 } ],
              "flatrate": [
                { "provider_id": 2, "provider_name": "Beta", "display_priority": 7, "logo_path": "/b.jpg" },
                { "provider_id": 3, "provider_name": "Gamma", "display_priority": 1 }
              ]
            },
            "DE": { "rent": [ { "provider_id": 6, "provider_name": "Foxtrot" } ] }
          } },
          "reviews": { "page": 1, "results": [
            { "id": "a", "author": "Ann", "content": "**Good**", "created_at": "2024-12-02T10:00:00.000Z",
              "author_details": { "username": "ann", "avatar_path": null, "rating": 8.0 } },
            { "id": "b", "author": "", "content": "Fine", "author_details": { "username": "bob", "rating": null } },
            { "id": "c", "author": "Cid", "content": " \r\n " },
            { "id": "d", "author": "Dee", "content": "Long", "author_details": { "rating": 7.5 } }
          ] }
        }
        """.trimIndent(),
    )

    @Test
    fun `a service has one tile under the first kind it offers`() {
        val providers = answer.toTitleExtras("en").providers

        assertEquals(
            listOf(
                "Gamma" to WatchProviderKind.STREAM,
                "Beta" to WatchProviderKind.STREAM,
                "Echo" to WatchProviderKind.FREE,
                "Alpha" to WatchProviderKind.RENT,
                "Delta" to WatchProviderKind.BUY,
            ),
            providers.map { it.name to it.kind },
        )
        assertTrue(providers.first { it.name == "Beta" }.logo.orEmpty().endsWith("/b.jpg"))
    }

    @Test
    fun `the region follows the language and no other list replaces it`() {
        val german = answer.toTitleExtras("de")
        val french = answer.toTitleExtras("fr")

        assertEquals("DE", german.region)
        assertEquals(listOf("Foxtrot"), german.providers.map { it.name })
        assertEquals("FR", french.region)
        assertTrue(french.providers.isEmpty())
        assertEquals("US", answer.toTitleExtras("en").region)
    }

    @Test
    fun `reviews without text are left out and a missing rating gives no score`() {
        val reviews = answer.toTitleExtras("en").reviews

        assertEquals(listOf("Ann", "bob", "Dee"), reviews.map { it.author })
        assertEquals(listOf("8/10", null, "7.5/10"), reviews.map { it.score })
        assertEquals("Good", reviews.first().text)
        assertEquals("2024-12-02", reviews.first().date)
        assertNull(reviews[1].date)
    }

    @Test
    fun `an answer without either part shows nothing`() {
        val extras = json.decodeFromString<TmdbTitleExtrasResponse>("{}").toTitleExtras("en")

        assertTrue(extras.providers.isEmpty())
        assertTrue(extras.reviews.isEmpty())
    }

    @Test
    fun `review markup becomes plain text`() {
        assertEquals(
            "Title\n\nA bold, slanted and linked line.\nNext & last, 2 * 3 * 4, snake_case_name",
            plainReviewText(
                "# Title\r\n\r\n\r\nA **bold**, _slanted_ and [linked](page) <em>line</em>.<br/>" +
                    "Next &amp; last, 2 * 3 * 4, snake_case_name\r\n",
            ),
        )
    }
}
