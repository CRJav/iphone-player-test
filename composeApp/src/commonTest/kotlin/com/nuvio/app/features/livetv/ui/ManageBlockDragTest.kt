package com.nuvio.app.features.livetv.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ManageBlockDragTest {
    private val order = listOf("a", "b", "c", "d", "e")

    @Test
    fun pickedRowsFoldIntoTheOneBeingDraggedAndOpenWhereItLands() {
        val picked = setOf("b", "d")
        assertEquals(listOf("a", "c", "d", "e"), ManageBlockDrag.lift(order, picked, "d"))
        // Dragged to the top: both land there, in their own order.
        assertEquals(listOf("b", "d", "a", "c", "e"), ManageBlockDrag.drop(listOf("d", "a", "c", "e"), listOf("b", "d"), "d"))
        // Let go before the others folded in.
        assertEquals(listOf("a", "c", "b", "d", "e"), ManageBlockDrag.drop(order, listOf("b", "d"), "d"))
    }

    @Test
    fun anotherRowLandingWhileTheBlockMovesLosesNone() {
        // "b" is folded into "d"; "a", which isn't picked, lands first.
        assertEquals(listOf("c", "a", "b", "d", "e"), ManageBlockDrag.drop(listOf("c", "a", "d", "e"), listOf("b", "d"), "a"))
        // Nothing of the block in the list: it stays as it is.
        assertEquals(listOf("a", "c"), ManageBlockDrag.drop(listOf("a", "c"), listOf("b", "d"), "a"))
    }
}
