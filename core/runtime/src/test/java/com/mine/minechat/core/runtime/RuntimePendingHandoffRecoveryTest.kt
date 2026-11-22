package com.mine.minechat.core.runtime

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.session.NewChat
import com.mine.minechat.core.domain.session.SendChat
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.kernel.FileKernelStore
import com.mine.minechat.core.kernel.KernelStore
import com.mine.minechat.core.kernel.RunRecord
import com.mine.minechat.core.kernel.RunState
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.answers
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Companion.parts
import com.mine.minechat.core.runtime.AgentRuntimeFactoryTest.Fixture
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class RuntimePendingHandoffRecoveryTest {
    @Test
    fun `newly displayed C can immediately hand off to B before its first model request`() = runTest {
        val f = Fixture(backgroundScope, answers("B reply"))
        f.holdA()
        val a = f.send.send(SendChat("s", NewChat("a", "m"), parts("A"), "A")) as SendChatResult.Accepted
        runCurrent()
        assertTrue(f.commands.enqueue("s", parts("B")))
        assertTrue(f.commands.enqueue("s", parts("C")))
        val (b, c) = f.commands.pending("s").first().map { it.id }
        val selected = async(UnconfinedTestDispatcher(testScheduler), start = CoroutineStart.UNDISPATCHED) {
            val live = RuntimePresentation(f.runtime).live("s").first { it?.runId != null && it.runId != a.runId }
            val cRun = requireNotNull(live?.runId)
            assertFalse(f.commands.stopAndSendPending("s", a.runId, b))
            assertTrue(f.commands.stopAndSendPending("s", cRun, b))
            cRun
        }
        assertTrue(f.commands.stopAndSendPending("s", a.runId, c))
        runCurrent()
        assertTrue(selected.isCompleted)
        val cancelled = setOf(a.runId, selected.await())
        val runs = f.runtime.kernel.runs()
        assertEquals(cancelled, runs.filter { it.state == RunState.CANCELLED }.map { it.runId.value }.toSet())
        assertEquals(RunState.COMPLETED, runs.single { it.runId.value !in cancelled }.state)
        assertEquals(listOf("B"), f.stream.requests.single().messages.last().texts)
        assertEquals(listOf(parts("B")), f.messages.rows.filter { it.role == ChatRole.User }.map { it.parts })
        assertTrue(f.commands.pending("s").first().isEmpty())
    }

    @Test
    fun `Stop from the live observer holds C before admission and cancels it after admission`() = runTest {
        for (stopAtEndOfA in listOf(true, false)) {
            val f = Fixture(backgroundScope, answers("D reply", "B reply", "C reply"))
            f.holdA()
            val a = f.send.send(SendChat("s", NewChat("a", "m"), parts("A"), "A")) as SendChatResult.Accepted
            runCurrent()
            assertTrue(f.commands.enqueue("s", parts("B")))
            assertTrue(f.commands.enqueue("s", parts("C")))
            val (b, c) = f.commands.pending("s").first().map { it.id }
            val stop = async(UnconfinedTestDispatcher(testScheduler), start = CoroutineStart.UNDISPATCHED) {
                val view = RuntimePresentation(f.runtime).live("s").first { live ->
                    if (stopAtEndOfA) live == null else live?.runId != null && live.runId != a.runId
                }
                f.commands.stopSession("s")
                view?.runId
            }
            assertTrue(f.commands.stopAndSendPending("s", a.runId, c))
            runCurrent()
            assertTrue(stop.isCompleted)
            val stopped = stop.await()
            assertTrue(f.commands.held("s"))
            val runs = f.runtime.kernel.runs()
            val expectedRuns = if (stopAtEndOfA) setOf(a.runId) else setOf(a.runId, requireNotNull(stopped))
            assertEquals(expectedRuns, runs.map { it.runId.value }.toSet())
            assertTrue(runs.all { it.state == RunState.CANCELLED })
            assertEquals(0, f.stream.calls)
            assertEquals(if (stopAtEndOfA) listOf(b, c) else listOf(b), f.commands.pending("s").first().map { it.id })

            f.send.send(SendChat("s", NewChat("a", "m"), parts("D"), "D"))
            runCurrent()
            val expected = if (stopAtEndOfA) listOf("D", "B", "C") else listOf("D", "B")
            assertEquals(expected.map { parts(it) }, f.messages.rows.filter { it.role == ChatRole.User }.map { it.parts })
        }
    }

    @Test
    fun `on disk reservation recovers at its old position until admission is recorded`(@TempDir dir: File) = runTest {
        for (cut in CrashAfter.entries) {
            val folder = File(dir, cut.name)
            val io = UnconfinedTestDispatcher(testScheduler)
            val store = CutStore(FileKernelStore(folder, backgroundScope, io), cut)
            val first = Fixture(backgroundScope, answers("C reply", "B reply"), store = store)
            first.holdA()
            val a = first.send.send(SendChat("s", NewChat("a", "m"), parts("A"), "send-A")) as SendChatResult.Accepted
            runCurrent()
            assertTrue(first.commands.enqueue("s", parts("B")))
            assertTrue(first.commands.enqueue("s", parts("C")))
            val (b, c) = first.commands.pending("s").first().map { it.id }
            assertTrue(first.commands.stopAndSendPending("s", a.runId, c))
            runCurrent()
            assertTrue(store.cutReached)

            val snapshot = FileKernelStore(folder, backgroundScope, io).load()
            val pendingOnDisk = snapshot.inboxes.getValue("s")
            assertEquals(listOf(b, c), pendingOnDisk.map { it.id })
            val selectedRun = requireNotNull(pendingOnDisk.last().handoffRunId)
            val admitted = snapshot.runs.any { it.runId.value == selectedRun && it.handoffInputId == c && it.state == RunState.RUNNING }
            assertEquals(cut == CrashAfter.ADMISSION, admitted)

            val restored = Fixture(backgroundScope, answers("D reply", "B reply", "C reply"),
                store = FileKernelStore(folder, backgroundScope, io))
            restored.runtime.awaitReady()
            runCurrent()
            val expected = if (admitted) listOf("B") else listOf("B", "C")
            assertEquals(expected, restored.commands.pending("s").first().map { it.preview })
            assertEquals(0, restored.stream.calls)
            restored.send.send(SendChat("s", NewChat("a", "m"), parts("D"), "send-D"))
            runCurrent()
            val rows = restored.messages.rows.filter { it.role == ChatRole.User }.map { it.parts }
            assertEquals((listOf("D") + expected).map { parts(it) }, rows)
            assertEquals(rows.size, restored.stream.calls)
            assertFalse(restored.runtime.kernel.inboxFor("s").hasPending())
        }
    }

    private suspend fun Fixture.holdA() {
        val kernel = runtime.awaitReady()
        val executor = requireNotNull(kernel.executor)
        kernel.executor = TurnExecutor { request, listener ->
            if (request is TurnRequest.Send && request.input == parts("A")) awaitCancellation()
            executor.execute(request, listener)
        }
    }

    private enum class CrashAfter { RESERVATION, ADMISSION }

    // 只把真实调度器在断点前发出的写入交给 FileKernelStore，重启从这个磁盘前缀读取。
    private class CutStore(private val disk: KernelStore, private val cut: CrashAfter) : KernelStore by disk {
        var cutReached = false
            private set

        override fun saveInbox(sessionId: String, items: List<PendingInput>) {
            if (cutReached) return
            disk.saveInbox(sessionId, items)
            if (cut == CrashAfter.RESERVATION && items.any { it.handoffRunId != null }) cutReached = true
        }

        override suspend fun commitTerminal(record: RunRecord, reply: (suspend () -> Unit)?) {
            if (!cutReached) disk.commitTerminal(record, reply)
        }

        override fun saveRun(record: RunRecord) {
            if (cutReached) return
            disk.saveRun(record)
            if (cut == CrashAfter.ADMISSION && record.state == RunState.RUNNING && record.handoffInputId != null) cutReached = true
        }
    }
}
