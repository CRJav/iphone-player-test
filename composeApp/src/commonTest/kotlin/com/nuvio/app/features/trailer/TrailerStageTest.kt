package com.nuvio.app.features.trailer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrailerStageTest {
    private val stage = TrailerStage()
    private val events = mutableListOf<String>()

    private fun claim(name: String) = stage.claim { byPlayer -> events += if (byPlayer) "$name player" else name }

    @Test
    fun `a new trailer ends the old one`() {
        assertNotNull(claim("first"))
        assertNotNull(claim("second"))
        assertEquals(listOf("first"), events)
    }

    @Test
    fun `an old trailer that ends late does not take the turn from the new one`() {
        val first = claim("first")
        claim("second")
        first?.end()
        claim("third")
        assertEquals(listOf("first", "second"), events)
    }

    @Test
    fun `a trailer that ended by itself is not ended again`() {
        claim("first")?.end()
        stage.playerStarts()
        assertEquals(emptyList(), events)
    }

    @Test
    fun `a player ends the trailer before it goes on`() {
        claim("trailer")
        stage.playerStarts()
        events += "session taken"
        assertEquals(listOf("trailer player", "session taken"), events)
    }

    @Test
    fun `while the trailer is being ended by a player no other one can start`() {
        var second: TrailerStage.Turn? = null
        stage.claim { second = claim("second") }
        stage.playerStarts()
        assertNull(second)
    }

    @Test
    fun `no trailer until every player is closed`() {
        stage.playerStarts()
        stage.playerStarts()
        assertNull(claim("a"))
        stage.playerEnds()
        assertTrue(stage.playerActive.value)
        assertNull(claim("b"))
        stage.playerEnds()
        assertFalse(stage.playerActive.value)
        assertNotNull(claim("c"))
    }

    @Test
    fun `an extra end does not hide the next player`() {
        stage.playerEnds()
        stage.playerStarts()
        assertNull(claim("a"))
    }
}
