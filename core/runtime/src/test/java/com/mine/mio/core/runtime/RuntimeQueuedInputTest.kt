package com.mine.mio.core.runtime

import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.kernel.FileKernelStore
import com.mine.mio.core.kernel.KernelSnapshot
import com.mine.mio.core.kernel.KernelStore
import com.mine.mio.core.kernel.RunState
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.mio.core.runtime.AgentRuntimeFactoryTest.Fixture
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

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
    fun `cold sends wait for the real inbox and preserve its earlier input`(@TempDir dir: File) = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val old = PendingInput("t1", PendingKind.TURN, "old", PromptMessage("user", listOf("old")), parts("old"))
        FileKernelStore(dir, backgroundScope, io).saveInbox("s", listOf(old))
        testScheduler.runCurrent()
        val disk = FileKernelStore(dir, backgroundScope, io)
        val reading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = object : KernelStore by disk {
            override suspend fun load(): KernelSnapshot {
                reading.complete(Unit)
                release.await()
                return disk.load()
            }
        }
        val f = Fixture(backgroundScope, answers("A reply", "old reply", "B reply"), store = store)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            f.send.send(SendChat("s", NewChat("a", "m"), parts("A"), "send-a", null))
        }
        reading.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { f.commands.enqueue("s", parts("B")) }
        testScheduler.runCurrent()
        assertFalse(second.isCompleted)
        assertEquals(listOf(old), FileKernelStore(dir, backgroundScope, io).load().inboxes.getValue("s"))
        assertEquals(0, f.stream.calls)

        release.complete(Unit)
        assertTrue(first.await() is SendChatResult.Accepted)
        assertTrue(second.await())
        testScheduler.runCurrent()
        assertEquals(1, f.loads)
        assertEquals(listOf("A", "old", "B"), f.userTexts())
        assertEquals(3, f.stream.calls)
        val requests = f.stream.requests.map { request -> request.messages.flatMap { it.texts } }
        assertFalse("B" in requests.first())
        assertFalse("old" in requests.first())
        assertTrue("old" in requests[1])
        assertFalse("B" in requests[1])
        assertTrue("B" in requests.last())
        assertTrue(f.runtime.kernel.runs().all { it.source == RunSource.USER && it.state == RunState.COMPLETED })
        assertFalse(f.runtime.kernel.inboxFor("s").hasPending())
    }

    @Test
    fun `editing creates branch without auto-sending and manual retry releases stop`() = runTest {
        val f = Fixture(backgroundScope, answers("stopped reply", "retried reply", "card reply"))
        f.stream.onRequest = { step ->
            if (step == 1) f.commands.stopSession("s")
        }
        val first = f.send.send(SendChat("s", NewChat("a", "m"), parts("初版消息"), "send-1", null)) as SendChatResult.Accepted
        testScheduler.runCurrent()
        assertEquals(RunState.CANCELLED, f.runtime.kernel.getRun(com.mine.mio.core.kernel.RunId(first.runId))?.state)
        assertTrue(f.commands.held("s"))
        assertFalse(f.commands.busy("s"))
        val firstUserId = f.messages.rows.single { it.role == ChatRole.User }.id

        // 编辑用户消息：原地更新正文，不自动发送、不派生分支
        f.commands.edit("s", firstUserId, "修改后消息")
        testScheduler.runCurrent()
        assertTrue(f.commands.held("s"))
        assertFalse(f.commands.busy("s"))
        assertEquals(1, f.stream.calls)
        val editedUser = f.messages.rows.single { it.role == ChatRole.User }
        assertEquals(firstUserId, editedUser.id)
        assertEquals(parts("修改后消息"), editedUser.parts)
        assertEquals(0, editedUser.versionIndex)

        // 手动点重试：解除停止态并立即发送
        val retryRun = f.commands.regenerate("s", editedUser.id, "retry-after-stop")
        testScheduler.runCurrent()
        assertTrue(retryRun != null)
        assertFalse(f.commands.held("s"))
        assertFalse(f.commands.busy("s"))
        assertEquals(2, f.stream.calls)
        assertEquals(parts("retried reply"), f.messages.rows.last().parts)

        // 停止后点击 A2UI 交互卡片：同样通过实时交互入口解挂发送
        f.commands.stopSession("s")
        assertTrue(f.commands.held("s"))
        f.commands.submitCard("s", "卡片动作")
        testScheduler.runCurrent()
        assertFalse(f.commands.held("s"))
        assertEquals(3, f.stream.calls)
        assertEquals(parts("card reply"), f.messages.rows.last().parts)
    }

    @Test
    fun `second stop while send is preparing rejects instead of overriding stop`() = runTest {
        val f = Fixture(backgroundScope, answers("should not send"))
        val gate = CompletableDeferred<Unit>()
        val original = f.sessions.rows.getValue("s")
        // 占位：等待 recover 期间二次停止
        val disk = object : KernelStore by KernelStore.Noop {
            override suspend fun load(): KernelSnapshot {
                gate.await()
                return KernelSnapshot(emptyList(), emptyMap())
            }
        }
        val f2 = Fixture(backgroundScope, answers("should not send"), store = disk)
        f2.sessions.rows["s"] = original
        val sendDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            f2.send.send(SendChat("s", NewChat("a", "m"), parts("待发消息"), "req-stop", null))
        }
        f2.commands.stopSession("s")
        gate.complete(Unit)
        val result = sendDeferred.await()
        testScheduler.runCurrent()
        assertTrue(result is SendChatResult.Rejected)
        assertTrue(f2.commands.held("s"))
        assertEquals(0, f2.stream.calls)
    }

    private fun Fixture.userTexts() = messages.rows.filter { it.role == ChatRole.User }
        .flatMap { row -> row.parts.filterIsInstance<ChatMessagePart.Text>().map { it.content } }
}
