package com.nuvio.app.features.livetv.sports.clips

import com.nuvio.app.features.livetv.sports.SportsDates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest

class OwnClipListTest {
    private val now = SportsDates.parseIso("2030-01-06T20:00:00Z")!!
    private val minute = 60_000L

    private fun entry(id: String, ageMs: Long = minute, video: String = "https://list.example/$id.m3u8?x=1", more: String = "") =
        """{"id":"$id","gameId":"11","headline":"Clip $id","published":"${SportsDates.isoOut(now - ageMs)}","video":"$video"$more}"""

    private fun list(vararg entries: String, checkedAgo: Long = minute, format: Int = 1) =
        """{"format":$format,"generated":"${SportsDates.isoOut(now - 600 * minute)}","checked":"${SportsDates.isoOut(now - checkedAgo)}","clips":[${entries.joinToString(",")}]}"""

    private fun espn(id: String) = Clip(id, "11", "", "https://clips.example/$id.m3u8", now)

    @Test
    fun readsTheFormatAndLeavesOutWhatCannotPlay() {
        val read = parseOwnClipList(
            list(
                entry("1", more = ""","game":"AAA @ BBB""""),
                entry("2", video = "https://list.example/2.mp4"),
                entry("3", video = "/local/3.mp4"),
                entry("4", ageMs = 49 * 60 * minute),
                """{"id":"5","video":"https://list.example/5.mp4"}""",
            ),
            now,
        )!!
        assertEquals(listOf("1", "2"), read.clips.map { it.id })
        assertEquals("AAA @ BBB", read.clips[0].gameLabel)
        assertFalse(read.stale(now))
        assertTrue(read.stale(now + 60 * minute))
        assertNull(parseOwnClipList(list(entry("1"), format = 2), now))
        assertNull(parseOwnClipList("<html>", now))
    }

    @Test
    fun aFreshOwnListIsUsedAlone() = runTest {
        val clips = readBigPlays(now, { list(entry("1")) }) { throw IllegalStateException("not asked") }
        assertEquals(listOf("1"), clips?.map { it.id })
    }

    @Test
    fun aStaleOwnListComesAfterThePublicClips() = runTest {
        val stale = list(entry("1"), entry("2"), checkedAgo = 61 * minute)
        assertEquals(listOf("2", "9", "1"), readBigPlays(now, { stale }) { listOf(espn("2"), espn("9")) }?.map { it.id })
        assertEquals(setOf("1", "2"), readBigPlays(now, { stale }) { null }?.map { it.id }?.toSet())
    }

    @Test
    fun aFailingOwnListIsSilent() = runTest {
        assertEquals(listOf("9"), readBigPlays(now, { throw IllegalStateException("x") }) { listOf(espn("9")) }?.map { it.id })
        assertEquals(listOf("9"), readBigPlays(now, { awaitCancellation() }) { listOf(espn("9")) }?.map { it.id })
        assertEquals(listOf("9"), readBigPlays(now, null) { listOf(espn("9")) }?.map { it.id })
        assertNull(readBigPlays(now, { "no list" }) { null })
        assertEquals(emptyList(), readBigPlays(now, { list() }) { null })
    }

    @Test
    fun onlyAWebAddressIsSaved() {
        assertEquals("", OwnClipListAddress.clean("  "))
        assertEquals("https://list.example/clips.json", OwnClipListAddress.clean(" https://list.example/clips.json "))
        assertNull(OwnClipListAddress.clean("list.example/clips.json"))
        assertNull(OwnClipListAddress.clean("https:///clips.json"))
        assertNull(OwnClipListAddress.clean("https://list.example/a b"))
    }
}
