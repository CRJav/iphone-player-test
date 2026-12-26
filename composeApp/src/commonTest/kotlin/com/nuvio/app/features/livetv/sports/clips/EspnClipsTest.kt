package com.nuvio.app.features.livetv.sports.clips

import com.nuvio.app.features.livetv.sports.SportsDates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

private const val HOUR = 60 * 60_000L

class EspnClipsTest {
    private val now = SportsDates.parseIso("2030-01-06T20:00:00Z")!!

    private fun video(
        id: String, type: String = "OnePlay", league: String = "28", game: String = "11", plays: String = """[{"id":401000000000000001}]""",
        published: Long = now - HOUR, extra: String = "", source: String = """{"HLS":{"HD":{"href":"https://clips.example/$id.m3u8"}},"href":"https://clips.example/$id.mp4"}""",
    ) = """{"id":$id,"gameId":$game,"headline":"Clip $id","tracking":{"coverageType":"$type"},"plays":$plays,
        "categories":[{"leagueId":$league}$extra],"links":{"source":$source},"originalPublishDate":"${SportsDates.isoOut(published)}",
        "timeRestrictions":{"expirationDate":"${SportsDates.isoOut(published + 48 * HOUR)}"}}"""

    private fun videos(vararg v: String) = """{"videos":[${v.joinToString(",")}]}"""

    private fun event(id: String, state: String, start: Long, name: String = "AAA @ BBB") =
        """{"id":"$id","date":"${SportsDates.isoOut(start)}","shortName":"$name","status":{"type":{"state":"$state"}}}"""

    private fun week(vararg e: String) = """{"events":[${e.joinToString(",")}]}"""

    private fun clip(id: String, game: String?, published: Long?) = Clip(id, game, "", "https://clips.example/$id.m3u8", published)

    @Test
    fun theListingKeepsNflPlaysOnly() {
        val reel = """,{"type":"editorialindicator","description":"SC4U - Full Highlight"}"""
        val clips = parseClipListing(
            videos(
                video("1"), video("2", type = "Final Game Highlight"), video("3", league = "46"), video("1"),
                video("4", published = now - 49 * HOUR), video("5", source = """{"href":"https://clips.example/5.mp4"}"""),
                video("6", source = """{"href":"file:///etc/x"}"""),
                video("7", extra = reel),
            ),
            now,
        )!!
        assertEquals(listOf("1", "5"), clips.map { it.id })
        assertEquals("https://clips.example/1.m3u8", clips[0].url)
        assertEquals("11", clips[0].gameId)
        assertEquals("https://clips.example/5.mp4", clips[1].url)
        assertNull(parseClipListing("sorry", now))
    }

    @Test
    fun aSummaryWithoutAVideoListIsAFailedRead() {
        assertEquals(emptyList(), parseSummaryClips("""{"videos":[]}""", "11", now))
        assertNull(parseSummaryClips("""{"code":500}""", "11", now))
    }

    @Test
    fun gamesInProgressComeFirstThenTheLatest() {
        val games = parseClipGames(
            week(
                event("1", "post", now - 24 * HOUR), event("2", "pre", now + HOUR), event("3", "in", now - HOUR),
                event("4", "post", now - 5 * HOUR), event("5", "post", now - 60 * HOUR), event("6x", "in", now),
            ),
            now,
        )!!
        assertEquals(listOf("3", "4", "1"), games.map { it.id })
    }

    @Test
    fun thePlaylistRunsGameByGameOldestFirst() {
        val games = listOf(ClipGame("2", true, now, "CCC @ DDD"), ClipGame("1", false, now, "AAA @ BBB"))
        val merged = mergeClips(
            listOf(
                listOf(clip("a", "1", now - 10), clip("b", "2", now - 5), clip("n", null, now)),
                listOf(clip("c", "2", now - 9), clip("a", "1", now - 1), clip("z", "9", now - 2)),
            ),
            now, games,
        )
        assertEquals(listOf("c", "b", "a", "z", "n"), merged.map { it.id })
        assertEquals("CCC @ DDD", merged[0].gameLabel)
        assertNull(merged[3].gameLabel)
    }

    @Test
    fun aReadIsKeptAndAFailedGameKeepsItsClips() = runTest {
        val asked = ArrayList<String>()
        var summary: String? = videos(video("21"))
        val feed = EspnClips(get = { url ->
            asked += url
            when {
                "summary" in url -> summary ?: throw IllegalStateException("HTTP 500")
                "scoreboard" in url -> week(event("11", "in", now - HOUR))
                else -> videos(video("1"), video("2", plays = "[]"), video("3", plays = "[]", game = "77"))
            }
        })
        assertEquals(setOf("1", "2", "21"), feed.read(now)!!.map { it.id }.toSet())
        asked.clear()
        feed.read(now + 30_000)
        assertEquals(0, asked.count { "summary" in it })
        summary = null
        assertEquals(setOf("1", "2", "21"), feed.read(now + 61_000)!!.map { it.id }.toSet())
        assertEquals(1, asked.count { "summary" in it })
        feed.read(now + 80_000)
        assertEquals(1, asked.count { "summary" in it })
    }

    @Test
    fun nothingReadableIsNotAnEmptyList() = runTest {
        assertNull(EspnClips(get = { throw IllegalStateException("timed out") }).read(now))
        assertEquals(emptyList(), EspnClips(get = { if ("scoreboard" in it) week() else throw IllegalStateException("x") }).read(now))
    }
}
