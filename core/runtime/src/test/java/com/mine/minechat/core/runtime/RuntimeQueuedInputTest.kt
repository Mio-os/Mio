package com.mine.minechat.core.runtime

import com.mine.minechat.core.domain.session.NewChat
import com.mine.minechat.core.domain.session.SendChat
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.kernel.RunState
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RuntimeQueuedInputTest {
    @Test
    fun `ordinary queued input starts once whether the parent finishes before or after admission`() = runTest {
        for (finishBeforeEnqueue in listOf(true, false)) {
            val f = Fixture(backgroundScope, answers("parent reply", "queued reply"))
            val parent = f.commands.submitExternal("s", parts("parent"))
            assertTrue(f.commands.busy("s"))
            if (finishBeforeEnqueue) {
                f.queries.awaitRun(parent)
                assertFalse(f.commands.busy("s"))
            } else {
                assertTrue(f.commands.enqueue("s", parts("withdrawn")))
                val id = f.runtime.kernel.inboxFor("s").pending.value.single().id
                assertTrue(f.commands.promote("s", id))
                assertTrue(f.commands.removePending("s", id))
            }
            assertTrue(f.commands.enqueue("s", parts("你好")))
            val pending = f.runtime.kernel.inboxFor("s").pending.value
            if (finishBeforeEnqueue) {
                assertTrue(f.commands.busy("s"))
                assertTrue(pending.isEmpty())
            } else {
                assertEquals("你好", pending.single().preview)
            }
            testScheduler.runCurrent()

            assertEquals(2, f.stream.calls)
            assertFalse(f.runtime.kernel.inboxFor("s").hasPending())
            val followup = f.runtime.kernel.runs().single { it.runId.value != parent }
            assertEquals(RunSource.USER, followup.source)
            assertEquals(RunState.COMPLETED, followup.state)
            assertEquals(listOf("parent", "你好"), f.userTexts())
        }
    }

    @Test
    fun `queued input waits for an earlier user send suspended in cold start`() = runTest {
        val f = Fixture(backgroundScope, answers("A reply", "B reply"))
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            f.send.send(SendChat("s", NewChat("a", "m"), parts("A"), "send-a", null))
        }
        assertFalse(first.isCompleted)
        assertEquals(0, f.stream.calls)
        assertTrue(f.commands.enqueue("s", parts("B")))
        testScheduler.runCurrent()

        assertTrue(first.await() is SendChatResult.Accepted)
        assertEquals(listOf("A", "B"), f.userTexts())
        assertEquals(2, f.stream.calls)
        val requests = f.stream.requests.map { request -> request.messages.flatMap { it.texts } }
        assertFalse("B" in requests.first())
        assertTrue("B" in requests.last())
        assertTrue(f.runtime.kernel.runs().all { it.source == RunSource.USER && it.state == RunState.COMPLETED })
        assertFalse(f.runtime.kernel.inboxFor("s").hasPending())
    }

    private fun Fixture.userTexts() = messages.rows.filter { it.role == ChatRole.User }
        .flatMap { row -> row.parts.filterIsInstance<ChatMessagePart.Text>().map { it.content } }
}
