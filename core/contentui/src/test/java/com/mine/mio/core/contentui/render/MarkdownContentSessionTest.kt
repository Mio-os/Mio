package com.mine.mio.core.contentui.render

import com.mine.mio.core.contentui.ContentCompiler
import com.mine.mio.core.contentui.ContentInput
import com.mine.mio.core.contentui.ContentRequest
import com.mine.mio.core.contentui.ContentSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MarkdownContentSessionTest {
    @Test fun terminalCacheNeverSuppliesStreamingRepairAndCompletionStillUsesCanonicalSemantics() = runTest {
        val text = "<section"
        val terminal = parseToArtifactCached(text, false)
        val compiler = MarkdownContentCompiler(latex = false, eagerFirst = true)
        val request = ContentRequest(ContentInput("repair-document", text, false), 1, 1)
        assertNull(compiler.cached(request), "A cold lookup must not parse on the composition thread")
        val repaired = compiler.prepare(request)
        assertNotSame(terminal, repaired)
        assertTrue(repaired.blocks.isEmpty(), "The incomplete tag really is withheld while streaming")
        val completed = compiler.prepare(request.copy(input = request.input.copy(sourceFinished = true), revision = 2))
        assertEquals(terminal.blocks.map(::blockContentSignature), completed.blocks.map(::blockContentSignature))
        assertFalse(completed.blocks.isEmpty())
    }

    @Test fun hotCacheUpdatesUseTheNewRequestsVersionAndCannotBeOverwrittenByAnOlderWorker() = runTest {
        val release = CompletableDeferred<Unit>()
        val session = ContentSession(backgroundScope, object : ContentCompiler<String> {
            override fun cached(request: ContentRequest): String? = request.input.text.takeIf { it == "abc" }
            override suspend fun prepare(request: ContentRequest): String { release.await(); return request.input.text }
        }, StandardTestDispatcher(testScheduler))
        val old = session.update(ContentInput("doc", "a", false))
        runCurrent()
        val current = session.update(ContentInput("doc", "abc", true))
        assertTrue(current.revision > old.revision)
        assertEquals(current, session.state.value.committed?.request)
        release.complete(Unit); runCurrent()
        assertEquals("abc", session.state.value.committed?.value)
        assertTrue(session.state.value.finalPrepared)
        session.close()
    }

    @Test fun documentOwnerSurvivesRemountAndTerminalHandoffRequiresAnExactSourceAndOptionsMatch() = runTest {
        MarkdownDocumentOwners.clearForTest()
        val first = MarkdownDocumentOwners.get("first", false)
        val second = MarkdownDocumentOwners.get("second", false)
        val original = first.prepare(ContentRequest(ContentInput("first", "first body", false), 1, 1))
        second.prepare(ContentRequest(ContentInput("second", "second body", false), 1, 1))
        assertSame(first, MarkdownDocumentOwners.get("first", false))
        assertNull(first.prepareTerminalIfCurrent("second body", false))
        assertNull(first.prepareTerminalIfCurrent("first body", true))
        val finished = first.prepareTerminalIfCurrent("first body", false)!!
        assertSame(original, finished)
        assertEquals("first body", finished.sourceText)
        assertEquals("second body", second.prepareTerminalIfCurrent("second body", false)?.sourceText)
    }

    @Test fun cachedPreparationFailureIsReportedAndKeepsTheReadableDraft() = runTest {
        val session = ContentSession(backgroundScope, object : ContentCompiler<String> {
            override fun cached(request: ContentRequest): String? {
                if (request.input.text.length > 1) error("cache preparation failed")
                return request.input.text
            }
            override suspend fun prepare(request: ContentRequest): String = request.input.text
        }, StandardTestDispatcher(testScheduler))
        session.update(ContentInput("doc", "a", false))
        session.update(ContentInput("doc", "ab", false))
        assertEquals("a", session.state.value.committed?.value)
        assertNotNull(session.state.value.failure)
        assertFalse(session.state.value.finalPrepared)
        session.close()
    }
}
