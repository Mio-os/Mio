package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentInbox
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
import com.mine.minechat.core.agent.orchestrate.FlowTurnPort
import com.mine.minechat.core.agent.orchestrate.SendTurnPipeline
import com.mine.minechat.core.agent.orchestrate.SubagentTurnRunner
import com.mine.minechat.core.agent.orchestrate.TurnPipelines
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.session.TurnPresenter
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.session.SessionRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject

// 验收 D 支撑假件二（工具面 + 表现层端口 + 全栈装配）：真 TurnPipelines/SendTurnPipeline/SubagentTurnRunner
// + 真 ChatGenerationRunner/ChatPromptAssembler（内置默认预设回落）+ 全假仓储与假网络。
internal class NoTools : ToolCatalog {
    override fun all(): List<Tool> = emptyList()
    override fun findByName(name: String): Tool? = null
    override suspend fun refreshMCP(serverIds: List<String>) = Unit
}

// 带真实工具声明的目录（{{hasTool::*}} 门禁端到端用）：工具只需 name/group/source 三字段
// 就能走通 residentTools → toolDefinitions → 提示词门禁这条链；invoke 在本测试不会被调到。
internal class StubToolCatalog(private val tools: List<Tool>) : ToolCatalog {
    override fun all(): List<Tool> = tools
    override fun findByName(name: String): Tool? = tools.firstOrNull { it.definition.name == name }
    override suspend fun refreshMCP(serverIds: List<String>) = Unit
}

// 一枚只有声明的工具（不执行）。
internal class StubTool(
    name: String,
    group: String,
) : Tool {
    override val definition = com.mine.minechat.core.model.ToolDefinition(
        name = name,
        description = "stub",
        inputSchema = kotlinx.serialization.json.JsonObject(emptyMap()),
        source = com.mine.minechat.core.model.ToolSource.LOCAL,
        group = group,
    )
    override suspend fun invoke(
        arguments: JsonObject,
        call: com.mine.minechat.core.domain.tool.ToolCallContext,
    ): com.mine.minechat.core.model.ToolResultContent = error("stub tool 不应被调用")
}

internal class CountingDispatcher(private val result: String) : ToolDispatcher {
    var calls = 0
    var lastIdentity: TurnIdentity? = null
    var onDispatch: (Int) -> Unit = {}
    override suspend fun dispatch(name: String, arguments: JsonObject, identity: TurnIdentity, callId: String?): com.mine.minechat.core.model.ToolResultContent {
        calls++
        lastIdentity = identity
        onDispatch(calls)
        return com.mine.minechat.core.model.ToolResultContent(result)
    }
}

// 表现层端口假实现：登记/落库/摘除全记录——断言「管道经端口够到表现层」的事实。
internal class FakePresenter : TurnPresenter {
    data class Persisted(val replyId: String, val sessionId: String, val parentOrTarget: String, val parts: List<ChatMessagePart>)
    val registers = mutableListOf<Triple<String, String, String>>()
    val persistReplies = mutableListOf<Persisted>()
    val persistRegenerates = mutableListOf<Persisted>()
    var onRegenerate: suspend (Persisted) -> Unit = {}
    val removes = mutableListOf<String>()
    override fun register(replyId: String, sessionId: String, assistantId: String) {
        registers += Triple(replyId, sessionId, assistantId)
    }
    override suspend fun persistReply(replyId: String, sessionId: String, parentId: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long, finishedAt: Long) {
        persistReplies += Persisted(replyId, sessionId, parentId, parts)
    }
    override suspend fun persistRegenerate(replyId: String, sessionId: String, existingId: String, parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long, finishedAt: Long) {
        val persisted = Persisted(replyId, sessionId, existingId, parts)
        persistRegenerates += persisted
        onRegenerate(persisted)
    }
    override fun remove(replyId: String) {
        removes += replyId
    }
}

// 全栈装配：内核（Noop store）+ 真分派层（四管道）+ 真解析/压缩口（budget=null）+ 假表现层。
internal class TurnStack(
    val kernel: AgentKernel,
    val sessions: FakeSessions,
    val assistants: FakeAssistants,
    val models: FakeModels,
    val messages: FakeMessages,
    val stream: ScriptedStream,
    val dispatcher: CountingDispatcher,
    val presenter: FakePresenter,
)

