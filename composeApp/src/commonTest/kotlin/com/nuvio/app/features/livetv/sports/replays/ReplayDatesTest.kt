package com.nuvio.app.features.livetv.sports.replays

import com.nuvio.app.features.livetv.data.CivilTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplayDatesTest {
    private val nov29 = CivilTime.daysFromCivil(2026, 11, 29)

    private fun read(name: String) = ReplayDates.of(name, 2026)
    private fun sureDays(name: String) = read(name).days.filter { !it.guessed }.map { it.day }

    @Test
    fun readsTheUsualWaysToWriteADay() {
        listOf(
            "NFL 2026-11-29 A vs B", "NFL.2026.11.29.A.vs.B", "NFL_2026_11_29_A_vs_B", "NFL 2026 11 29 A vs B", "NFL 20261129 A vs B",
            "A vs B 29/11/2026", "A vs B 11/29/2026", "A vs B 29.11.2026", "A vs B 29 11 2026", "A vs B 11-29-26", "A vs B 26.11.29",
            "A vs B 29 Nov 2026", "A vs B November 29, 2026", "A vs B Nov 29th 2026", "A vs B 29th of November 2026",
        ).forEach { assertEquals(listOf(nov29), sureDays(it), it) }
    }

    @Test
    fun readsADayWrittenApartFromItsYear() {
        assertEquals(listOf(nov29), sureDays("NFL W12 A vs B 29 11 1080p HDTV - 2026"))
        assertEquals(listOf(nov29), sureDays("A vs B Nov 29 1080p (2026)"))
    }

    @Test
    fun aScoreIsNotADay() {
        listOf("A vs B 3-1 2026", "A 3-1 B 2026", "A vs B 21-10 2026", "A vs B 2026 3-1").forEach {
            assertTrue(read(it).days.isEmpty(), it)
            assertEquals(setOf(2026), read(it).years, it)
        }
    }

    @Test
    fun picturesAndWeeksAreNotDays() {
        assertTrue(read("NFL Week 12 A vs B 1080p 60fps H264 DDP5.1").days.isEmpty())
        assertTrue(read("NFL W12 11 A vs B 1920x1080 2026").days.isEmpty())
    }

    @Test
    fun aDayThatCanBeReadTwoWaysIsBoth() {
        val days = read("A vs B 05/06/2026").days
        assertEquals(setOf(CivilTime.daysFromCivil(2026, 6, 5), CivilTime.daysFromCivil(2026, 5, 6)), days.map { it.day }.toSet())
        assertTrue(days.all { it.ambiguous })
        assertFalse(read("A vs B 29/11/2026").days.any { it.ambiguous })
    }

    @Test
    fun aDayWithoutAYearIsAGuess() {
        assertEquals(listOf(ReplayDay(nov29, guessed = true)), read("A vs B 29 Nov").days)
    }

    @Test
    fun daysThatDoNotExistAreLeftOut() {
        assertTrue(read("A vs B 2026-02-30").days.isEmpty())
        assertTrue(read("A vs B 2026-13-01").days.isEmpty())
    }
}
