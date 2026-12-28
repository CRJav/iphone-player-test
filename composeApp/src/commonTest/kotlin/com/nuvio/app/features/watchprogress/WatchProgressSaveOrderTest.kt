package com.nuvio.app.features.watchprogress

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchProgressSaveOrderTest {
    @Test
    fun `the last save of the profile before is not skipped after a quick change`() {
        val order = WatchProgressSaveOrder()
        val before = order.next()
        val after = order.next()
        assertTrue(order.take(profileId = 2, sequence = after))
        assertTrue(order.take(profileId = 1, sequence = before))
    }

    @Test
    fun `an older save of the same profile never replaces a newer one`() {
        val order = WatchProgressSaveOrder()
        val older = order.next()
        val newer = order.next()
        assertTrue(order.take(profileId = 1, sequence = newer))
        assertFalse(order.take(profileId = 1, sequence = older))
        assertFalse(order.take(profileId = 1, sequence = newer))
        assertTrue(order.take(profileId = 1, sequence = order.next()))
    }
}
