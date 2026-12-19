package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.SubagentLiveBus
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.tools.ToolOutputSpillStore
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AgentBackgroundJobsCancellationTest {

    @Test
    fun `AgentBackgroundJobs start rethrows CancellationException without posting FAILED and releases slot`() = runBlocking {
        val postedEvents = CopyOnWriteArrayList<AgentEvent>()
        val eventBus = BackgroundResultSink { event -> postedEvents += event }
        val models = FakeModelRepository().apply {
            add(ModelInfo(id = "m1", wireId = "wire-1", name = "m1", providerId = "p1"))
        }
        val providers = FakeProviderRepository().apply {
            add(Provider(id = "p1", name = "p1", type = ProviderType.OpenAI, enabled = true))
        }
        var shouldCancelOnUpsert = true
        val baseSessions = FakeSessionRepository().apply {
            add(ChatSession(id = "s1", title = "parent", assistantId = "a1", modelId = "m1"))
        }
        val sessions = object : SessionRepository by baseSessions {
            override suspend fun createSession(
                session: ChatSession,
                initialize: (com.mine.mio.core.model.SessionConfig) -> com.mine.mio.core.model.SessionConfig,
            ): ChatSession {
                if (shouldCancelOnUpsert && session.parentSessionId != null) {
                    throw CancellationException("parent cancelled during openChild")
                }
                return baseSessions.createSession(session, initialize)
            }
        }
        val assistants = FakeAssistantRepository().apply {
            add(Assistant(id = "a1", name = "A1", avatar = ""))
        }
        val store = FakeSelectionStore().apply {
            snapshot = StartupSnapshot(assistantId = "a1", sessionId = "s1")
        }
        val turns = FakeTurnService()
        val jobs = AgentBackgroundJobs(
            AgentToolDeps(
                models = models,
                providers = providers,
                streams = FakeStreamRepository(),
                selection = ChatSelection(store, sessions),
                sessions = sessions,
                assistants = assistants,
                events = eventBus,
                live = SubagentLiveBus(),
                turns = turns,
            ),
        )

        assertThrows(CancellationException::class.java) {
            runBlocking {
                jobs.start(
                    task = "cancelled task",
                    title = "t",
                    sessionId = "s1",
                    assistantId = "a1",
                    modelId = "m1",
                    originMessageId = null,
                )
            }
        }
        assertTrue(postedEvents.isEmpty(), "协程取消不得误发 AgentEvent.Kind.FAILED：$postedEvents")

        // Verify concurrency slot was properly released after cancellation
        shouldCancelOnUpsert = false
        val outcome = jobs.start(
            task = "next task",
            title = "t2",
            sessionId = "s1",
            assistantId = "a1",
            modelId = "m1",
            originMessageId = null,
        )
        assertTrue(outcome is AgentBackgroundJobs.StartOutcome.Started, "取消后并发槽位必须释放：$outcome")
        assertEquals(1, turns.requests.size)
    }

    @Test
    fun `ToolOutputSpillStore rejects oversized spill file above 16 MiB without loading full file`(@TempDir tempDir: File) {
        val store = ToolOutputSpillStore(tempDir)
        val sessDir = File(tempDir, "sess-1").apply { mkdirs() }
        val hugeFile = File(sessDir, "huge_spill_001.log")
        RandomAccessFile(hugeFile, "rw").use { raf ->
            raf.setLength(ToolOutputSpillStore.MAX_READ_FILE_BYTES.toLong() + 4096L)
        }
        assertNull(store.read("sess-1", "huge_spill_001"))
    }
}
