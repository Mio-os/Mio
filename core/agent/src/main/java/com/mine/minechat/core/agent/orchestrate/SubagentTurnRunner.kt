package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.AgentStatus
import com.mine.minechat.core.domain.automation.CompletedReplySource
import kotlin.coroutines.coroutineContext
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentEvent
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.ToolRevealRegistry
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.session.SessionRecorder
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// 子代理回合管线（服务化方案 T9.3 SubagentPipeline，自 feature:chat HeadlessTurnRunner 管线本体随迁）：
// resolve→generate→persist 与结算，纯 JVM 零 UI；内核客户端（start/cancel 走 kernel）留 feature 侧薄壳。
class SubagentTurnRunner(
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: Lazy<ToolCatalog>,
    private val toolDispatcher: Lazy<ToolDispatcher>,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    private val mcpServerRepo: McpServerRepository,
    private val revealRegistry: ToolRevealRegistry,
    private val promptAssembler: ChatPromptAssembler,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：会话 + 助手统一解析；失败文案在此映射（与旧逐仓直查逐字一致）。
    private val resolver: SessionTaskResolver,
    settingsRepo: SettingsRepository,
    private val postReceipt: (AgentEvent, String) -> Unit = { _, _ -> },
    // 会话事件日志：子代理回合同样留痕，与主聊天共用同一份记录器。
    private val recorder: SessionRecorder = SessionRecorder.Noop,
) {

    // 首次真正派发才建 runner（ToolCatalog 在单例装配完成前不可取，破构造环）。
    private val runner: ChatGenerationRunner by lazy {
        ChatGenerationRunner(
            modelRepo = modelRepo,
            providerRepo = providerRepo,
            chatStreamRepo = chatStreamRepo,
            toolCatalog = toolCatalog.value,
            toolDispatcher = toolDispatcher.value,
            toolDescriptionRepo = toolDescriptionRepo,
            mcpServerRepo = mcpServerRepo,
            revealRegistry = revealRegistry,
            promptAssembler = promptAssembler,
            compactor = ToolLoopCompactor(
                engine = ContextCompressor(modelRepo, providerRepo, chatStreamRepo),
                settingsRepo = settingsRepo,
            ),
            recorder = recorder,
        )
    }

    // Subagent 执行体（执行体分派层直调）：跑一轮 + 终局 messageId 报内核 + 回调收尾。
    suspend fun execute(spec: SessionTurnRequest, replyId: String, listener: AgentLoopListener) {
        val result = runTurn(spec, replyId, listener)
        when (result.status) {
            SessionTurnResult.Status.COMPLETED -> Unit
            SessionTurnResult.Status.ABORTED -> listener.onTurnAborted()
            SessionTurnResult.Status.FAILED -> listener.onTurnFailed(result.error ?: "子会话运行失败")
        }
        listener.afterTerminal { status ->
            val settled = if (result.status != SessionTurnResult.Status.COMPLETED) result else when (status) {
                AgentStatus.COMPLETED -> result
                AgentStatus.ABORTED -> SessionTurnResult(null, emptyList(), null, SessionTurnResult.Status.ABORTED)
                AgentStatus.FAILED -> failed("保存子代理运行结果失败")
            }
            withContext(NonCancellable) {
                try {
                    if (spec.requiredParentSessionId == null && spec.source != RunSource.SCHEDULE) {
                        settle(spec.sessionId, listener.executionId ?: replyId, settled, spec.parentContinuation)
                    }
                } finally {
                    spec.onFinished(settled)
                }
            }
        }
    }

    // 自动化派发由规则执行器按回传配置结算。
    private suspend fun settle(sessionId: String, executionId: String, result: SessionTurnResult, context: com.mine.minechat.core.model.RunContext) {
        val session = sessionRepo.getById(sessionId) ?: return
        if (session.dispatchedByAutomation) return
        val parent = session.parentSessionId ?: return
        postReceipt(SubagentSettlement.event(sessionId, parent, result).copy(context = context.continuation()), executionId)
    }

    private suspend fun runTurn(request: SessionTurnRequest, replyId: String, listener: AgentLoopListener): SessionTurnResult {
        // 会话 + 助手经解析口一次拿全（T9.1）；失败文案逐字保持旧直查口径
        val resolution = resolver.resolve(request.sessionId)
        if (resolution is SessionResolution.Failed) {
            return failed(
                if (resolution.reason == SessionResolution.Reason.SESSION_MISSING) {
                    "子代理会话已不存在（${request.sessionId}）。"
                } else {
                    "会话所属助手已不存在。"
                }
            )
        }
        val resolved = resolution as SessionResolution.Resolved
        val session = resolved.session
        val assistant = resolved.assistant
        val config = AgentConfigResolver.forDelegation(request.context.overrideConfig ?: resolved.config, request.modelId)
        val modelId = config.chatModelId
        if (modelId.isBlank()) return failed("未绑定聊天模型。")
        modelRepo.getById(modelId) ?: return failed("模型已不存在（id=$modelId）。")
        val history = messageRepo.getTimeline(session.id).messages
        val userId = UUID.randomUUID().toString()
        messageRepo.appendUser(
            sessionId = session.id,
            id = userId,
            parts = request.input,
            parentId = history.lastOrNull()?.id,
        )
        sessionRepo.touch(session.id)

        var persisted: Persisted? = null
        // 轮身份：会话 = 本会话，根 = 父会话（goal 域权限据此拒子代理建目标）；
        val identity = TurnIdentity(
            sessionId = session.id,
            replyId = replyId,
            runSource = request.source ?: RunSource.SUBAGENT,
            rootSessionId = session.parentSessionId,
            context = request.context,
        )
        try {
            runner.generate(
                identity = identity,
                assistant = assistant,
                sessionConfig = config,
                history = history,
                userInput = request.input,
                onFirstToken = request.onFirstToken,
                onRoundAwaiting = request.onRoundAwaiting,
                persist = { parts, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                    if (persisted == null) {
                        val write = suspend {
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
                        }
                        if (coroutineContext[CompletedReplySource] == null) write()
                        else listener.stageFinalReply(replyId, write)
                        persisted = Persisted(replyId, parts, usage)
                    }
                },
                onDelta = request.onDelta,
                listener = listener,
                scope = com.mine.minechat.core.agent.runtime.GenerationScope(
                    sessionId = session.id,
                    modelId = modelId,
                    // 子代理恒摘 agent_run 组（MAX_DEPTH=1，子代理深度必到顶；勾选语义 = 常驻）
                    localTools = config.localTools.filter { it != AGENT_TOOL_ID },
                ),
            )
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
