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

/** From https://www.netflix.com/tudum/top10/united-states on 2026-12-29: the head and the first five rows, broken into lines and closed. */
private val REAL_TABLE = """
    <table class="default-ltr-iqcdef-cache-5s8ytd"><thead><tr class="default-ltr-iqcdef-cache-1uvxecd ehtxqvx1"><th scope="col" data-uia="top10-table-header-title">Ranking</th><th scope="col" class="weeks" data-mobile-text="Weeks" data-text="Weeks In Top 10" data-uia="top10-table-header-weeks"></th></tr></thead><tbody class="default-ltr-iqcdef-cache-11cg41h ehtxqvx0">
    <tr><td class="title" data-uia="top10-table-row-title"><span class="rank">01</span><img class="desktop-only" src="https://dnm.nflximg.net/api/v6/0Eb3NfBIvubYFEExIfxGad4Rm2s/AAAABQJUjKdYuUHu_7ikwSflnrzYv5iA6ge8OfZHn_6HAcevAthK6PInCG2qa2JI2crAZqd72oesdJvyixM3TD3NjgTz79tsn4kukag.jpg?r=19c" alt="" aria-hidden="true"/><button>Dr. Seuss&#x27; The Grinch</button></td><td data-uia="top10-table-row-weeks">4</td></tr>
    <tr><td class="title" data-uia="top10-table-row-title"><span class="rank">02</span><img class="desktop-only" src="https://dnm.nflximg.net/api/v6/0Eb3NfBIvubYFEExIfxGad4Rm2s/AAAABTP07kCmtPPANKFeaCrGFk8fBqLr2FmeKFDkub1u78m2OZOBIWkAlr4fw_M-IPCMgo_F64OjCkfBam201m_cXszI9FRVNxQUP4E.jpg?r=6d8" alt="" aria-hidden="true"/><button>THE FURTHER MIS-ADVENTURES OF CLIFF BOOTH</button></td><td data-uia="top10-table-row-weeks">1</td></tr>
    <tr><td class="title" data-uia="top10-table-row-title"><span class="rank">03</span><img class="desktop-only" src="https://dnm.nflximg.net/api/v6/0Eb3NfBIvubYFEExIfxGad4Rm2s/AAAABeMTd3XjtpbnVUDFFB5piaPUfL_jigJhKnURAfXocRwU_KtpleOtO-xqvR_vnl7-MECiOLQhBOsscsjMGMZnVsw2h6JK7BJNHBY.jpg?r=1db" alt="" aria-hidden="true"/><button>Give Me Some Sugah</button></td><td data-uia="top10-table-row-weeks">2</td></tr>
    <tr><td class="title" data-uia="top10-table-row-title"><span class="rank">04</span><img class="desktop-only" src="https://dnm.nflximg.net/api/v6/0Eb3NfBIvubYFEExIfxGad4Rm2s/AAAABRWx9eYrRSf0dQle_wsn1SirEVuBrYYa1prJ3jtwsz-njNOHoJpjmBzM0xsqObjUphZ-pKZhqVXyC_0P1UQJ6pBuWK117Bx2v1c.jpg?r=620" alt="" aria-hidden="true"/><button>One Last Shot</button></td><td data-uia="top10-table-row-weeks">1</td></tr>
    <tr><td class="title" data-uia="top10-table-row-title"><span class="rank">05</span><img class="desktop-only" src="https://dnm.nflximg.net/api/v6/0Eb3NfBIvubYFEExIfxGad4Rm2s/AAAABdQmSBngLF03YPFdV3B3momX6Pma0h_uKaPV7x16eyKIjqZL6kj5GI-BeMAcP5G00Tiy54lZ29LFcsO-yPPUEJkEksw5ZlsUb0I.jpg?r=b52" alt="" aria-hidden="true"/><button>Ray Gunn</button></td><td data-uia="top10-table-row-weeks">1</td></tr>
</tbody></table>
"""

class NetflixTopTenTest {
    private val five = listOf("Ann&#x27;s &amp; Bob&#39;s", "TWO", "Three &eacute;", "Four", "Five")

    @Test
    fun ranksAndNamesAreRead() {
        val list = assertNotNull(parseNetflixTopTen(netflixTable(five), MOVIE))
        assertEquals(listOf(1, 2, 3, 4, 5), list.map { it.rank })
        assertEquals(listOf("Ann's & Bob's", "TWO", "Three é", "Four", "Five"), list.map { it.name })
    }

    @Test
    fun netflixsOwnMarkupIsRead() {
        val names = listOf(
            "Dr. Seuss' The Grinch",
            "THE FURTHER MIS-ADVENTURES OF CLIFF BOOTH",
            "Give Me Some Sugah",
            "One Last Shot",
            "Ray Gunn",
        )
        val expected = names.mapIndexed { index, name -> NetflixTopTenEntry(index + 1, name) }
        assertEquals(expected, parseNetflixTopTen(REAL_TABLE, MOVIE))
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
