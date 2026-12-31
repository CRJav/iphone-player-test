package com.nuvio.app.features.servicepages

import com.nuvio.app.features.collection.TmdbCollectionMediaType.MOVIE
import com.nuvio.app.features.collection.TmdbCollectionMediaType.TV
import kotlinx.serialization.json.Json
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

/** An invented piece of the data behind the page, as the text of its script has it. */
internal fun netflixData(vararg years: Pair<String, Any?>): String =
    years.joinToString(",", "<script>netflix.data = JSON.parse('{", "}');</script>") { (title, year) ->
        "\"top10Video\":{\"__typename\":\"V\",\"title\":\"$title\",\"videoId\":7,\"shortSynopsis\":\"A title.\"," +
            "\"releaseYear\":$year,\"parentShow\":null},\"displayVideo\":{\"releaseYear\":1999}"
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
        val list = assertNotNull(parseNetflixTopTen(REAL_TABLE, MOVIE))
        assertEquals(names.mapIndexed { index, name -> NetflixTopTenEntry(index + 1, name) }, list.map { it.copy(picture = null) })
        val pictures = list.mapNotNull { it.picture }.distinct()
        assertEquals(5, pictures.size)
        assertTrue(pictures.all { it.startsWith("https://dnm.nflximg.net/api/v6/") && ".jpg?r=" in it })
    }

    @Test
    fun onlyNetflixsOwnPictureHostIsUsed() {
        for (address in listOf("https://dnm.nflximg.net/a.jpg?r=1", "https://nflximg.net/a")) {
            assertEquals(address, netflixPicture(address))
        }
        val others = listOf(
            "",
            "/a.jpg",
            "http://dnm.nflximg.net/a.jpg",
            "https://example.com/dnm.nflximg.net/a.jpg",
            "https://notnflximg.net/a.jpg",
            "https://dnm.nflximg.net.example.com/a.jpg",
            "https://example.com?.nflximg.net/a.jpg",
            "https://example.com\\.nflximg.net/a.jpg",
            "javascript:https://dnm.nflximg.net/a.jpg",
        )
        for (address in others) assertNull(netflixPicture(address), address)
        assertEquals(List(5) { null }, parseNetflixTopTen(netflixTable(five), MOVIE)?.map { it.picture }, "the list is good without")
    }

    @Test
    fun theYearIsReadHoweverItsTextIsEscaped() {
        val name = "Ann&#x27;s &quot;Big&quot; Day"
        val table = netflixTable(listOf(name, "Two", "Three", "Four", "Five"))
        val json = """"top10Video":{"title":"Ann's \"Big\" Day","shortSynopsis":"A \"title\" of 1990","releaseYear":2018}"""
        fun escaped(text: String) = text.replace("\\", "\\\\").replace("\"", "\\\"")
        val forms = listOf(
            json,
            json.replace("\\", "\\\\").replace("'", "\\'"),
            escaped(json),
            escaped(escaped(json)),
            json.replace("\\", "\\\\").replace("\"", "\\x22").replace("'", "\\x27"),
            json.replace("\\", "\\\\").replace("\"", "\\u0022").replace("'", "\\u0027"),
        )
        for (form in forms) {
            val list = assertNotNull(parseNetflixTopTen(table + form, MOVIE), form)
            assertEquals(listOf(2018, null, null, null, null), list.map { it.year }, form)
        }
    }

    @Test
    fun aYearThatIsNotCertainIsLeftOut() {
        val table = netflixTable(five)
        val data = netflixData("TWO" to 2001, "Four" to 2004, "Two" to 2001, "Four" to 2005, "Five" to null, "Three é" to "20x4")
        assertEquals(listOf(null, 2001, null, null, null), parseNetflixTopTen(table + data, MOVIE)?.map { it.year })
        for (broken in listOf("top10Video", "\"top10Video\":{\"title\":\"TWO", data.take(60), data.replace("}", ""))) {
            assertEquals(List(5) { null }, parseNetflixTopTen(table + broken, MOVIE)?.map { it.year }, broken)
        }
        assertEquals(List(5) { null }, parseNetflixTopTen(table + data, TV)?.map { it.year }, "a show's isn't needed")
    }

    @Test
    fun onlyAnOwnerInFrontIsTakenAway() {
        assertEquals("The Grinch", nameWithoutOwner("Dr. Seuss’ The Grinch"))
        assertEquals("Joe's Trip", nameWithoutOwner("TYLER PERRY'S Joe's Trip"))
        for (name in listOf("The Grinch", "One Last Shot", "'s Gravenhage", "The Boss's", "")) assertNull(nameWithoutOwner(name))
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
        val kept = KeptNetflixTopTen(readAt = 1_000L, language = "en", titles = listOf(item), version = NETFLIX_TOP_TEN_VERSION)
        assertEquals(item, kept.itemsAt(1_000L, "en")?.single()?.toKeptNetflixTitle())
        assertNotNull(kept.itemsAt(1_000L + NETFLIX_TOP_TEN_AGE_MS - 1, "en"))
        assertNull(kept.itemsAt(1_000L + NETFLIX_TOP_TEN_AGE_MS, "en"))
        assertNull(kept.itemsAt(999L, "en"))
        assertNull(kept.itemsAt(1_000L, "de"))

        val onlyPlaces = kept.copy(titles = emptyList(), places = listOf(NetflixPlace(1, "One")))
        assertEquals(emptyList<ServiceRowItem>(), onlyPlaces.itemsAt(1_000L, "en"))
        assertNull(onlyPlaces.copy(places = emptyList()).itemsAt(1_000L, "en"))
    }

    @Test
    fun aListKeptByVersion15IsReadOnceMore() {
        // As NetflixTopTenStore has it.
        val json = Json { ignoreUnknownKeys = true }
        val old = """{"readAt":1000,"language":"en","titles":[{"rank":3,"id":"tmdb:7","type":"movie","name":"Seven"}]}"""
        val read = json.decodeFromString(KeptNetflixTopTen.serializer(), old)
        assertEquals("Seven", read.titles.single().name)
        assertNull(read.itemsAt(1_000L, "en"))

        val new = read.copy(places = listOf(NetflixPlace(1, "One", "https://dnm.nflximg.net/a")), version = NETFLIX_TOP_TEN_VERSION)
        val written = json.encodeToString(KeptNetflixTopTen.serializer(), new)
        assertTrue("\"version\":2" in written, written)
        assertEquals(new, json.decodeFromString(KeptNetflixTopTen.serializer(), written))
    }
}
