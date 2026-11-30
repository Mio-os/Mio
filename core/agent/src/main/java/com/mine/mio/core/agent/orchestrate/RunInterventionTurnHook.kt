package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.ToolDeclarations
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.StepContext
import com.mine.mio.core.session.SessionRecorder
import kotlin.coroutines.coroutineContext

// 运行干预标准插入件：将用户配置的 RunIntervention 接入统一 TurnLifecycleHook 管道，
// 不再硬编码在 ChatGenerationRunner 或 FlowTurnService 内部。
// catalog/dispatcher 使用 Lazy 断开 DI 构造环（同 SubagentTurnRunner / AutomationModule 纪律）。
class RunInterventionTurnHook(
    private val models: ModelRepository,
    private val providers: ProviderRepository,
    private val streams: ChatStreamRepository,
    private val catalog: Lazy<ToolCatalog>,
    private val dispatcher: Lazy<ToolDispatcher>,
    private val descriptions: ToolDescriptionRepository,
    private val servers: McpServerRepository,
    private val reveals: ToolRevealRegistry,
    private val assembler: ChatPromptAssembler,
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    private val stepStore: InterventionStepStore? = null,
    private val allowedModes: Set<RunMode> = RunMode.entries.toSet(),
    private val hooksProvider: (sessionId: String?, assistantId: String?, runId: String?) -> com.mine.mio.core.domain.tool.AgentHookBus = { _, _, _ ->
        com.mine.mio.core.domain.tool.AgentHookBus.EMPTY
    },
) : TurnLifecycleHook {
    constructor(
        models: ModelRepository,
        providers: ProviderRepository,
        streams: ChatStreamRepository,
        catalog: ToolCatalog,
        dispatcher: ToolDispatcher,
        descriptions: ToolDescriptionRepository,
        servers: McpServerRepository,
        reveals: ToolRevealRegistry,
        assembler: ChatPromptAssembler,
        recorder: SessionRecorder = SessionRecorder.Noop,
        stepStore: InterventionStepStore? = null,
        allowedModes: Set<RunMode> = RunMode.entries.toSet(),
        hooksProvider: (sessionId: String?, assistantId: String?, runId: String?) -> com.mine.mio.core.domain.tool.AgentHookBus = { _, _, _ ->
            com.mine.mio.core.domain.tool.AgentHookBus.EMPTY
        },
    ) : this(
        models, providers, streams, lazyOf(catalog), lazyOf(dispatcher),
        descriptions, servers, reveals, assembler, recorder, stepStore, allowedModes, hooksProvider,
    )

    override val id: String = HOOK_ID
    override val priority: Int = 50

    private val declarations by lazy { ToolDeclarations(catalog.value, dispatcher.value, descriptions, servers, reveals) }
    private val stepRunner by lazy { InterventionStepRunner(models, providers, streams, declarations, dispatcher.value, reveals, assembler, recorder, stepStore, hooksProvider) }

    override fun appliesTo(context: TurnLifecycleContext): Boolean {
        if (context.runMode !in allowedModes) return false
        if (!context.isMainSession) return false
        val id = context.identity
        if (!id.context.capabilities(id.runSource).allowInterventions) return false
        return context.config.runInterventions.isNotEmpty()
    }

    override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
        val turn = context.turn
        val plan = coroutineContext[MainInterventionPlan]
        val stages = plan?.stages?.takeIf { it.isNotEmpty() } ?: turn.config.runInterventions
        if (stages.isEmpty()) return TurnBeforeResult.PASS
        val runId = plan?.runId ?: turn.runId ?: turn.replyId ?: turn.identity.replyId
        val scope = turn.identity.copy(
            workspaceConfig = turn.config,
            workspace = turn.identity.workspace ?: assembler.openWorkspace(turn.sessionId, turn.config, temporary = false),
        )
        val needsHistory = stages.any { stage ->
            stage.steps.any {
                it.enabled && it.context in setOf(StepContext.RECENT, StepContext.BRANCH, StepContext.MESSAGES)
            }
        }
        val branch = if (needsHistory) turn.history() else emptyList()
        val beforeUser = branch.indexOfFirst { it.id == turn.identity.userMessageId }
            .let { if (it < 0) branch else branch.take(it) }
        val runtime = MainRunIntervention(
            stages = stages,
            input = turn.input,
            history = beforeUser,
            executeStep = { phase, step, past, parts ->
                stepRunner.run(requireNotNull(runId), phase, step, scope, turn.assistant, turn.config, past, parts)
            },
            onActivity = { phase, label ->
                turn.reportActivity(label?.let { TurnActivity(HOOK_ID, phase.name, it) })
            },
        )
        turn.attributes[ATTR_RUNTIME] = runtime
        runtime.begin()
        return TurnBeforeResult.Continue(
            materials = runtime.materials,
            attachments = runtime.preparedAttachments,
        )
    }

    override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
        val runtime = context.turn.attributes[ATTR_RUNTIME] as? MainRunIntervention ?: return TurnAfterResult.Keep
        val updated = runtime.finish(context.candidate)
        return if (updated == context.candidate) TurnAfterResult.Keep else TurnAfterResult.Replace(updated)
    }

    companion object {
        const val HOOK_ID = "builtin.run_intervention"
        private const val ATTR_RUNTIME = "builtin.run_intervention.runtime"
    }
}
