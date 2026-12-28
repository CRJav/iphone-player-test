package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.party.net.PartySignInNeeded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

class SessionHistoryAccountTest {
    private class Server(override val accountId: String) : AccountHistoryServer {
        var closed = 0

        override suspend fun read(read: AccountRead, params: JsonObject): AccountAnswer = error("Not asked here")

        override suspend fun write(ready: ReadyHistory, write: AccountWrite, items: JsonArray): AccountAnswer =
            error("Not asked here")

        override suspend fun close() {
            closed += 1
        }
    }

    private var session: () -> AccountSession = { AccountSession("account-one", "made up") }
    private val opened = mutableListOf<Server>()
    private var ended = 0
    private val account = SessionHistoryAccount(
        session = { session() },
        open = { id -> Server(id).also { opened += it } },
        endSession = { ended += 1 },
    )

    @Test
    fun oneServerForAsLongAsItIsTheSameAccount() = runTest {
        val first = account.server()
        session = { AccountSession("account-one", "renewed") }
        assertSame(first, account.server())
        session = { AccountSession("account-two", "made up") }
        assertNotSame(first, account.server())
        assertEquals(listOf("account-one", "account-two"), opened.map { it.accountId })
        assertEquals(listOf(1, 0), opened.map { it.closed })
    }

    @Test
    fun whateverGoesWrongMeansNoSession() = runTest {
        // The last one is what a client answers that was closed meanwhile; this coroutine goes on.
        listOf(PartySignInNeeded(), IllegalStateException("made up"), CancellationException("made up")).forEach { error ->
            session = { throw error }
            assertNull(account.server())
        }
        assertEquals(0, opened.size)
    }

    @Test
    fun signingOutEndsTheSessionAndClosesTheServer() = runTest {
        account.server()
        account.signOut()
        assertEquals(1, ended)
        assertEquals(listOf(1), opened.map { it.closed })
        account.server()
        assertEquals(2, opened.size)
    }
}
