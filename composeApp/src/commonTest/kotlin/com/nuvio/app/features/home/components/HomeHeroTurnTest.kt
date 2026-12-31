package com.nuvio.app.features.home.components

import com.nuvio.app.features.home.components.HomeHeroTrailer.Coming
import com.nuvio.app.features.home.components.HomeHeroTrailer.None
import com.nuvio.app.features.home.components.HomeHeroTrailer.Playing
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeHeroTurnTest {
    private val turn = HomeHeroTurn(films = 5)

    private fun HomeHeroTurn.stays(nowMs: Long, trailer: HomeHeroTrailer, swiping: Boolean = false) =
        assertFalse(isOver(nowMs, trailer, swiping), "at $nowMs")

    private fun HomeHeroTurn.movesOn(nowMs: Long, trailer: HomeHeroTrailer) =
        assertTrue(isOver(nowMs, trailer, swiping = false), "at $nowMs")

    @Test
    fun `without a trailer or with one already played it takes eight seconds`() {
        turn.stays(0, None)
        turn.stays(7_999, None)
        turn.movesOn(8_000, None)
    }

    @Test
    fun `waits for the lookup but stays fifteen seconds in all at most`() {
        turn.stays(0, None)
        turn.stays(3_000, Coming)
        turn.stays(8_000, Coming)
        turn.stays(14_999, Coming)
        turn.movesOn(15_000, Coming)
    }

    @Test
    fun `a long lookup that finds nothing moves on at once`() {
        turn.stays(100, Coming)
        turn.stays(11_900, Coming)
        turn.movesOn(12_000, None)
    }

    @Test
    fun `a swipe that ends the lookup gives the film its full time again`() {
        turn.stays(100, Coming)
        turn.stays(12_000, None, swiping = true)
        turn.stays(13_000, Coming)
        turn.stays(26_999, Coming)
        turn.movesOn(27_000, Coming)
    }

    @Test
    fun `a trailer plays to its end and the picture is seen again`() {
        turn.stays(100, Coming)
        turn.stays(4_000, Playing)
        turn.stays(150_000, Playing)
        turn.stays(150_100, None)
        turn.stays(152_099, None)
        turn.movesOn(152_100, None)
    }

    @Test
    fun `a failed lookup does not shorten or lengthen the eight seconds`() {
        turn.stays(100, Coming)
        turn.stays(3_000, None)
        turn.stays(7_999, None)
        turn.movesOn(8_000, None)
    }

    @Test
    fun `a trailer that breaks off early still leaves the film its eight seconds`() {
        turn.stays(100, Coming)
        turn.stays(2_000, Playing)
        turn.stays(3_000, None)
        turn.stays(7_999, None)
        turn.movesOn(8_000, None)
    }

    @Test
    fun `a swipe that ends the trailer gives the film its full time again`() {
        turn.stays(100, Coming)
        turn.stays(2_000, Playing)
        turn.stays(60_000, None, swiping = true)
        turn.stays(62_000, None)
        turn.stays(67_999, None)
        turn.movesOn(68_000, None)
    }

    @Test
    fun `one film only never moves`() {
        val alone = HomeHeroTurn(films = 1)
        alone.stays(8_000, None)
        alone.stays(9_000, Coming)
        alone.stays(60_000, Coming)
        alone.stays(61_000, Playing)
        alone.stays(200_000, None)
    }
}
