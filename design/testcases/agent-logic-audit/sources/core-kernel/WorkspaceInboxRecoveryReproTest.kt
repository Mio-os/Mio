package com.mine.mio.core.kernel

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceInboxRecoveryReproTest {
    @Test
    fun `cold recovered workspace completion is discarded when binding changes`(@TempDir dir: File) = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val first = AgentKernel(backgroundScope, FileKernelStore(dir, backgroundScope, io)).apply {
            executor = TurnExecutor { _, _ -> error("Stopped session must not execute") }
        }
        first.recover()
        first.stopSession("s")
        first.submitWorkspaceEvent(TurnRequest.Send(
            "s", listOf(ChatMessagePart.Text("result from old workspace")), RunSource.JOB,
            workspaceBindingId = "old-binding",
        ))
        runCurrent()

        val executed = mutableListOf<TurnRequest>()
        val recovered = AgentKernel(backgroundScope, FileKernelStore(dir, backgroundScope, io)).apply {
            executor = TurnExecutor { request, _ -> executed += request }
        }
        recovered.recover()
        recovered.withSessionSuspended(setOf("s"), staleBindingFilter = { "new-binding" }) {}
        recovered.resumeSession("s")
        runCurrent()

        assertTrue(executed.isEmpty(), "Old workspace results must not wake a run against the new workspace")
        assertEquals(0, recovered.inboxFor("s").pending.value.size)
    }
}
