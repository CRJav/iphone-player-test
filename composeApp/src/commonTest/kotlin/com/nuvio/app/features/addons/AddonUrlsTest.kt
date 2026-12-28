package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AddonUrlsTest {
    private val address = "https://" + "name:pass" + "@addon.example.invalid/secretkey/manifest.json?token=abc"

    @Test
    fun addressesAreTakenOutOfAMessage() {
        listOf(
            "Request timeout has expired [url=$address, request_timeout=60000 ms]",
            "Error Domain=NSURLErrorDomain Code=-1001 \"Timed out\" UserInfo={NSErrorFailingURLKey=$address}",
            "stremio://addon.example.invalid/secretkey failed",
            "HTTPS://ADDON.example.invalid/secretkey",
            "Unexpected token\nJSON input: .....example.invalid/secretkey\"}",
        ).forEach { message ->
            val clean = withoutAddresses(message)
            assertFalse("secretkey" in clean, clean)
            assertFalse("example.invalid" in clean, clean)
        }
        assertTrue("request_timeout=60000 ms" in withoutAddresses("[url=$address, request_timeout=60000 ms]"))
        assertEquals("Request failed with HTTP 404", withoutAddresses("Request failed with HTTP 404"))
    }

    @Test
    fun aFailureKeepsNoAddressInItsCauses() {
        val clean = IllegalStateException("timed out", IllegalStateException("[url=$address]")).withoutAddresses()
        assertEquals("timed out", clean.message)
        assertEquals(null, clean.cause)
        val harmless = IllegalStateException("HTTP 500")
        assertSame(harmless, harmless.withoutAddresses())
    }
}
