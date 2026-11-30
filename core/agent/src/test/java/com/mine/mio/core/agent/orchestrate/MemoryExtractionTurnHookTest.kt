package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.HookExecutionMode
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.prompt.preset.MemoryPresets
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.tool.MEMORY_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.MEMORY_PRESET_ID
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionTimeline
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.UserProfile
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MemoryExtractionTurnHookTest {

    private class FakePort : MemoryExtractionPort {
        val cursors = mutableMapOf<String, String>()
        var batches = 0
        var lastWindowIds: List<String> = emptyList()
        var committed = 0

        override suspend fun getCursor(sessionId: String): String? = cursors[sessionId]
        override suspend fun setCursor(sessionId: String, messageId: String, timestamp: Long) {
            cursors[sessionId] = messageId
        }
        override suspend fun clearCursor(sessionId: String) {
            cursors.remove(sessionId)
        }
        override suspend fun forgottenSources(sessionId: String): Set<String> = emptySet()
        override suspend fun sweepExpired(cutoff: Long) = Unit
        override suspend fun <T> runBatch(
            batchId: String,
            sessionId: String,
            assistantId: String,
            messages: List<ChatMessage>,
            shouldCommit: (T) -> Boolean,
            block: suspend () -> T,
        ): T {
            batches++
            lastWindowIds = messages.map { it.id }
            val result = block()
            if (shouldCommit(result)) committed++
            return result
        }
    }

    private fun buildHook(
        sessionConfig: SessionConfig,
        timeline: List<ChatMessage>,
        preset: TavernPreset? = MemoryPresets.createConversation().copy(id = MEMORY_PRESET_ID),
        port: FakePort = FakePort(),
        requests: MutableList<ChatStreamRequest> = mutableListOf(),
        dispatchedTools: MutableList<String> = mutableListOf(),
        streamHandler: (ChatStreamRequest) -> List<ChatStreamEvent> = { listOf(ChatStreamEvent.TextDelta("ok"), ChatStreamEvent.Done()) },
    ): MemoryExtractionTurnHook {
        val session = ChatSession("s1", "主会话", "a1", modelId = "m-chat", config = sessionConfig)
        val assistant = Assistant("a1", "Mio", "", modelId = "m-chat")
        val chatModel = ModelInfo(id = "m-chat", wireId = "gpt-chat", name = "Chat", providerId = "p1", providerName = "OpenAI")
        val extractModel = ModelInfo(id = "m-fast", wireId = "gpt-fast", name = "Fast", providerId = "p1", providerName = "OpenAI")
        val provider = Provider("p1", "OpenAI", ProviderType.OpenAI, baseUrl = "https://api.example.com", enabled = true)
        val memoryReadTool = object : Tool {
            override val definition = ToolDefinition("memory_read", "read", JsonObject(emptyMap()), ToolSource.LOCAL, group = MEMORY_TOOL_ID)
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("empty")
        }
        val presetRepo = object : PresetRepository by unused() {
            override suspend fun getById(id: String): TavernPreset? = preset?.takeIf { it.id == id }
        }
        val modelRepo = object : ModelRepository by unused() {
            override suspend fun getById(id: String): ModelInfo? = when (id) {
                "m-chat" -> chatModel
                "m-fast" -> extractModel
                else -> null
            }
        }
        val settingsRepo = object : SettingsRepository by unused() {
            override val userProfile = flowOf(UserProfile(name = "User"))
        }
        val memoryRepo = object : MemoryRepository by unused() {
            override suspend fun getFiles(scope: com.mine.mio.core.model.MemoryScope) = emptyList<com.mine.mio.core.model.MemoryFile>()
        }
        val worldBookRepo = object : WorldBookRepository by unused() {
            override val globalWorldBooks = flowOf(emptyList<com.mine.mio.core.model.WorldBook>())
            override suspend fun getByIds(ids: List<String>) = emptyList<com.mine.mio.core.model.WorldBook>()
            override suspend fun getPrivateForAssistant(assistantId: String) = emptyList<com.mine.mio.core.model.WorldBook>()
        }
        val regexRepo = object : RegexRepository by unused() {
            override val globalScripts = flowOf(emptyList<com.mine.mio.core.model.RegexScript>())
            override suspend fun getByPreset(presetId: String) = emptyList<com.mine.mio.core.model.RegexScript>()
            override suspend fun getByIds(ids: List<String>) = emptyList<com.mine.mio.core.model.RegexScript>()
            override suspend fun getPrivateForAssistant(assistantId: String) = emptyList<com.mine.mio.core.model.RegexScript>()
            override suspend fun getByGroups(groupIds: List<String>, assistantId: String?) = emptyList<com.mine.mio.core.model.RegexScript>()
        }
        val assembler = ChatPromptAssembler(
            presetRepo = presetRepo,
            worldBookRepo = worldBookRepo,
            regexRepo = regexRepo,
            settingsRepo = settingsRepo,
            modelRepo = modelRepo,
            memoryRepo = memoryRepo,
            skillRepo = null,
        )
        val streamRepo = object : ChatStreamRepository by unused() {
            override fun stream(request: ChatStreamRequest) = flowOf(*streamHandler(request).also { requests += request }.toTypedArray())
        }
        val catalog = object : ToolCatalog {
            override fun all() = listOf(memoryReadTool)
            override fun findByName(name: String) = memoryReadTool.takeIf { it.definition.name == name }
            override suspend fun refreshMCP(serverIds: List<String>) = Unit
        }
        val dispatcher = object : ToolDispatcher {
            override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?): ToolResultContent {
                dispatchedTools += name
                return ToolResultContent("ok")
            }
        }
        val descRepo = object : ToolDescriptionRepository by unused() {
            override val overrides = flowOf(emptyMap<String, String>())
        }
        val mcpRepo = object : McpServerRepository by unused() {
            override val servers = flowOf(emptyList<com.mine.mio.core.model.McpServer>())
        }
        return MemoryExtractionTurnHook(
            sessions = object : SessionRepository by unused() {
                override suspend fun getById(id: String) = session.takeIf { it.id == id }
            },
            assistants = object : AssistantRepository by unused() {
                override suspend fun getById(id: String) = assistant.takeIf { it.id == id }
            },
            messages = object : MessageRepository by unused() {
                override suspend fun automationBranch(sessionId: String, replyId: String) = timeline
                override suspend fun getTimeline(sessionId: String) = SessionTimeline(timeline, emptyMap())
            },
            models = modelRepo,
            providers = object : ProviderRepository by unused() {
                override suspend fun getById(id: String) = provider.takeIf { it.id == id }
            },
            presets = presetRepo,
            streams = streamRepo,
            assembler = assembler,
            catalog = lazyOf(catalog),
            dispatcher = lazyOf(dispatcher),
            descriptions = descRepo,
            servers = mcpRepo,
            reveals = ToolRevealRegistry(),
            memoryPort = port,
        )
    }

    private fun turn(idx: Int, userText: String): List<ChatMessage> = listOf(
        ChatMessage("u$idx", ChatRole.User, listOf(ChatMessagePart.Text(userText)), createdAt = idx * 10L),
        ChatMessage("r$idx", ChatRole.Assistant, listOf(ChatMessagePart.Text("答复$idx")), parentId = "u$idx", createdAt = idx * 10L + 1, finishedAt = idx * 10L + 2),
    )

    @Test
    fun `开关关闭时不发起任何提取请求`() = runBlocking {
        val requests = mutableListOf<ChatStreamRequest>()
        val port = FakePort()
        val hook = buildHook(SessionConfig(memoryAutoExtract = false), turn(1, "记住我喜欢黑咖啡"), port = port, requests = requests)
        assertEquals(HookExecutionMode.BACKGROUND, hook.committedExecutionMode)
        hook.onTurnCommittedAsync(TurnCommittedContext("s1", "r1", emptyList(), RunSource.USER, RunContext.user("s1")))
        assertTrue(requests.isEmpty())
        assertEquals(0, port.batches)
    }

    @Test
    fun `本轮已主动调用记忆写工具则跳过提取并前推游标`() = runBlocking {
        val requests = mutableListOf<ChatStreamRequest>()
        val port = FakePort()
        val hook = buildHook(SessionConfig(memoryAutoExtract = true), turn(1, "记住我喜欢黑咖啡"), port = port, requests = requests)
        hook.onTurnCommittedAsync(
            TurnCommittedContext(
                sessionId = "s1",
                replyId = "r1",
                parts = listOf(ChatMessagePart.Tool("memory_write", "ok")),
                source = RunSource.USER,
                context = RunContext.user("s1"),
            ),
        )
        assertTrue(requests.isEmpty())
        assertEquals("r1", port.cursors["s1"])
    }

    @Test
    fun `预设缺失时绝不硬编码兜底提示词而是直接跳过`() = runBlocking {
        val requests = mutableListOf<ChatStreamRequest>()
        val port = FakePort()
        val hook = buildHook(SessionConfig(memoryAutoExtract = true, memoryExtractPresetId = "missing"), turn(1, "我住在上海浦东"), preset = null, port = port, requests = requests)
        hook.onTurnCommittedAsync(TurnCommittedContext("s1", "r1", emptyList(), RunSource.USER, RunContext.user("s1")))
        assertTrue(requests.isEmpty())
        assertEquals(0, port.batches)
    }

    @Test
    fun `按游标增量提取并严格使用绑定预设与指定提取模型`() = runBlocking {
        val requests = mutableListOf<ChatStreamRequest>()
        val tools = mutableListOf<String>()
        val port = FakePort().apply { cursors["s1"] = "r1" }
        val timeline = turn(1, "旧对话已提取过") + turn(2, "我平时用 Kotlin 写 Android 项目")
        var step = 0
        val hook = buildHook(
            sessionConfig = SessionConfig(
                memoryAutoExtract = true,
                memoryExtractModelId = "m-fast",
                memoryExtractPresetId = MEMORY_PRESET_ID,
            ),
            timeline = timeline,
            port = port,
            requests = requests,
            dispatchedTools = tools,
            streamHandler = {
                step++
                if (step == 1) {
                    listOf(
                        ChatStreamEvent.ToolCalls(listOf(ToolCall("tc1", "memory_read", JsonObject(emptyMap())))),
                        ChatStreamEvent.Done(),
                    )
                } else {
                    listOf(ChatStreamEvent.TextDelta("已整理"), ChatStreamEvent.Done())
                }
            },
        )
        hook.onTurnCommittedAsync(TurnCommittedContext("s1", "r2", emptyList(), RunSource.USER, RunContext.user("s1")))

        assertEquals(1, port.batches)
        assertEquals(1, port.committed)
        assertEquals(listOf("u2", "r2"), port.lastWindowIds)
        assertEquals("r2", port.cursors["s1"])
        assertEquals(listOf("memory_read"), tools)
        assertTrue(requests.isNotEmpty())
        assertEquals("gpt-fast", requests.first().modelId)
        assertTrue(requests.first().messages.flatMap { it.texts }.any { "数据边界" in it })
    }

    private inline fun <reified T> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T
}
