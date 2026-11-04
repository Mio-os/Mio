package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.tool.McpConnectionState
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.KnowledgeBase
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.WorkEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * `feature:tools` 布局冒烟测试的**最小 fake 依赖集**。
 *
 * 为什么需要它：本模块 10 个页面里有 8 个的骨架包裹体是 `private`，唯一入口是
 * `XxxScreen(viewModel = koinViewModel(), ...)`。VM 是普通构造注入（`viewModel` 是带默认值的
 * 参数），所以**显式传一个用 fake 依赖构造的 VM 就能完全绕开 Koin**——
 * 不需要 startKoin、不需要 mockk、不需要数据库。
 *
 * 一律返回空值（空列表 / 空串 / 空 Map / 空 flow），符合「空数据构造」口径；
 * 个别页面在空数据下会 `return` 掉主体布局，那些用例自己传一份最小非空数据（见各测试）。
 */

// ---------- 工具目录 ----------

internal fun fakeTool(name: String, group: String): Tool = object : Tool {
    override val definition = ToolDefinition(
        name = name,
        description = "desc-$name",
        inputSchema = JsonObject(emptyMap()),
        source = ToolSource.LOCAL,
        group = group,
    )

    override suspend fun invoke(arguments: JsonObject): ToolResultContent = ToolResultContent("")
}

internal class FakeToolCatalog(private val tools: List<Tool> = emptyList()) : ToolCatalog {
    override fun all(): List<Tool> = tools
    override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
    override suspend fun refreshMCP(serverIds: List<String>) = Unit
}

// ---------- 助手 / 会话数据面 ----------

internal fun fakeAssistant(id: String = "a1"): Assistant = Assistant(
    id = id,
    name = "测试助手",
    avatar = "",
    systemPrompt = "",
    modelId = "",
)

internal class FakeAssistantRepository(
    assistants: List<Assistant> = emptyList(),
) : AssistantRepository {
    override val assistants = MutableStateFlow(assistants)
    override fun assistantsSnapshot(): List<Assistant> = assistants.value
    override suspend fun assistantsNow(): List<Assistant> = assistants.value
    override suspend fun getById(id: String): Assistant? =
        assistants.value.firstOrNull { it.id == id }

    override suspend fun upsert(assistant: Assistant) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun copy(id: String): Assistant? = null
}

internal class FakeSessionRepository : SessionRepository {
    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> =
        flowOf(emptyList())

    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> =
        flowOf(emptyList())

    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()

    override suspend fun getById(id: String): ChatSession? = null
    override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
    override suspend fun upsert(session: ChatSession) = Unit
    override suspend fun updateConfig(
        sessionId: String,
        transform: (SessionConfig?) -> SessionConfig,
    ) = Unit

    override suspend fun delete(id: String) = Unit
    override suspend fun delete(ids: List<String>) = Unit
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) = Unit
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

internal class FakeSelectionStore : SelectionStore {
    override val modelId: Flow<String> = flowOf("")
    override val assistantId: Flow<String> = flowOf("")
    override val sessionId: Flow<String> = flowOf("")
    override suspend fun setModelId(id: String) = Unit
    override suspend fun setAssistantId(id: String) = Unit
    override suspend fun setSessionId(id: String) = Unit
    override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
    override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
    override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
}

/** 会话级两页（SessionLocalTools / SessionMcpTools）共用的「当前选中」空态实例。 */
internal fun fakeSelection(): ChatSelection = ChatSelection(FakeSelectionStore(), FakeSessionRepository())

// ---------- 知识库 / 工作环境 / 模型（绑定弹窗选项，一律空） ----------

internal class FakeKnowledgeBaseRepository : KnowledgeBaseRepository {
    override val knowledgeBases = MutableStateFlow<List<KnowledgeBase>>(emptyList())
    override suspend fun getById(id: String): KnowledgeBase? = null
    override suspend fun upsert(knowledgeBase: KnowledgeBase) = Unit
    override suspend fun delete(id: String) = Unit
}

internal class FakeWorkEnvRepository : WorkEnvRepository {
    override val workEnvs = MutableStateFlow<List<WorkEnv>>(emptyList())
    override suspend fun getById(id: String): WorkEnv? = null
    override suspend fun create(name: String): WorkEnv = WorkEnv(id = "env1", name = name)
    override suspend fun rename(id: String, name: String) = Unit
    override suspend fun delete(id: String) = Unit
}

internal class FakeModelRepository : ModelRepository {
    override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
    override fun modelsSnapshot(): List<ModelInfo> = emptyList()
    override suspend fun getById(id: String): ModelInfo? = null
    override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
    override suspend fun upsert(model: ModelInfo) = Unit
    override suspend fun delete(id: String) = Unit
}

// ---------- MCP ----------

internal fun fakeMcpServer(
    id: String = "1",
    name: String = "文件系统",
    enabled: Boolean = true,
): McpServer = McpServer(id = id, name = name, enabled = enabled)

internal class FakeMcpServerRepository(
    servers: List<McpServer> = emptyList(),
) : McpServerRepository {
    override val servers = MutableStateFlow(servers)
    override suspend fun getById(id: String): McpServer? =
        servers.value.firstOrNull { it.id == id }

    override suspend fun upsert(server: McpServer) = Unit
    override suspend fun delete(id: String) = Unit
}

internal class FakeMcpToolRegistry : McpToolRegistry {
    override val connectionStates =
        MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())

    override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
    override fun cachedTools(): List<Tool> = emptyList()
    override fun cachedToolCounts(): Map<String, Int> = emptyMap()
    override suspend fun check(server: McpServer) = Unit
    override fun invalidate(serverId: String) = Unit
}

// ---------- 工具级配置 ----------

internal class FakeToolDescriptionRepository : ToolDescriptionRepository {
    override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
    override suspend fun setOverride(toolName: String, description: String) {
        overrides.value = overrides.value + (toolName to description)
    }
}

internal class FakeToolSettingsRepository : ToolSettingsRepository {
    override val hanimeCookie = MutableStateFlow("")
    override suspend fun setHanimeCookie(cookie: String) {
        hanimeCookie.value = cookie
    }

    override val mcpLongTaskServerIds = MutableStateFlow<Set<String>>(emptySet())
    override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit

    /** #67：null = 未设置（缺省全组入池 / 默认常驻名录）；测试可显式置集合。 */
    override val pooledLocalGroups = MutableStateFlow<Set<String>?>(null)
    override suspend fun setPooledLocalGroups(groups: Set<String>) {
        pooledLocalGroups.value = groups
    }

    override val residentToolNames = MutableStateFlow<Set<String>?>(null)
    override suspend fun setResidentToolNames(names: Set<String>) {
        residentToolNames.value = names
    }
}

// ---------- 测试脚手架 ----------

/**
 * 把 `Dispatchers.Main` 换成 [UnconfinedTestDispatcher]：本模块页面的 VM 全部在构造期/`load()`
 * 里用 `viewModelScope`（`stateIn`）铺数据，纯 JVM 测试没有可用的主调度器。unconfined 让这些
 * 协程同步跑完 ⇒ **首帧就带着 fake 数据进组合**，`waitForIdle` 只需收 Compose 自己的尾。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    private val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}