internal fun buildTurnStack(
    scope: CoroutineScope,
    scripts: List<List<com.mine.minechat.core.model.ChatStreamEvent>>,
    // 可注入自定义预设（缺省 = 内置地板）：{{hasTool::*}} 门禁端到端要放带门禁条目的预设。
    preset: com.mine.minechat.core.model.TavernPreset? = null,
    // 可注入工具目录（缺省 = 空）：门禁端到端要能声明真实工具名。
    toolCatalog: ToolCatalog = NoTools(),
    flowPort: FlowTurnPort = FlowTurnPort { _, _, _, _, _, _ -> error("FLOW 不在本测试面") },
    workspaceSource: com.mine.minechat.core.domain.workspace.WorkspaceSource? = null,
    automationTask: com.mine.minechat.core.model.AutomationTask? = null,
): TurnStack {
    val sessions = FakeSessions().apply {
        rows["s1"] = com.mine.minechat.core.model.ChatSession(id = "s1", title = "会话", assistantId = "a1", modelId = "m1")
    }
    val assistants = FakeAssistants().apply {
        rows["a1"] = com.mine.minechat.core.model.Assistant(id = "a1", name = "测试", avatar = "", modelId = "m1")
    }
    val models = FakeModels().apply {
        rows["m1"] = com.mine.minechat.core.model.ModelInfo(id = "m1", wireId = "gpt-test", name = "t", providerId = "p1")
    }
    val providers = FakeProviders().apply {
        rows["p1"] = com.mine.minechat.core.model.Provider(id = "p1", name = "p", type = com.mine.minechat.core.model.ProviderType.OpenAI)
    }
    val messages = FakeMessages()
    val kernel = AgentKernel(scope)
    val stream = ScriptedStream(scripts)
    val settings = FakeSettings()
    val dispatcher = CountingDispatcher("ok")
    val presenter = FakePresenter()

    val resolver = com.mine.minechat.core.agent.orchestrate.SessionTaskResolverImpl(sessions, assistants)
    val assembler = ChatPromptAssembler(
        presetRepo = FakePresets(preset),
        worldBookRepo = FakeWorldBooks(),
        regexRepo = FakeRegexes(),
        settingsRepo = settings,
        modelRepo = models,
        workspaceSource = workspaceSource,
    )
    val runner = ChatGenerationRunner(
        modelRepo = models,
        providerRepo = providers,
        chatStreamRepo = stream,
        toolCatalog = toolCatalog,
        toolDispatcher = dispatcher,
        toolDescriptionRepo = FakeDescRepo(),
        mcpServerRepo = FakeMcpRepo(),
        revealRegistry = ToolRevealRegistry(),
        promptAssembler = assembler,
        compactor = ToolLoopCompactor(ContextCompressor(models, providers, stream), settings),
        recorder = SessionRecorder.Noop,
        inboxFor = { AgentInbox(kernel.inboxFor(it)) },
    )
    val sendPipeline = SendTurnPipeline(
        sessionRepo = sessions,
        resolver = resolver,
        modelRepo = models,
        messageRepo = messages,
        budget = null,
        presenter = presenter,
        runner = { runner },
        nextId = { java.util.UUID.randomUUID().toString() },
        reload = {},
        errorText = { e -> e.message ?: e.javaClass.simpleName },
        onGoalCheck = null,
        automationTasks = automationTask?.let(::SingleAutomationTask),
        automationPresets = FakePresets(preset),
    )
    val subagent = SubagentTurnRunner(
        modelRepo = models,
        providerRepo = providers,
        chatStreamRepo = stream,
        toolCatalog = lazyOf(NoTools() as ToolCatalog),
        toolDispatcher = lazyOf(dispatcher as ToolDispatcher),
        toolDescriptionRepo = FakeDescRepo(),
        mcpServerRepo = FakeMcpRepo(),
        revealRegistry = ToolRevealRegistry(),
        promptAssembler = assembler,
        messageRepo = messages,
        sessionRepo = sessions,
        resolver = resolver,
        settingsRepo = settings,
        recorder = SessionRecorder.Noop,
    )
    // 会话生命周期接线（宿主面）：快照口的时间线来源。
    kernel.getTimelineFn = { sid -> messages.getTimeline(sid).messages }
    kernel.executor = TurnPipelines(
        sendPipeline = sendPipeline,
        flowPort = flowPort,
        headless = { subagent },
        runner = { runner },
        presenter = presenter,
        sessionRepo = sessions,
        resolver = resolver,
        messageRepo = messages,
        reload = {},
        errorText = { e -> e.message ?: e.javaClass.simpleName },
        onFailure = { _, _ -> },
    )
    return TurnStack(kernel, sessions, assistants, models, messages, stream, dispatcher, presenter)
}

private class SingleAutomationTask(private val task: com.mine.minechat.core.model.AutomationTask) :
    com.mine.minechat.core.domain.repository.AutomationRepository {
    override val tasks = kotlinx.coroutines.flow.flowOf(listOf(task))
    override suspend fun getById(id: String) = task.takeIf { it.id == id }
    override suspend fun upsert(task: com.mine.minechat.core.model.AutomationTask) = error("unexpected task write")
    override fun observeConfigBase(anchorType: String, anchorId: String) = error("Unused by this test")
    override suspend fun createWithBindings(
        task: com.mine.minechat.core.model.AutomationTask, overrides: com.mine.minechat.core.model.AgentConfigOverrides,
        sessionAssistantId: String?,
    ) = error("Unused by this test")
    override suspend fun copyTask(id: String, title: String) = error("Unused by this test")
    override suspend fun setScope(id: String, target: com.mine.minechat.core.model.AutomationTarget) = error("Unused by this test")
    override suspend fun claimRounds(task: com.mine.minechat.core.model.AutomationTask, sessionId: String, turns: List<Long>, threshold: Int): Boolean = error("unused")
    override suspend fun advanceSchedule(task: com.mine.minechat.core.model.AutomationTask, nextFireAt: Long?, firedAt: Long?): Boolean = error("unused")
    override suspend fun delete(id: String) = error("unused")
    override fun runsOf(taskId: String): kotlinx.coroutines.flow.Flow<List<com.mine.minechat.core.model.AutomationRun>> = error("unused")
    override suspend fun recordRun(run: com.mine.minechat.core.model.AutomationRun) = error("unused")
    override suspend fun clearRuns(taskId: String) = error("unused")
    override suspend fun deleteByAnchor(anchorId: String) = error("unused")
    override suspend fun sweepRuns(cutoff: Long) = error("unused")
}
