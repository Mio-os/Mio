package com.mine.mio.core.runtime

import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.FakeAssistants
import com.mine.mio.core.kernel.FakeMessages
import com.mine.mio.core.kernel.FakeModels
import com.mine.mio.core.kernel.FakeSessions
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PluginAssistantDeletionAuditTest {
    @Test
    fun `deleting an assistant through host API cancels its active agent before removing sessions`() = runTest {
        val sessions = FakeSessions().apply { rows["s"] = ChatSession("s", "test", "a") }
        val storedAssistants = FakeAssistants().apply {
            rows["a"] = Assistant("a", "test", "", "model")
        }
        val assistants = object : AssistantRepository by storedAssistants {
            override suspend fun delete(id: String) {
                storedAssistants.delete(id)
                // The production SessionEntity assistant foreign key uses ON DELETE CASCADE.
                sessions.delete(sessions.rows.values.filter { it.assistantId == id }.map { it.id })
            }
        }
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val kernel = AgentKernel(backgroundScope).apply {
            executor = TurnExecutor { _, _ ->
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
        }
        val api = PluginHostApiImpl(sessions, assistants, FakeMessages(), FakeModels(), AgentRuntime(kernel))

        api.sendAgentMessage("bot", "s", PluginAgentSendInput("keep working"))
        testScheduler.runCurrent()
        assertTrue(started.isCompleted)
        assertTrue(api.agentStatus("s").running)

        assertTrue(api.deleteAssistant("a"))
        testScheduler.runCurrent()
        assertNull(assistants.getById("a"))
        assertNull(sessions.getById("s"))
        assertTrue(cancelled,
            "The actual AgentKernel executor is still running after the host API deleted its assistant and session")
    }
}
