package com.nuvio.app.features.servicepages

import kotlin.test.Test
import kotlin.test.assertEquals

class WideFirstRowTest {
    /** The wide card is 314 dp here. */
    private val row = WideFirstRow(screenWidth = 390f, cardCount = 6)

    private fun places(position: Float, vararg cards: Int) = cards.map { row.place(it, position) }

    @Test
    fun atRestTheFirstCardIsWide() {
        assertEquals(
            listOf(CardPlace(16f, 314f), CardPlace(338f, 118f), CardPlace(464f, 118f), CardPlace(590f, 118f)),
            places(0f, 0, 1, 2, 3),
        )
        assertEquals(
            listOf(CardPlace(-236f, 118f), CardPlace(-110f, 118f), CardPlace(16f, 314f), CardPlace(338f, 118f)),
            places(2f, 0, 1, 2, 3),
        )
    }

    @Test
    fun halfWayTwoCardsShareTheExtraWidth() {
        assertEquals(
            listOf(CardPlace(-173f, 118f), CardPlace(-47f, 216f), CardPlace(177f, 216f), CardPlace(401f, 118f)),
            places(1.5f, 0, 1, 2, 3),
        )
    }

    @Test
    fun atTheEndTheLastCardIsWide() {
        assertEquals(5f, row.lastPosition)
        assertEquals(listOf(CardPlace(-110f, 118f), CardPlace(16f, 314f)), places(5f, 4, 5))
        assertEquals(row.place(5, 5f), row.place(5, 9f), "a position beyond the end is the end")
        assertEquals(row.place(0, 0f), row.place(0, -1f))
    }

    @Test
    fun onlyCardsNearTheScreenAreComposed() {
        assertEquals(0..4, row.cardsNear(0f))
        assertEquals(1..5, row.cardsNear(2.7f))
        assertEquals(4..5, row.cardsNear(5f))
        assertEquals(true, WideFirstRow(390f, cardCount = 0).cardsNear(0f).isEmpty())
    }
}
