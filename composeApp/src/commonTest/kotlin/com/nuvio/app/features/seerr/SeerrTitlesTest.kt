package com.nuvio.app.features.seerr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SeerrTitlesTest {
    private val key = SeerrKey(profileId = 1, tmdbId = 7, isSeries = false)
    private var now = 0L
    private var asked = 0
    private val sent = mutableListOf<SeerrSend>()
    private var reply: suspend () -> SeerrReply = { SeerrReply.Known(SeerrStatus()) }
    private var outcome: suspend () -> SeerrSent = { SeerrSent.SENT }

    private fun TestScope.titles() = SeerrTitles(
        scope = this,
        nowMs = { now },
        ask = { asked++; reply() },
        send = { _, send -> sent += send; outcome() },
    )

    private fun SeerrTitles.state() = states.value.getValue(key)

    @Test
    fun asksOncePerPageAndKeepsTheAnswer() = runTest {
        val titles = titles()
        titles.open(key)
        titles.open(key)
        runCurrent()
        titles.open(key)
        runCurrent()
        assertEquals(1, asked)
        now += SEERR_KEEP_MS
        titles.open(key)
        runCurrent()
        assertEquals(2, asked)
    }

    @Test
    fun secondPressWhileOneRunsDoesNothing() = runTest {
        val titles = titles()
        val gate = CompletableDeferred<Unit>()
        reply = { gate.await(); SeerrReply.Known(SeerrStatus()) }
        launch { titles.request(key, rest = false) }
        launch { titles.request(key, rest = false) }
        runCurrent()
        assertTrue(titles.state().checking)
        gate.complete(Unit)
        runCurrent()
        titles.request(key, rest = false)
        // The press after it asks again, and may send again only because this fake Seerr has forgotten the first one.
        assertEquals(2, asked)
        assertEquals(2, sent.size)
    }

    @Test
    fun sendsNothingWithoutAFreshAnswerThatAllowsIt() = runTest {
        val titles = titles()
        reply = { SeerrReply.Failed }
        titles.request(key, rest = false)
        assertTrue(titles.state().unreachable)
        reply = { SeerrReply.SignedOut }
        titles.request(key, rest = false)
        reply = { SeerrReply.Known(SeerrStatus(status4k = SeerrAvailability.PROCESSING)) }
        titles.request(key, rest = false)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun leavingDuringTheCheckSendsNothing() = runTest {
        val titles = titles()
        val gate = CompletableDeferred<Unit>()
        reply = { gate.await(); SeerrReply.Known(SeerrStatus()) }
        val press = launch { titles.request(key, rest = false) }
        runCurrent()
        press.cancel()
        gate.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), sent)
        assertEquals(false, titles.state().checking)
    }

    @Test
    fun leavingWhileSendingStillLearnsTheOutcome() = runTest {
        val titles = titles()
        val gate = CompletableDeferred<Unit>()
        outcome = { gate.await(); SeerrSent.SENT }
        val press = launch { titles.request(key, rest = false) }
        runCurrent()
        press.cancel()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, sent.size)
        assertEquals(SeerrView.Single(SeerrButton.Waiting), seerrView(titles.state().title!!, isSeries = false))
    }

    @Test
    fun unknownOutcomeIsNotSentAgain() = runTest {
        val titles = titles()
        outcome = { SeerrSent.UNKNOWN }
        titles.request(key, rest = false)
        assertTrue(titles.state().unreachable)
        assertNull(titles.state().title)
        titles.refresh(key)
        runCurrent()
        assertEquals(1, sent.size)
    }

    @Test
    fun anAnswerForTheLastProfileIsDropped() = runTest {
        val titles = titles()
        val gate = CompletableDeferred<Unit>()
        reply = { gate.await(); SeerrReply.Known(SeerrStatus()) }
        launch { titles.request(key, rest = false) }
        runCurrent()
        titles.clear()
        gate.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), sent)
        assertTrue(titles.states.value.isEmpty())
    }

    @Test
    fun aRefusedSessionShowsOnlyWhereItHappened() = runTest {
        val titles = titles()
        val other = key.copy(tmdbId = 8)
        titles.open(other)
        runCurrent()
        reply = { SeerrReply.SignedOut }
        titles.open(key)
        runCurrent()
        assertEquals(mapOf(key to SeerrTitleState(signedOut = true)), titles.states.value)
        // Signed in again: the page asks, and the title isn't held up.
        titles.clear()
        reply = { SeerrReply.Known(SeerrStatus()) }
        titles.open(key)
        runCurrent()
        assertEquals(SeerrStatus(), titles.state().title)
    }

    @Test
    fun aRefusedSessionWhileSendingOrPollingShowsToo() = runTest {
        val titles = titles()
        outcome = { SeerrSent.SIGNED_OUT }
        titles.request(key, rest = false)
        assertTrue(titles.state().signedOut)
        titles.clear()
        reply = { SeerrReply.SignedOut }
        assertTrue(titles.poll(key))
        assertTrue(titles.state().signedOut)
    }

    @Test
    fun aStaleRefusalStoresNothing() = runTest {
        val titles = titles()
        val gate = CompletableDeferred<Unit>()
        reply = { gate.await(); SeerrReply.SignedOut }
        titles.open(key)
        runCurrent()
        titles.clear()
        gate.complete(Unit)
        runCurrent()
        assertTrue(titles.states.value.isEmpty())
    }

    @Test
    fun anOldQuestionDoesNotHoldUpTheNewSession() = runTest {
        val titles = titles()
        val gate = CompletableDeferred<Unit>()
        reply = { gate.await(); SeerrReply.Failed }
        titles.open(key)
        runCurrent()
        titles.clear()
        reply = { SeerrReply.Known(SeerrStatus()) }
        titles.open(key)
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(SeerrTitleState(title = SeerrStatus(), askedAtMs = now), titles.state())
        assertEquals(2, asked)
    }
}
