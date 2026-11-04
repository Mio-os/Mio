package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.tool.AGENT_RUN_TOOL_NAME
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.SessionState
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.session.SessionRecorder
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * 任意会话一轮生成的无头实现（重构第一刀：**走内核**）。
 *
 * 与旧版的差别：不再自带 scope/jobs——执行权、排队、取消、observe、恢复全部归内核。
 * 本类只剩两件事：①子代理回合管线本体（resolve→generate→persist，[execute] 由内核
 * 装配的 ChatTurnExecutor 回调）；②子代理结算。
 *（P7 收官：提交只发 [TurnRequest.Subagent] 数据，不再组闭包。）
 *
 * 「不排队」语义保留：`start()` 检查内核状态非 IDLE 即返回 false（与 [SessionTurnService] 契约一致）。
 * `cancel()` 走 `kernel.cancelSession`（取消在飞 + 清排队，比旧版只 cancel 单个 Job 更完整）。
 */
internal class HeadlessTurnRunner(
    private val kernel: AgentKernel,
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: Lazy<ToolCatalog>,
    private val toolDispatcher: Lazy<ToolDispatcher>,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    private val toolSettingsRepo: ToolSettingsRepository,
    private val mcpServerRepo: McpServerRepository,
    private val promptAssembler: ChatPromptAssembler,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    settingsRepo: SettingsRepository,
    private val events: AgentEventBus?,
    /** 会话事件日志（M0）：子代理回合同样留痕，与主聊天共用同一份记录器。 */
    private val recorder: SessionRecorder = SessionRecorder.Noop,
) : SessionTurnService {

    /** 首次真正派发才建 runner（ToolCatalog 在 ToolCatalog 单例装配完成前不可取，破构造环）。 */
    private val runner: ChatGenerationRunner by lazy {
        ChatGenerationRunner(
            selection = selection,
            modelRepo = modelRepo,
            providerRepo = providerRepo,
            chatStreamRepo = chatStreamRepo,
            toolCatalog = toolCatalog.value,
            toolDispatcher = toolDispatcher.value,
            toolDescriptionRepo = toolDescriptionRepo,
            toolSettingsRepo = toolSettingsRepo,
            mcpServerRepo = mcpServerRepo,
            promptAssembler = promptAssembler,
            compactor = ToolLoopCompactor(
                engine = ContextCompressor(modelRepo, providerRepo, chatStreamRepo),
                settingsRepo = settingsRepo,
            ),
            recorder = recorder,
        )
    }

    override fun start(request: SessionTurnRequest): Boolean {
        if (request.input.isEmpty()) return false
        // 不排队：同会话已有在飞 = false（内核状态检查；极小竞窗可接受）
        if (kernel.observe(request.sessionId).value.state != SessionState.IDLE) return false
        // P7 收官：只提交数据——执行体是内核装配的 ChatTurnExecutor（execute 回本类）
        kernel.submit(
            TurnRequest.Subagent(
                sessionId = request.sessionId,
                spec = request,
            ),
        )
        return true
    }

    /**
     * Subagent 执行体（ChatTurnExecutor 直调）：跑一轮 + 终局 messageId 报内核 + 回调收尾。
     * 旧闭包体原样迁居（唯一差别：不再由内核包 TurnJob，改由 executor 调）。
     */
    suspend fun execute(spec: SessionTurnRequest, listener: AgentLoopListener) {
        val result = runTurn(spec, listener)
        listener.onResult(result.messageId) // 输出面：终局 messageId 报内核
        withContext(NonCancellable) {
            runCatching { settle(spec.sessionId, result) }
            spec.onFinished(result)
        }
    }

    override fun cancel(sessionId: String) {
        kernel.cancelSession(sessionId)
    }

    /** 子代理会话的每轮终局都回直接父级（普通会话无 parentSessionId = 不投事件）。 */
    private suspend fun settle(sessionId: String, result: SessionTurnResult) {
        val parent = sessionRepo.getById(sessionId)?.parentSessionId ?: return
        events?.emit(SubagentSettlement.event(sessionId, parent, result))
    }

    private suspend fun runTurn(request: SessionTurnRequest, listener: AgentLoopListener): SessionTurnResult {
        val session = sessionRepo.getById(request.sessionId)
            ?: return failed("子代理会话已不存在（${request.sessionId}）。")
        val assistant = assistantRepo.getById(session.assistantId)
            ?: return failed("会话所属助手已不存在。")
        val modelId = request.modelId?.takeIf { it.isNotBlank() }
            ?: session.modelId?.takeIf { it.isNotBlank() }
            ?: assistant.modelId
        if (modelId.isBlank()) return failed("未绑定聊天模型。")
        modelRepo.getById(modelId) ?: return failed("模型已不存在（id=$modelId）。")

        val config = session.config ?: SessionConfig.of(assistant)
        val history = messageRepo.getTimeline(session.id).messages
        val userId = UUID.randomUUID().toString()
        messageRepo.appendUser(
            sessionId = session.id,
            id = userId,
            parts = request.input,
            parentId = history.lastOrNull()?.id,
        )
        sessionRepo.touch(session.id)

        val replyId = UUID.randomUUID().toString()
        var persisted: Persisted? = null
        try {
            withContext(AgentSessionContext(session.id, replyId)) {
                runner.generate(
                    assistant = assistant,
                    sessionConfig = config,
                    history = history,
                    userInput = request.input,
                    onFirstToken = request.onFirstToken,
                    onRoundAwaiting = request.onRoundAwaiting,
                    persist = { parts, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                        if (persisted == null) {
                            messageRepo.appendAssistant(
                                sessionId = session.id,
                                id = replyId,
                                parentId = userId,
                                parts = parts,
                                modelId = usedModelId,
                                usage = usage,
                                lastUsage = lastUsage,
                                stats = stats,
                                createdAt = startedAt,
                                finishedAt = finishedAt,
                            )
                            sessionRepo.touch(session.id)
                            persisted = Persisted(replyId, parts, usage)
                        }
                    },
                    onDelta = request.onDelta,
                    listener = listener,
                    scope = GenerationScope(
                        sessionId = session.id,
                        modelId = modelId,
                        // 子代理恒摘 agent_run（MAX_DEPTH=1，子代理深度必到顶；#67：不再借会话快照表达）
                        excludedTools = setOf(AGENT_RUN_TOOL_NAME),
                    ),
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            return result(persisted, SessionTurnResult.Status.ABORTED)
        } catch (e: Throwable) {
            return result(persisted, SessionTurnResult.Status.FAILED, e.message ?: e.javaClass.simpleName)
        }
        return result(persisted, SessionTurnResult.Status.COMPLETED)
    }

    private fun result(
        persisted: Persisted?,
        status: SessionTurnResult.Status,
        error: String? = null,
    ) = SessionTurnResult(
        messageId = persisted?.id,
        parts = persisted?.parts.orEmpty(),
        usage = persisted?.usage,
        status = status,
        error = error,
    )

    private fun failed(reason: String) = SessionTurnResult(
        messageId = null,
        parts = emptyList(),
        usage = null,
        status = SessionTurnResult.Status.FAILED,
        error = reason,
    )

    private data class Persisted(
        val id: String,
        val parts: List<ChatMessagePart>,
        val usage: TokenUsage?,
    )
}
