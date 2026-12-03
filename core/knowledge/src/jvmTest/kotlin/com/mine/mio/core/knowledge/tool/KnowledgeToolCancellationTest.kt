package com.mine.mio.core.knowledge.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.KnowledgeIndexRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.KnowledgeBase
import com.mine.mio.core.model.KnowledgeSearchResult
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

// 验证 search_knowledge 不吞协程取消（CancellationException 必须继续上抛）。
class KnowledgeToolCancellationTest {

    @Test
    fun `search_knowledge 遇到 CancellationException 时重抛而非吞成错误文本`() {
        val kb = KnowledgeBase(id = "kb1", name = "测试库", embeddingModelId = "emb-1")
        val session = ChatSession(id = "s1", assistantId = "a1", title = "会话", config = SessionConfig(knowledgeBaseId = "kb1"))
        val assistant = Assistant(id = "a1", name = "助手", avatar = "", modelId = "")

        val sessions = proxyOf<SessionRepository> { method, _ ->
            when (method.name) {
                "getById" -> session
                "observeById" -> flowOf(session)
                else -> error("unused: ${method.name}")
            }
        }
        val assistants = proxyOf<AssistantRepository> { method, _ ->
            when (method.name) {
                "getById" -> assistant
                "assistantConfig" -> SessionConfig(knowledgeBaseId = "kb1")
                else -> error("unused: ${method.name}")
            }
        }
        val kbRepo = proxyOf<KnowledgeBaseRepository> { method, _ ->
            when (method.name) {
                "getById" -> kb
                else -> error("unused: ${method.name}")
            }
        }
        val indexRepo = proxyOf<KnowledgeIndexRepository> { method, _ ->
            when (method.name) {
                "search" -> throw CancellationException("cancelled by user")
                else -> error("unused: ${method.name}")
            }
        }
        val selection = ChatSelection(
            store = object : SelectionStore {
                override val modelId = MutableStateFlow("")
                override val assistantId = MutableStateFlow("a1")
                override val sessionId = MutableStateFlow("s1")
                override suspend fun setModelId(id: String) = Unit
                override suspend fun setAssistantId(id: String) = Unit
                override suspend fun setSessionId(id: String) = Unit
                override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
                override fun startupSnapshot() = StartupSnapshot()
                override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
            },
            sessionRepo = sessions,
        )
        val tool = KnowledgeTool(selection, assistants, sessions, kbRepo, indexRepo)
        val args = buildJsonObject { put("query", "测试查询") }
        val ctx = ToolCallContext(tool = tool, name = KnowledgeTool.TOOL_NAME, arguments = args, sessionId = "s1")

        assertThrows(CancellationException::class.java) {
            runBlocking { tool.invoke(args, ctx) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> proxyOf(
        crossinline handler: (method: java.lang.reflect.Method, args: Array<out Any?>?) -> Any?,
    ): T = java.lang.reflect.Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { _, method, args -> handler(method, args) } as T
}
