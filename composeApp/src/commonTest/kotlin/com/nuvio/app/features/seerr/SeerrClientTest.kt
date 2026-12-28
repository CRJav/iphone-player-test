package com.nuvio.app.features.seerr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SeerrClientTest {
    private fun known(json: String) = assertIs<SeerrReply.Known>(seerrReply(SeerrAnswer(200, json), tmdbId = 7)).title

    @Test
    fun readsTheProgressOfA4kDownload() {
        val title = known(
            """{"id":7,"mediaInfo":{"status":1,"status4k":3,"downloadStatus":[],
            "downloadStatus4k":[{"size":100,"sizeLeft":58,"estimatedCompletionTime":"2026-01-01T12:00:00Z"}]}}""",
        )
        val button = SeerrButton.Downloading(SeerrDownload(42, "2026-01-01T12:00:00Z"))
        assertEquals(SeerrView.Single(button), seerrView(title, isSeries = false))
        assertNull(seerrMaySend(title, isSeries = false, rest = false))
    }

    @Test
    fun readsSeasonsAndRequestsOfBothQualities() {
        val title = known(
            """{"id":7,"seasons":[{"seasonNumber":0},{"seasonNumber":1},{"seasonNumber":2},{"seasonNumber":3},{"seasonNumber":4}],
            "mediaInfo":{"status":4,"status4k":1,"downloadStatus":null,
            "seasons":[{"seasonNumber":1,"status":1,"status4k":5}],
            "requests":[{"status":2,"is4k":true,"seasons":[{"seasonNumber":2,"status":2}]},
            {"status":3,"is4k":false,"seasons":[{"seasonNumber":3,"status":3}]},
            {"status":5,"is4k":false,"seasons":[{"seasonNumber":4,"status":5}]}]}}""",
        )
        // Season 1 is there in 4K, 2 is requested in 4K; a declined and a completed request hold nothing back.
        assertEquals(
            SeerrView.Partial(listOf(1), SeerrButton.Request(SeerrSend.Seasons(listOf(3, 4)))),
            seerrView(title, isSeries = true),
        )
    }

    @Test
    fun onlyAnAnswerAboutTheTitleCounts() {
        assertEquals(SeerrStatus(), known("""{"id":7}"""))
        listOf(
            SeerrAnswer(200, """{"id":8}"""),
            SeerrAnswer(200, """{"status":"ok"}"""),
            SeerrAnswer(200, "<html></html>"),
            SeerrAnswer(302, ""),
            SeerrAnswer(404, ""),
            SeerrAnswer(404, """{"id":7}"""),
            SeerrAnswer(500, ""),
        ).forEach { assertEquals(SeerrReply.Failed, seerrReply(it, 7)) }
    }

    @Test
    fun noticesARefusedSession() {
        val forbidden = """{"status":403,"error":"You do not have permission to access this endpoint"}"""
        assertEquals(SeerrReply.SignedOut, seerrReply(SeerrAnswer(401, ""), 7))
        assertEquals(SeerrReply.SignedOut, seerrReply(SeerrAnswer(403, forbidden), 7))
        assertEquals(SeerrReply.Failed, seerrReply(SeerrAnswer(403, "blocked"), 7))
        assertEquals(SeerrSent.SIGNED_OUT, seerrSent(SeerrAnswer(401, "")))
        assertEquals(SeerrSent.REFUSED, seerrSent(SeerrAnswer(403, """{"message":"Quota exceeded"}""")))
    }

    @Test
    fun readsWhatBecameOfARequest() {
        assertEquals(SeerrSent.SENT, seerrSent(SeerrAnswer(201, "")))
        assertEquals(SeerrSent.ALREADY, seerrSent(SeerrAnswer(202, "")))
        assertEquals(SeerrSent.ALREADY, seerrSent(SeerrAnswer(409, "")))
        listOf(null, SeerrAnswer(200, ""), SeerrAnswer(302, ""), SeerrAnswer(502, "")).forEach {
            assertEquals(SeerrSent.UNKNOWN, seerrSent(it))
        }
    }

    @Test
    fun alwaysRequestsStandardQuality() {
        assertEquals("""{"mediaType":"movie","mediaId":7,"is4k":false}""", seerrRequestBody(7, SeerrSend.Film))
        assertEquals("""{"mediaType":"tv","mediaId":7,"is4k":false,"seasons":"all"}""", seerrRequestBody(7, SeerrSend.AllSeasons))
        assertEquals(
            """{"mediaType":"tv","mediaId":7,"is4k":false,"seasons":[2,5]}""",
            seerrRequestBody(7, SeerrSend.Seasons(listOf(2, 5))),
        )
    }

    @Test
    fun readsSignInAnswers() {
        val cookie = listOf("connect.sid=abc; Path=/")
        val done = assertIs<SeerrSignIn.Done>(seerrSignIn(SeerrAccount.JELLYFIN, SeerrAnswer(200, """{"id":1,"displayName":"Ann"}""", cookie)))
        assertEquals("connect.sid=abc", done.cookie)
        assertEquals("Ann", done.user)
        fun problem(account: SeerrAccount, answer: SeerrAnswer?) = assertIs<SeerrSignIn.Problem>(seerrSignIn(account, answer)).problem
        assertEquals(SeerrSignInProblem.UNREACHABLE, problem(SeerrAccount.LOCAL, null))
        assertEquals(SeerrSignInProblem.REDIRECT, problem(SeerrAccount.LOCAL, SeerrAnswer(308, "")))
        assertEquals(SeerrSignInProblem.WRONG, problem(SeerrAccount.LOCAL, SeerrAnswer(403, """{"message":"Access denied."}""")))
        assertEquals(SeerrSignInProblem.WRONG, problem(SeerrAccount.JELLYFIN, SeerrAnswer(401, """{"message":"INVALID_CREDENTIALS"}""")))
        assertEquals(SeerrSignInProblem.NO_ACCESS, problem(SeerrAccount.JELLYFIN, SeerrAnswer(403, """{"message":"Access denied."}""")))
        assertEquals(SeerrSignInProblem.OTHER, problem(SeerrAccount.JELLYFIN, SeerrAnswer(200, """{"id":1}""")))
    }
}
