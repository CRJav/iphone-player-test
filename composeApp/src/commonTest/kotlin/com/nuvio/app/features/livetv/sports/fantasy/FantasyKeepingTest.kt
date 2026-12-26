package com.nuvio.app.features.livetv.sports.fantasy

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FantasyKeepingTest {

    private val minute = 60_000L

    @Test
    fun theConnectionSurvivesWritingAndReading() {
        val back = fantasySavedOf(fantasySavedText(FantasySaved(FantasyConnection("L1", "The \"Test\" League", 4, null), popupsOn = false)))!!
        assertEquals("L1", back.connection.leagueId)
        assertEquals("The \"Test\" League", back.connection.leagueName)
        assertEquals(4, back.connection.rosterId)
        assertNull(back.connection.teamName)
        assertFalse(back.popupsOn)
        assertNull(fantasySavedOf("{}"))
        assertNull(fantasySavedOf("half a fi"))
    }

    @Test
    fun aPlayerIsReadFromSimpleFields() {
        val p = sleeperPlayerOf(mapOf("player_id" to "AAA", "first_name" to "Test Town", "last_name" to "Testers", "position" to "DEF", "team" to "AAA", "espn_id" to ""))!!
        assertEquals("Test Town Testers", p.displayName)
        assertEquals("Testers", p.shortName)
        assertNull(p.espnId)
        assertNull(sleeperPlayerOf(mapOf("full_name" to "Sam Sample")))
    }

    @Test
    fun sleeperIsAskedAtOpeningWhilePlayingAndOnceAfter() {
        val mark = FantasyReadMark()
        assertTrue(mark.isDue(live = false, openedAt = 0L, nowMs = 10 * minute))
        mark.done(live = false, failed = false, nowMs = 10 * minute)
        assertFalse(mark.isDue(live = false, openedAt = 5 * minute, nowMs = 60 * minute))
        assertTrue(mark.isDue(live = true, openedAt = 5 * minute, nowMs = 11 * minute))
        assertTrue(mark.isDue(live = false, openedAt = 20 * minute, nowMs = 20 * minute))
        // Never twice within a minute, whatever opens.
        assertFalse(mark.isDue(live = true, openedAt = 10 * minute + 5, nowMs = 10 * minute + 5))
        mark.done(live = true, failed = false, nowMs = 30 * minute)
        assertTrue(mark.isDue(live = false, openedAt = 0L, nowMs = 31 * minute))
        mark.done(live = false, failed = false, nowMs = 31 * minute)
        assertFalse(mark.isDue(live = false, openedAt = 0L, nowMs = 40 * minute))
        mark.done(live = false, failed = true, nowMs = 40 * minute)
        assertTrue(mark.isDue(live = false, openedAt = 0L, nowMs = 41 * minute))
    }

    @Test
    fun manyGamesAreReadLessOften() {
        assertEquals(10_000L, fantasyPlaysEveryMs(1))
        assertEquals(10_000L, fantasyPlaysEveryMs(4))
        assertEquals(20_000L, fantasyPlaysEveryMs(8))
    }

    @Test
    fun anOldAnswerGoesOnWhenANewOneFails() = runTest {
        var now = 0L
        var reads = 0
        val kept = FantasyKept<String>(60 * minute) { now }
        suspend fun ask(answer: String?) = kept.get("k") { reads++; answer }
        assertNull(ask(null))
        assertNull(ask("a"))
        now += minute
        assertEquals("a", ask("a"))
        now += 60 * minute
        assertEquals("a", ask(null))
        now += 9 * minute
        assertEquals("a", ask("b"))
        now += minute
        assertEquals("b", ask("b"))
        assertEquals(4, reads)
    }

    @Test
    fun tryAgainDoesNotWait() = runTest {
        val kept = FantasyKept<String>(60 * minute) { 0L }
        assertNull(kept.get("k") { null })
        assertNull(kept.get("k") { "a" })
        kept.retryNow()
        assertEquals("a", kept.get("k") { "a" })
    }
}
