package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.session.SubagentSettlement
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.session.SessionRecorder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 任意会话一轮生成的无头实现。
 *
 * 与主聊天**共用同一个** [ChatGenerationRunner]：ST/简单路线、会话配置快照、工具回环、
 * usage/统计、落库与中断语义全部继承；只把「目标会话 / 模型 / 工具组 / 思考档」换成入参
 * [GenerationScope]，不读 `ChatSelection` 的当前选中，也不碰 `ChatUiState`。
 *
 * 生命周期：进程级 scope（同 ChatGenerationHost 先例），[start] 立即返回；[cancel] 取消在飞 Job，
 * 生成引擎的中断分支照常落半截内容，终局以 `ABORTED` 回调。零持久化运行态（消息本体照常进主库）。
 */
internal class HeadlessTurnRunner(
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: Lazy<ToolCatalog>,
    private val toolDispatcher: Lazy<ToolDispatcher>,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    private val promptAssembler: ChatPromptAssembler,
    private val messageRepo: MessageRepository,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    settingsRepo: SettingsRepository,
    private val events: AgentEventBus?,
    /** 会话事件日志（M0）：子代理回合同样留痕，与主聊天共用同一份记录器。 */
    private val recorder: SessionRecorder = SessionRecorder.Noop,
) : SessionTurnService {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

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
        if (jobs.containsKey(request.sessionId)) return false
        val settled = java.util.concurrent.atomic.AtomicBoolean(false)
        lateinit var job: Job
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val result = try {
                runTurn(request)
            } catch (e: CancellationException) {
                SessionTurnResult(null, emptyList(), null, SessionTurnResult.Status.ABORTED)
            } catch (e: Throwable) {
                SessionTurnResult(
                    messageId = null,
                    parts = emptyList(),
                    usage = null,
                    status = SessionTurnResult.Status.FAILED,
                    error = e.message ?: e.javaClass.simpleName,
                )
            }
            if (settled.compareAndSet(false, true)) {
                // 取消后 Job 仍处 cancelled：结算与回调必须 NonCancellable，否则 getById/emit
                // 会立刻再抛 CancellationException，live 运行态与容量都清不掉。
                withContext(NonCancellable) {
                    // 结算失败（父行被删/DB 异常）不能拖累运行态与容量释放。
                    runCatching { settle(request.sessionId, result) }
                    request.onFinished(result)
                }
            }
        }
        // job 体启动前被 cancel（或异常早退）时 body 不会执行：在完成回调补一次 ABORTED，
        // 保证 live 运行态、容量与父级通知都不会漏。
        job.invokeOnCompletion {
            if (jobs[request.sessionId] === job) jobs.remove(request.sessionId)
            if (settled.compareAndSet(false, true)) {
                scope.launch {
                    withContext(NonCancellable) {
                        runCatching {
                            settle(
                                request.sessionId,
                                SessionTurnResult(null, emptyList(), null, SessionTurnResult.Status.ABORTED),
                            )
                        }
                        request.onFinished(SessionTurnResult(null, emptyList(), null, SessionTurnResult.Status.ABORTED))
                    }
                }
            }
        }
        val previous = jobs.putIfAbsent(request.sessionId, job)
        if (previous != null) {
            settled.set(true) // 被拒的重复启动不是一轮真实终局，不能回父级
            job.cancel()
            return false
        }
        job.start()
        return true
    }

    override fun cancel(sessionId: String) {
        jobs[sessionId]?.cancel()
    }

    /** 子代理会话的每轮终局都回直接父级（普通会话无 parentSessionId = 不投事件）。 */
    private suspend fun settle(sessionId: String, result: SessionTurnResult) {
        val parent = sessionRepo.getById(sessionId)?.parentSessionId ?: return
        events?.emit(SubagentSettlement.event(sessionId, parent, result))
    }

    private suspend fun runTurn(request: SessionTurnRequest): SessionTurnResult {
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
                    scope = GenerationScope(
                        sessionId = session.id,
                        modelId = modelId,
                        // 子代理暂不递归派发（方案 A 第一刀；深度/树预算后续单独接）。
                        localTools = config.localTools.filter { it != AGENT_TOOL_ID },
                        enabledMcpTools = config.enabledMcpTools,
                    ),
                )
            }
        } catch (e: CancellationException) {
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