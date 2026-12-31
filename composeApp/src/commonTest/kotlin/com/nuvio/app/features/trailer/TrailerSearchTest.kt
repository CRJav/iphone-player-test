package com.nuvio.app.features.trailer

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.trailerTitle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrailerSearchTest {
    private fun fit(video: String, name: String, year: Int? = null, service: String? = null, original: String? = null, channel: String = "Someone", seconds: Int? = 120) =
        trailerFit(TrailerVideo("2NCWK6BtMt4", video, channel, seconds), TrailerTitle(name, original, year, service))

    @Test
    fun trailersOfTheTitleAreAccepted() {
        assertEquals(TrailerFit.WITH_YEAR, fit("THE GRINCH (2018) Official Trailer", "The Grinch", 2018))
        assertEquals(TrailerFit.BY_NAME, fit("Pokémon Detective Pikachu | 4K Trailer | Warner Bros. Entertainment", "Pokémon Detective Pikachu", 2019))
        // The accent stands for itself here.
        assertEquals(
            TrailerFit.WITH_YEAR,
            fit("POKE\u0301MON: MEWTWO STRIKES BACK EVOLUTION Official Trailer #1 (2020) Netflix Movie", "Pokémon: Mewtwo Strikes Back - Evolution", 2020),
        )
        assertEquals(
            TrailerFit.WITH_SERVICE,
            fit("Zemsta | Oficjalny zwiastun | Netflix", "Revenge", 2026, "Netflix", original = "Zemsta", channel = "Netflix Polska"),
        )
        assertEquals(TrailerFit.WITH_YEAR, fit("Amélie Bande-annonce VF (2001)", "Amelie", 2001))
        assertEquals(TrailerFit.WITH_YEAR, fit("“Schitt’s Creek” - Trailer (2015)", "Schitt's Creek", 2015))
        assertEquals(TrailerFit.BY_NAME, fit("Fast & Furious - Official Trailer", "Fast and Furious", 2009))
        assertEquals(TrailerFit.BY_NAME, fit("Blade Runner 2049 - Official Trailer 2", "Blade Runner 2049", 2017))
        assertEquals(TrailerFit.WITH_YEAR, fit("Stranger Things Season 1 Trailer (2016)", "Stranger Things", 2016))
    }

    @Test
    fun anotherTitleIsNot() {
        listOf(
            "Frozen Kingdom 2 Official Trailer",
            "Frozen Kingdom II - Trailer",
            "Frozen Kingdom: The Return | Official Trailer",
            "Frozen Kingdom - The Return Trailer",
            "The Frozen Kingdom Official Trailer",
            "Frozen Kingdoms Official Trailer",
            "Frozen Kingdom Movie Official Trailer",
            "Frozen Kingdom Official Trailer (2019)",
            "Frozen Kingdom Season 3 | Official Trailer",
            "Frozen Kingdom | Official Trailer | Season Two",
            "Frozen Kingdom S02 Trailer",
            "Frozen Kingdom Part 2 Trailer",
            "Frozen Kingdom Trailer Reaction",
            "Frozen Kingdom | Trailer | Concept Version",
            "Frozen Kingdom Fan Trailer",
            "Frozen Kingdom Trailer Review",
            "Frozen Kingdom Official Trailer Song",
            "Frozen Kingdom | First Look",
            "Trailer",
            "",
        ).forEach { assertNull(fit(it, "Frozen Kingdom", 2013), it) }
        assertNull(fit("Frozen Kingdom Official Trailer", "Frozen Kingdom", 2013, channel = "KH Studio"))
        assertNull(fit("Anything Trailer", "!!!", 2013), "a name without words")
    }

    @Test
    fun onlyTheLengthOfATrailerCounts() {
        listOf(null, 0, 44, 241, 5_000).forEach { assertNull(fit("Frozen Kingdom Trailer", "Frozen Kingdom", 2013, seconds = it), "$it") }
        listOf(45, 240).forEach { assertEquals(TrailerFit.BY_NAME, fit("Frozen Kingdom Trailer", "Frozen Kingdom", 2013, seconds = it)) }
    }

    @Test
    fun aCommonNameOrAnUnknownYearNeedsMore() {
        assertNull(fit("Revenge | Official Trailer", "Revenge", 2026, "Netflix"))
        assertNull(fit("The Revenge | Official Trailer", "The Revenge", 2026))
        assertEquals(TrailerFit.WITH_YEAR, fit("Revenge (2026) | Official Trailer", "Revenge", 2026))
        assertEquals(TrailerFit.WITH_SERVICE, fit("Revenge | Official Trailer", "Revenge", 2026, "Netflix", channel = "Netflix"))
        assertEquals(TrailerFit.WITH_SERVICE, fit("Severance — Official Trailer | Apple TV+", "Severance", 2022, "Apple TV"))

        assertNull(fit("Frozen Kingdom Official Trailer", "Frozen Kingdom"))
        assertNull(fit("Frozen Kingdom Official Trailer (2013)", "Frozen Kingdom"), "a year that can't be checked")
        assertEquals(TrailerFit.WITH_SERVICE, fit("Frozen Kingdom Official Trailer", "Frozen Kingdom", null, "Disney+", channel = "Disney Plus"))
    }

    @Test
    fun theYearComesFirst() {
        val videos = listOf(
            TrailerVideo("a", "Lion Land Official Trailer", "Someone", 100),
            TrailerVideo("b", "Lion Land Official Trailer | Disney", "Disney", 100),
            TrailerVideo("c", "Lion Land (1994) Trailer", "Someone", 100),
            TrailerVideo("d", "Lion Land (2019) Trailer", "Disney", 100),
        )
        val title = TrailerTitle("Lion Land", year = 1994, service = "Disney+")
        fun chosen(videos: List<TrailerVideo>, title: TrailerTitle) = chooseTrailerVideos(videos, title).map { it.id }
        assertEquals(listOf("c"), chosen(videos, title), "one without a year may be the namesake's")
        assertEquals(listOf("c", "b", "a"), chosen(videos.filter { it.id != "d" }, title))
        assertEquals(listOf("c", "b", "a"), chosen(videos.map { if (it.id == "d") it.copy(seconds = 5_000) else it }, title), "no trailer")
        assertEquals(listOf("b"), chosen(videos, title.copy(year = null)))
    }

    @Test
    fun theNextYearIsNoNamesake() {
        fun chosen(otherYear: Int) = chooseTrailerVideos(
            listOf(
                TrailerVideo("a", "Lion Land Official Trailer", "Someone", 100),
                TrailerVideo("b", "Lion Land ($otherYear) Official Trailer", "Someone", 100),
            ),
            TrailerTitle("Lion Land", year = 2019),
        ).map { it.id }
        assertEquals(listOf("a"), chosen(2020))
        assertEquals(listOf("a"), chosen(2018))
        assertEquals(emptyList(), chosen(2021))
        assertEquals(emptyList(), chosen(2017))
    }

    @Test
    fun aYearInTheNameIsNoNamesake() {
        val video = TrailerVideo("a", "Blade Runner 2049 - Official Trailer", "Someone", 100)
        assertEquals(listOf(video), chooseTrailerVideos(listOf(video), TrailerTitle("Blade Runner 2049", year = 2017)))
    }

    @Test
    fun youTubesAnswerIsRead() {
        fun video(id: String, rest: String) = """{"videoRenderer":{"videoId":"$id","title":{"runs":[{"text":"Name "},{"text":"$id"}]}$rest}}"""
        val body = """{"contents":{"primary":[{"items":[
            ${video("2NCWK6BtMt4", ""","ownerText":{"runs":[{"text":"Channel"}]},"lengthText":{"simpleText":"2:16"}""")},
            ${video("yzKa5kk97Ho", ""","lengthText":{"simpleText":"1:00:01"},"upcomingEventData":{}""")},
            ${video("S_uE8kX0CkY", "")},
            ${video("no-id", "")},
            {"adSlotRenderer":{"x":1}}]}]}}"""
        assertEquals(
            listOf(
                TrailerVideo("2NCWK6BtMt4", "Name 2NCWK6BtMt4", "Channel", 136),
                TrailerVideo("yzKa5kk97Ho", "Name yzKa5kk97Ho", "", null),
                TrailerVideo("S_uE8kX0CkY", "Name S_uE8kX0CkY", "", null),
            ),
            parseTrailerSearch(body),
        )
        assertEquals(emptyList(), parseTrailerSearch("""{"contents":{}}"""))
        assertNull(parseTrailerSearch("""{"error":{"code":403}}"""))
        assertNull(parseTrailerSearch("<html>"))
    }

    @Test
    fun yearsLengthsAndQueries() {
        assertEquals(listOf(2008, 2008, null, null), listOf("2008-05-01", "2008-2013", "", null).map(::yearOf))
        assertEquals(listOf(136, 3_723, null, null), listOf("2:16", "1:02:03", "LIVE", "").map(::secondsOf))
        assertEquals("Revenge 2026 official trailer", trailerQuery(TrailerTitle("Revenge", "Zemsta", 2026, "Netflix")))
        assertEquals("Revenge official trailer", trailerQuery(TrailerTitle("Revenge")))
    }

    @Test
    fun onlyPublishedTitlesAreSearchedFor() {
        fun title(id: String, type: String = "movie") =
            MetaDetails(id = id, type = type, name = "Revenge", releaseInfo = "2026").trailerTitle { tmdbId, _ -> "Zemsta".takeIf { tmdbId == "1620334" } }
        assertEquals(TrailerTitle("Revenge", "Zemsta", 2026), title("tmdb:1620334"))
        assertEquals(TrailerTitle("Revenge", null, 2026), title("tt1234567", "series"))
        assertNull(title("plex:home:12"))
        assertNull(title("tt1234567", "channel"))
    }
}
