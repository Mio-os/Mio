package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.KnowledgeIndexRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.AutomationAction
import kotlinx.coroutines.flow.flowOf
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.KnowledgeSearchHit
import com.mine.minechat.core.model.KnowledgeSearchResult
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.RunSource
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class BeforeRunKnowledgeActionTest {
    private val identity = TurnIdentity("session", runSource = RunSource.USER, rootSessionId = "session")
    private val requests = mutableListOf<ChatStreamRequest>()
    private val searches = mutableListOf<Pair<String, String>>()
    private val runs = mutableListOf<AutomationRun>()
    private var task: AutomationTask? = AutomationTask(
        "custom-task", "knowledge", "", anchorType = "GLOBAL", anchorId = "", action = AutomationAction.KNOWLEDGE_RETRIEVE,
    )
    private var base: KnowledgeBase? = KnowledgeBase("kb", "Docs", embeddingModelId = "embed")
    private var rewriteSucceeds = true
    private var cancelSearch = false
    private var hits = listOf(KnowledgeSearchHit("chunk", "source.md", "snippet", 1f))
    private val action = BeforeRunKnowledgeAction(
        tasks = object : AutomationRepository by unused() {
            override val tasks get() = flowOf(listOfNotNull(task))
            override suspend fun recordRun(run: AutomationRun) { runs += run }
        },
        bases = object : KnowledgeBaseRepository by unused() {
            override suspend fun getById(id: String) = base
        },
        index = object : KnowledgeIndexRepository by unused() {
            override suspend fun search(kbId: String, query: String): KnowledgeSearchResult {
                if (cancelSearch) throw CancellationException("cancelled")
                searches += kbId to query
                return KnowledgeSearchResult(hits)
            }
        },
        models = object : ModelRepository by unused() {
            override suspend fun getById(id: String) = ModelInfo(id, "wire-$id", id, "provider")
        },
        providers = object : ProviderRepository by unused() {
            override suspend fun getById(id: String) = Provider(id, id, ProviderType.entries.first())
        },
        streams = object : ChatStreamRepository {
            override fun stream(request: ChatStreamRequest) = if (rewriteSucceeds) {
                requests += request
                flowOf(ChatStreamEvent.TextDelta("rewritten"), ChatStreamEvent.Done())
            } else {
                requests += request
                flowOf(ChatStreamEvent.Failed("rewrite unavailable"))
            }
        },
    )

    @Test
    fun `empty or missing knowledge configuration never invokes either model or search`() = runBlocking {
        assertEquals("", action.retrieve(identity, "assistant", "", "session-model", "original"))
        base = null
        assertEquals("", retrieve())
        base = KnowledgeBase("kb", "Docs")
        assertEquals("", retrieve())
        task = task?.copy(enabled = false)
        base = KnowledgeBase("kb", "Docs", embeddingModelId = "embed")
        assertEquals("", retrieve())
        assertTrue(requests.isEmpty())
        assertTrue(searches.isEmpty())
    }

    @Test
    fun `rewrite uses the task model then the session model when the task model is empty`() = runBlocking {
        task = task?.copy(modelId = "task-model")
        assertTrue("source.md" in retrieve())
        task = task?.copy(modelId = "")
        retrieve()
        assertEquals(listOf("wire-task-model", "wire-session-model"), requests.map { it.modelId })
        assertEquals(listOf("kb" to "rewritten", "kb" to "rewritten"), searches)
        assertTrue(requests.all { it.tools.isEmpty() })
    }

    @Test
    fun `rewrite failure uses the original query and no hits yield empty data`() = runBlocking {
        rewriteSucceeds = false
        hits = emptyList()
        assertEquals("", retrieve())
        assertEquals(listOf("kb" to "original"), searches)
        assertEquals(AutomationRunStatus.SKIPPED, runs.single().status)
        assertEquals("custom-task", runs.single().taskId)
    }

    @Test
    fun `automated or out of scope runs never perform preflight`() = runBlocking {
        assertEquals("", action.retrieve(identity.copy(runSource = RunSource.SCHEDULE), "assistant", "kb", "model", "text"))
        assertEquals("", action.retrieve(identity.copy(rootSessionId = "parent"), "assistant", "kb", "model", "text"))
        task = task?.copy(anchorType = "ASSISTANT", anchorId = "other")
        assertEquals("", retrieve())
        assertTrue(requests.isEmpty())
        assertTrue(searches.isEmpty())
    }

    @Test
    fun `cancellation propagates without recording an artificial failure`() {
        cancelSearch = true
        assertThrows(CancellationException::class.java) { runBlocking { retrieve() } }
        assertTrue(runs.isEmpty())
    }

    private suspend fun retrieve() = action.retrieve(identity, "assistant", "kb", "session-model", "original")

    private inline fun <reified T : Any> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { _, method, _ -> error("Unexpected access to ${method.name}") } as T
}
