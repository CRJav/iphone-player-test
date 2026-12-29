package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType.MOVIE
import com.nuvio.app.features.collection.TmdbCollectionMediaType.TV
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A small invented table of the shape Netflix's page has. */
internal fun netflixTable(titles: List<String>, ranks: List<Int> = titles.indices.map { it + 1 }): String =
    titles.zip(ranks).joinToString("", "<html><table class=\"x1\"><tbody>", "</tbody></table></html>") { (title, rank) ->
        "<tr><td class=\"title\" data-uia=\"top10-table-row-title\"><span class=\"rank\">" +
            rank.toString().padStart(2, '0') + "</span><img class=\"x2\" src=\"/a.jpg\" alt=\"\"/><button>$title</button></td>" +
            "<td data-uia=\"top10-table-row-weeks\">4</td></tr>"
    }

class NetflixTopTenTest {
    private val five = listOf("Ann&#x27;s &amp; Bob&#39;s", "TWO", "Three &eacute;", "Four", "Five")

    @Test
    fun ranksAndNamesAreRead() {
        val list = assertNotNull(parseNetflixTopTen(netflixTable(five), MOVIE))
        assertEquals(listOf(1, 2, 3, 4, 5), list.map { it.rank })
        assertEquals(listOf("Ann's & Bob's", "TWO", "Three é", "Four", "Five"), list.map { it.name })
    }

    @Test
    fun aShowLosesItsSeasonAndAFilmKeepsItsName() {
        val names = listOf("One: Season 12", "Two: Limited Series", "Three: Part: Season 1", "Raw: 2026 - May 1, 2026", "Five")
        val shows = assertNotNull(parseNetflixTopTen(netflixTable(names), TV))
        assertEquals(listOf("One", "Two", "Three: Part", "Raw: 2026 - May 1, 2026", "Five"), shows.map { it.name })
        assertEquals(listOf(12, null, 1, null, null), shows.map { it.season })
        assertEquals(names, parseNetflixTopTen(netflixTable(names), MOVIE)?.map { it.name })
    }

    @Test
    fun anUnreadableOrIncompleteListGivesNothing() {
        assertNull(parseNetflixTopTen("", MOVIE))
        assertNull(parseNetflixTopTen("<html>Please update your browser</html>", MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(five.take(4)), MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(List(11) { "T$it" }), MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(five, listOf(1, 2, 3, 5, 6)), MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(five, listOf(1, 2, 2, 3, 4)), MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(five.dropLast(1) + ""), MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(five).replace("<button>", "<b>"), MOVIE))
        assertNull(parseNetflixTopTen(netflixTable(five).substringBeforeLast("</button>"), MOVIE))
    }

    @Test
    fun entitiesAreDecodedOnce() {
        assertEquals("&lt; \uD83C\uDF84 – &unknown; &#0;", decodeHtmlEntities("&amp;lt; &#x1F384; &ndash; &unknown; &#0;"))
    }

    @Test
    fun onlyTheSameNameMatches() {
        assertTrue(isSameName("DON’T  LOOK – UP", "Don't Look - Up"))
        assertTrue(isSameName("La Casa", "Money House", originalName = "La casa"))
        assertFalse(isSameName("The Grinch", "Dr. Seuss' The Grinch"))
        assertFalse(isSameName("", ""))
    }

    @Test
    fun aKeptListLastsOneDayAndOneLanguage() {
        val item = KeptNetflixTitle(rank = 3, season = 2, id = "tmdb:7", type = "series", name = "Seven")
        val kept = KeptNetflixTopTen(readAt = 1_000L, language = "en", titles = listOf(item))
        assertEquals(item, kept.itemsAt(1_000L, "en")?.single()?.toKeptNetflixTitle())
        assertNotNull(kept.itemsAt(1_000L + NETFLIX_TOP_TEN_AGE_MS - 1, "en"))
        assertNull(kept.itemsAt(1_000L + NETFLIX_TOP_TEN_AGE_MS, "en"))
        assertNull(kept.itemsAt(999L, "en"))
        assertNull(kept.itemsAt(1_000L, "de"))
    }
}
