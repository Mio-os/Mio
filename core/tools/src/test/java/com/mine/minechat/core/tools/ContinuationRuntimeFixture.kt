package com.mine.minechat.core.tools

import com.mine.minechat.core.agent.orchestrate.*
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.domain.session.TurnPresenter
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.tool.*
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.model.*
import com.mine.minechat.core.tools.local.*
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

// 真调度、管线、声明和权限服务，仅仓库及模型网络用内存装具。
internal class ContinuationRuntimeFixture(scope: CoroutineScope, questions: QuestionBus? = null) {
    val config = SessionConfig(chatModelId = "m", localTools = listOf("test"))
    val sessions = FakeSessionRepository().apply { add(ChatSession("s", "main", assistantId = "a", config = config)) }
    val assistants = FakeAssistantRepository().apply { add(Assistant("a", "test", "", modelId = "m")) }
    val models = FakeModelRepository().apply { add(ModelInfo(id = "m", name = "model", wireId = "model", providerId = "p")) }
    val providers = FakeProviderRepository().apply { add(Provider("p", "provider", ProviderType.OpenAI)) }
    val stream = FakeStreamRepository()
    val rows = mutableListOf<ChatMessage>()
    val callContexts = mutableListOf<ToolCallContext>()
    val called = mutableListOf<String>()
    val planned = MutableStateFlow(emptySet<String>())
    val permissions = SessionPermissionController(object : SessionPermissionStore {
        override val planned = this@ContinuationRuntimeFixture.planned
        override suspend fun setPlanned(sessionId: String, planned: Boolean) {
            this.planned.value = if (planned) this.planned.value + sessionId else this.planned.value - sessionId
        }
        override suspend fun retainSessions(sessionIds: Set<String>) { planned.value = planned.value.intersect(sessionIds) }
    }, object : PermissionEnvironmentSource {
        override fun observe(sessionId: String) = flowOf(PermissionEnvironment())
        override suspend fun get(sessionId: String) = PermissionEnvironment()
    }, sessions, scope, questions = questions)
    val todos = TodoListStore()
    val todoTool = TodoWriteTool(todos, com.mine.minechat.core.domain.ChatSelection(FakeSelectionStore(), sessions))
    val tools = listOf("todo_write", "agent_run").map { name -> object : Tool {
        override val definition = if (name == todoTool.definition.name) {
            todoTool.definition.copy(group = "test")
        } else {
            ToolDefinition(name, "test", kotlinx.serialization.json.JsonObject(emptyMap()), ToolSource.LOCAL, group = "test")
        }
        override suspend fun invoke(arguments: kotlinx.serialization.json.JsonObject, call: ToolCallContext): ToolResultContent {
            called += name
            callContexts += call
            return if (name == "todo_write") todoTool.invoke(arguments, call) else ToolResultContent("ok")
        }
    } }
    val catalog = object : ToolCatalog {
        override fun all() = tools
        override fun findByName(name: String) = tools.find { it.definition.name == name }
        override suspend fun refreshMCP(serverIds: List<String>) = Unit
    }
    val dispatcher = ToolDispatcherImpl(catalog, permissions = permissions)
    val messages = stub<MessageRepository> { method, a -> when (method) {
        "getTimeline" -> SessionTimeline(rows.toList(), emptyMap())
        "appendUser" -> ChatMessage(a[1] as String, ChatRole.User, parts(a[2]), parentId = a[3] as String?, source = a[4] as String)
            .also { row -> rows.removeAll { it.id == row.id }; rows += row }
        "setReceiptPlacement" -> {
            val ids = a[0] as List<*>
            rows.replaceAll { row -> if (row.id in ids) row.copy(receiptPlacement = a[1] as ReceiptPlacement?) else row }
        }
        "appendAssistant" -> ChatMessage(a[1] as String, ChatRole.Assistant, parts(a[3]), parentId = a[2] as String)
            .also { rows += it }
        else -> error("Unexpected MessageRepository.$method")
    } }
    val settings = stub<SettingsRepository> { method, _ -> when (method) {
        "getUserProfile" -> flowOf(UserProfile())
        "getPreferenceSettings" -> flowOf(PreferenceSettings())
        else -> error("Unexpected SettingsRepository.$method")
    } }
    val presets = stub<PresetRepository> { method, _ -> when (method) {
        "getById" -> DefaultPresetFactory.createMinimal()
        else -> error("Unexpected PresetRepository.$method")
    } }
    val desc = stub<ToolDescriptionRepository> { _, _ -> flowOf(emptyMap<String, String>()) }
    val mcp = stub<McpServerRepository> { _, _ -> flowOf(emptyList<McpServer>()) }
    val assembler = ChatPromptAssembler(presets,
        stub<WorldBookRepository> { _, _ -> emptyList<WorldBook>() },
        stub<RegexRepository> { _, _ -> emptyList<RegexScript>() }, settings, models)
    val presenter = stub<TurnPresenter> { method, a ->
        if (method == "persistReply") rows += ChatMessage(a[0] as String, ChatRole.Assistant,
            parts(a[3]), parentId = a[2] as String)
        Unit
    }
    val kernel = AgentKernel(scope)
    val runner = ChatGenerationRunner(models, providers, stream, catalog, dispatcher, desc, mcp,
        ToolRevealRegistry(), assembler, ToolLoopCompactor(ContextCompressor(models, providers, stream), settings),
        inboxFor = { com.mine.minechat.core.agent.AgentInbox(kernel.inboxFor(it)) })
    val resolver = SessionTaskResolverImpl(sessions, assistants)
    val pipeline = SendTurnPipeline(sessions, resolver, models, messages, null, presenter, { runner },
        { UUID.randomUUID().toString() }, {}, { it.message.orEmpty() })
    init {
        kernel.executor = TurnPipelines(pipeline, { _, _, _, _, _, _ -> error("unexpected FLOW") },
            { error("unexpected child execution") }, { runner }, presenter, sessions, resolver, messages,
            {}, { it.message.orEmpty() }, { _, message -> error(message) })
    }
    @Suppress("UNCHECKED_CAST")
    private fun parts(value: Any?) = value as List<ChatMessagePart>
}

@Suppress("UNCHECKED_CAST")
internal inline fun <reified T> stub(crossinline invoke: (String, Array<out Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        invoke(method.name, args ?: emptyArray())
    } as T
