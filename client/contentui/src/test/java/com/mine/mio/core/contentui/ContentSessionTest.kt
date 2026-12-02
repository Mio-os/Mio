package com.mine.mio.core.contentui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContentSessionTest {
    @Test fun preparingAnAppendKeepsTheCommittedContent() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> { request ->
            if (request.input.text.length > 1) release.await()
            request.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "a", false))
        runCurrent()
        session.update(ContentInput("body", "ab", false))
        runCurrent()
        assertEquals("a", session.state.value.committed?.value)
        assertTrue(session.state.value.isPreparing)
        release.complete(Unit)
        runCurrent()
        assertEquals("ab", session.state.value.committed?.value)
        session.close()
    }

    @Test fun newAppendsCannotStarveALegalInFlightPrefix() = runTest {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> { request ->
            if (request.input.text == "a") first.await() else second.await()
            request.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "a", false))
        runCurrent()
        repeat(100) { session.update(ContentInput("body", "a" + "b".repeat(it + 1), false)) }
        first.complete(Unit)
        runCurrent()
        assertEquals("a", session.state.value.committed?.value)
        second.complete(Unit)
        runCurrent()
        assertEquals(101, session.state.value.committed?.value?.length)
        session.close()
    }

    @Test fun anOldDocumentCannotCommitIntoANewDocument() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> { request ->
            if (request.input.documentKey == "old") release.await()
            request.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("old", "old text"))
        runCurrent()
        session.update(ContentInput("new", "new text"))
        assertNull(session.state.value.committed)
        release.complete(Unit)
        runCurrent()
        assertEquals("new text", session.state.value.committed?.value)
        session.close()
    }

    @Test fun editingTheSameDocumentRejectsTheOldCompilation() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> { request ->
            if (request.input.text == "original") release.await()
            request.input.text
        }, StandardTestDispatcher(testScheduler))
        val old = session.update(ContentInput("body", "original", false))
        runCurrent()
        val edited = session.update(ContentInput("body", "replacement", false))
        assertTrue(edited.epoch > old.epoch)
        release.complete(Unit)
        runCurrent()
        assertEquals("replacement", session.state.value.committed?.value)
        session.close()
    }

    @Test fun sameTextStillCompilesTheFinalModeAndRetainsTheDraft() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> { request ->
            if (request.input.sourceFinished) { release.await(); "canonical" } else "repaired"
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "**open", false))
        runCurrent()
        session.update(ContentInput("body", "**open", true))
        runCurrent()
        assertEquals("repaired", session.state.value.committed?.value)
        assertFalse(session.state.value.finalPrepared)
        release.complete(Unit)
        runCurrent()
        assertEquals("canonical", session.state.value.committed?.value)
        assertTrue(session.state.value.finalPrepared)
        session.close()
    }

    @Test fun unchangedInputIsNotPreparedAgain() = runTest {
        var calls = 0
        val session = ContentSession(backgroundScope, ContentCompiler<String> { calls++; it.input.text },
            StandardTestDispatcher(testScheduler))
        val input = ContentInput("body", "same")
        val first = session.update(input)
        runCurrent()
        repeat(20) { assertSame(first, session.update(input.copy())) }
        runCurrent()
        assertEquals(1, calls)
        session.close()
    }

    @Test fun configurationChangeRejectsThePreviousPreparation() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> { request ->
            if (request.input.configurationKey == "old") release.await()
            request.input.configurationKey
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "same", configurationKey = "old"))
        runCurrent()
        session.update(ContentInput("body", "same", configurationKey = "new"))
        release.complete(Unit)
        runCurrent()
        assertEquals("new", session.state.value.committed?.value)
        session.close()
    }

    @Test fun elapsedTimeCannotTurnPendingFinalContentIntoPreparedContent() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, ContentCompiler<String> {
            release.await(); it.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "final source", true))
        runCurrent()
        advanceTimeBy(600)
        runCurrent()
        assertFalse(session.state.value.finalPrepared)
        release.complete(Unit)
        runCurrent()
        assertTrue(session.state.value.finalPrepared)
        session.close()
    }

    @Test fun preparationFailureIsObservableAndDoesNotClearReadableContent() = runTest {
        val session = ContentSession(backgroundScope, ContentCompiler<String> {
            if (it.input.text == "bad") error("prepare failed") else it.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "readable"))
        runCurrent()
        session.update(ContentInput("body", "bad"))
        runCurrent()
        assertEquals("readable", session.state.value.committed?.value)
        assertEquals("prepare failed", session.state.value.failure?.cause?.message)
        assertFalse(session.state.value.finalPrepared)
        session.update(ContentInput("body", "recovered"))
        runCurrent()
        assertEquals("recovered", session.state.value.committed?.value)
        assertNull(session.state.value.failure)
        session.close()
    }

    @Test fun closingTheDisplayCancelsItsPendingPreparation() = runTest {
        val release = CompletableDeferred<Unit>()
        var completed = false
        val session = ContentSession(backgroundScope, ContentCompiler<String> {
            release.await(); completed = true; it.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("body", "pending"))
        runCurrent()
        session.close()
        release.complete(Unit)
        advanceUntilIdle()
        assertFalse(completed)
        assertNull(session.state.value.committed)
        assertThrows(IllegalStateException::class.java) { session.update(ContentInput("body", "closed")) }
    }
}
