package com.nuvio.app.features.livetv.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportCleaningTest {
    private val address = "http://" + "viewer1:word2" + "@tv.example.invalid:8080/live/viewer1/word2/77.ts?token=abc3"
    private val secrets = listOf("viewer1", "word2", "abc3")

    private fun assertClean(line: String) {
        val clean = withoutLogins(line)
        secrets.forEach { assertFalse(it in clean, "$it in: $clean") }
    }

    @Test
    fun everyFormOfAnAddressOrLoginIsRemoved() {
        listOf(
            "Playlist failed ($address)",
            "Request timeout has expired [url=$address, request_timeout=60000 ms]",
            "Failed to connect to viewer1:word2@tv.example.invalid",
            "redirect to tv.example.invalid/get.php?" + "username=viewer1&password=word2",
            "redirect to tv.example.invalid:8080/live/viewer1/word2/77.ts",
            "no answer from 192.0.2.7:8080/live/viewer1/word2",
            "no answer from 192.0.2.7/viewer1",
            "proxy localhost:9000/viewer1",
            "asked for http%3A%2F%2Ftv.example.invalid%2Fviewer1",
            "form username=viewer1&password=word2 refused",
            "form user=viewer1, pass=word2, Token=abc3",
            "api_key=abc3 apikey=abc3 key=abc3 auth=abc3 mac=viewer1 access_token=abc3",
            "password=\"word2 abc3\" refused",
            "Unexpected token at offset 4\nJSON input: ...viewer1/word2",
            """answer {"url":"http:\/\/tv.example.invalid\/live\/viewer1\/word2\/77.ts"}""",
            """HTTPS:\/\/viewer1:word2@tv.example.invalid:8080\/live""",
            """{"username":"viewer1","password":"word2","token":"abc3"}""",
            """{"user_name":"x","api_key": "abc3","mac":"viewer1","Password":"a\"word2"}""",
            """{"password":3,"pass":"word2""",
            "Authorization: Bearer abc3",
            "authorization:bearer abc3, Proxy-Authorization: Basic word2",
            "Authorization=Bearer abc3",
            """{"Authorization":"Bearer abc3"}""",
            "refused, token: abc3",
            "access_token: \"word2 abc3\"",
        ).forEach(::assertClean)
    }

    @Test
    fun anAddressWithoutItsBeginningIsNotRecognised() {
        val line = "Playlist failed /viewer1/word2/77.ts"
        assertEquals(line, withoutLogins(line))
    }

    @Test
    fun whatIsLeftOfACutAddressIsRemovedToo() {
        val start = "Playlist failed "
        for (length in 1..address.length) {
            val line = start + address.take(length)
            val clean = withoutLogins(line)
            assertFalse("viewer" in clean || "word" in clean || "example" in clean, clean)
        }
        val form = "form username=viewer1&password=word2"
        for (length in "form username=v".length..form.length) {
            val clean = withoutLogins(form.take(length))
            assertFalse("=v" in clean || "=w" in clean, clean)
        }
    }

    @Test
    fun theRestOfTheLineStays() {
        assertEquals("Playlist \"Mine\" failed: … after 3 s", withoutLogins("Playlist \"Mine\" failed: $address after 3 s"))
        assertEquals("form user=… refused", withoutLogins("form user=viewer1 refused"))
        assertEquals("""{"password":"…","id":7}""", withoutLogins("""{"password":"word2","id":7}"""))
        assertEquals("Authorization: … refused", withoutLogins("Authorization: Bearer abc3 refused"))
        assertTrue("HTTP 403" in withoutLogins("HTTP 403 from tv.example.invalid/viewer1"))
    }

    @Test
    fun ordinaryLinesStayExactlyAsTheyAre() {
        listOf(
            "Guide ready in 12.3 s: 3/6 lists, 1,204 shows",
            "Kick-off 12:30, now 13:05 (2026-12-28, 28/12/2026)",
            "NBA 04: Nets vs. Knicks 101-99",
            "NFL: Team A @ Team B at 19:30",
            "Recording \"game.ts\" saved, sound 5.1/7.1, H.264/AAC, 59.94 fps",
            "Change Logo: list.json fetched in 0.8 s (120 KB)",
            "Add-on at tv.example.invalid: asked too often, waiting 30 s",
            "Playlists: \"Mine\": on, live on, movies & series off | \"Kids\": off",
            "Sync: applied changes from your other devices (favorites, hidden_groups…)",
            "Player error: SocketTimeoutException (code=1001, buffer=20%)",
            "Update times US/Eastern, Europe/Berlin; rate 60/s",
            "At 20:54:33 the key: a pass: 3 for 41, user: none, auth: off, mac: no",
            "The Ring Bearer: 7/10; tokens left 3; Unexpected JSON token at offset 4",
            """{"name":"Sports","count":3,"key":null}""",
            "On Demand \"Mac\": 1204 movies",
            "  JavsiosApp 9  ",
        ).forEach { assertEquals(it, withoutLogins(it)) }
    }

    @Test
    fun theReportNeverHoldsWhatALineTriedToBringIn() {
        LiveTvLoadReport.add("Sync failed: $address")
        assertTrue(LiveTvLoadReport.lines.value.last().endsWith("Sync failed: …"))
    }
}
