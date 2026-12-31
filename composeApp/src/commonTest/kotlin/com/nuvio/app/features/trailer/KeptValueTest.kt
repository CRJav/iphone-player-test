package com.nuvio.app.features.trailer

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class KeptValueTest {
    private var time = 1_000_000L
    private var reads = 0
    private val kept = KeptValue<String>(keepMs = 1_000, freshMs = 100, now = { time })
    private val read: suspend () -> String = { "page ${++reads}" }

    @Test
    fun aValueIsReadOnceUntilItIsOld() = runTest {
        assertEquals("page 1", kept.get(read))
        time += 999
        assertEquals("page 1", kept.get(read))
        time += 1
        assertEquals("page 2", kept.get(read))
        // The clock was set back.
        time -= 500_000
        assertEquals("page 3", kept.get(read))
    }

    @Test
    fun whoAsksMeanwhileGetsTheSameOne() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow: suspend () -> String = {
            reads++
            gate.await()
            "page"
        }
        val answers = List(3) { async { kept.get(slow) } }
        runCurrent()
        gate.complete(Unit)
        assertEquals(listOf("page", "page", "page"), answers.map { it.await() })
        assertEquals(1, reads)
    }

    @Test
    fun theNextOneReadsWhenTheReaderIsCancelledOrFails() = runTest {
        val reader = launch { kept.get { CompletableDeferred<String>().await() } }
        runCurrent()
        val next = async { kept.get(read) }
        runCurrent()
        reader.cancel()
        assertEquals("page 1", next.await())
        time += 1_000
        assertFailsWith<IllegalStateException> { kept.get { error("no answer") } }
        assertEquals("page 2", kept.get(read))
    }

    @Test
    fun aFailureReadsOnceMoreForAllWhoHadTheOldOne() = runTest {
        val old = kept.get(read)
        time += 99
        assertNull(kept.replace(old, read), "too fresh to be the cause")
        time += 1
        assertEquals("page 2", kept.replace(old, read))
        assertEquals("page 2", kept.replace(old, read))
        assertEquals(2, reads)
    }

    @Test
    fun onlySomeAnswersAreAboutTheVideo() {
        assertTrue(isAnswerAboutVideo("OK"))
        assertTrue(isAnswerAboutVideo("UNPLAYABLE"))
        assertFalse(isAnswerAboutVideo("LOGIN_REQUIRED"))
        assertFalse(isAnswerAboutVideo(null))
    }
}
