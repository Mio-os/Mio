package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.flow.FlowCollabRunner
import com.mine.minechat.core.flow.FlowEngine
import com.mine.minechat.core.flow.FlowHistorySource
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.FlowHistory
import com.mine.minechat.core.model.FlowNode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

/**
 * 流程模式执行服务（#65 M1）：FLOW run 的完整执行体——resolve 会话/助手/图 →
 * **用户输入 run 开始即落库**（D13：历史通道天然携带用户问题）→ [FlowEngine] 按链跑节点协作 →
 * 终节点收口落库一条 assistant（本轮树内 = user 行 + 终局一条；中间产出不进树，D11/D13）。
 *
 * 节点协作 = **伪 assistant**（`systemPrompt` = 节点提示词，SIMPLE 语义 D4）复用
 * [ChatGenerationRunner] 全套管线（多步工具循环 / 审批四闸 / 流式 / 梯度重试）——
 * 工具由模型在协作内自主调用（会话勾组门控，D13）；中间节点 persist no-op、终节点 appendAssistant。
 * 历史按节点策略取会话树（NONE / RECENT(k)=链尾 2k 条 / FULL）；
 * 节点协作**冻结配置**（sessionRefresher = null；会话行热切换对流程节点 = M2 再议）。
 */
internal class FlowTurnService(
    private val runner: () -> ChatGenerationRunner,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val flowRepo: FlowRepository,
    private val sessions: ChatSessionManager,
    /** 会话事件日志（M0 通道）：node/start·end·output 三 type 审计/重放（#65 M2 接线）。 */
    private val recorder: com.mine.minechat.core.session.SessionRecorder =
        com.mine.minechat.core.session.SessionRecorder.Noop,
) {

    /**
     * FLOW run 的执行体（P7 收官：由 ChatTurnExecutor 分派进来；UI 主路径在请求上带
     * `persistedUserId`——用户行已在 ⑨ 落库〔乐观气泡同 id〕，跳过 appendUser、直接当终局父锚；
     * 程序化/外部不带——本服务自己落）。
     */
    suspend fun execute(request: TurnRequest.Send, listener: AgentLoopListener) {
        val persistedUserId = request.persistedUserId
        val sessionId = request.sessionId
        val session = sessionRepo.getById(sessionId)
            ?: return listener.onTurnFailed("会话不存在：$sessionId")
        val assistant = assistantRepo.getById(session.assistantId)
            ?: return listener.onTurnFailed("助手不存在：${session.assistantId}")
        val config = session.config ?: SessionConfig.of(assistant)
        if (config.flowId.isBlank()) {
            return listener.onTurnFailed("流程模式未绑定流程图——请在配置区「执行模式」里选择一张图")
        }
        val graph = flowRepo.getById(config.flowId)
            ?: return listener.onTurnFailed("流程图已被删除或不可读（${config.flowId}）")
        val modelId = session.modelId?.takeIf { it.isNotBlank() }
        if (modelId != null && modelRepo.getById(modelId) == null) {
            return listener.onTurnFailed("未找到模型「$modelId」，可能已被删除。")
        }

        val text = request.input.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val userId = persistedUserId ?: sessions.nextId()
        // 终局行 id：UI 主路径优先用**气泡 id**（请求带来）——reload 后 withLive 按 id 原位无缝换成 DB 行
        // （与 FREE 的 persistReply 同构；此前用自造 id ⇒ reload 与气泡摘除之间终局消息短暂重复显示）。
        val replyId = request.replyId ?: sessions.nextId()
        if (persistedUserId == null) {
            // D13：用户输入 run 开始即落库（历史通道天然携带用户问题）；source = 唤醒源（UI 主路径
            // 恒 user，程序化轮如实落 kind——RunSource 枚举名小写即 MessageSource 字面量）
            val history = messageRepo.getTimeline(sessionId).messages
            messageRepo.appendUser(sessionId, userId, request.input, history.lastOrNull()?.id, request.source.name.lowercase())
            sessionRepo.touch(sessionId)
            sessions.reload(sessionId)
        }

        val engine = FlowEngine(
            collab = FlowCollabRunner { node, nodeHistory, input, isFinal, l ->
                runCollab(sessionId, userId, replyId, assistant, config, modelId, node, nodeHistory, input, isFinal, l)
            },
            historySource = FlowHistorySource { sid, strategy, k ->
                when (strategy) {
                    FlowHistory.NONE -> emptyList()
                    FlowHistory.FULL -> messageRepo.getTimeline(sid).messages
                    FlowHistory.RECENT -> messageRepo.getTimeline(sid).messages.takeLast(k.coerceAtLeast(1) * 2)
                }
            },
        )
        try {
            // 审计包装：节点事件双写——listener（→RunProgress→KernelEvent 投影）+ session-log（node 三 type）
            val audited = object : AgentLoopListener by listener {
                override fun onNodeStarted(name: String) {
                    listener.onNodeStarted(name)
                    logNode(sessionId, com.mine.minechat.core.model.session.SessionEventTypes.NODE_START, name, null)
                }

                override fun onNodeEnded(name: String) {
                    listener.onNodeEnded(name)
                    logNode(sessionId, com.mine.minechat.core.model.session.SessionEventTypes.NODE_END, name, null)
                }
            }
            engine.execute(graph, sessionId, text.ifBlank { null }, audited)
            sessions.reload(sessionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            MineLog.w(TAG, "[flow] $sessionId 流程执行失败：${e.message}")
            listener.onTurnFailed(generationErrorText(e))
        }
    }

    private fun logNode(sessionId: String, type: String, name: String, output: String?) {
        recorder.custom(
            sessionId,
            type,
            kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(name))
                if (output != null) put("output", kotlinx.serialization.json.JsonPrimitive(output))
            },
        )
    }

    /** 一场节点协作：伪 assistant + 引擎给的历史/输入 → 收口产出文本（登记簿由引擎登记）。 */
    private suspend fun runCollab(
        sessionId: String,
        userId: String,
        replyId: String,
        assistant: Assistant,
        config: SessionConfig,
        modelId: String?,
        node: FlowNode,
        history: List<ChatMessage>,
        input: String?,
        isFinal: Boolean,
        listener: AgentLoopListener,
    ): String {
        val captured = mutableListOf<ChatMessagePart>()
        // ★ runMode 中和（2026-11-03 修真机炸点）：ChatGenerationRunner 的 FLOW 守卫会拦
        // 「runMode=FLOW 的 config 走自由管线」——而节点协作**就是流程路径本身**（复用 SIMPLE 管线），
        // 传原 config 会让每个节点在守卫处炸成「流程模式会话不经此路径执行」。
        // runMode 在生成管线里零消费者（纯分派键，见 #64 grep 2026-11-03）——只中和它，其余槽
        // （注入模式/工具勾组/采样）原样带进节点协作。
        val nodeConfig = config.copy(runMode = com.mine.minechat.core.model.RunMode.DEFAULT)
        runner().generate(
            assistant = assistant.copy(systemPrompt = node.prompt),
            sessionConfig = nodeConfig,
            history = history,
            userInput = listOf(ChatMessagePart.Text(input?.takeIf { it.isNotBlank() } ?: "（上游无输出）")),
            onFirstToken = {},
            onRoundAwaiting = {},
            persist = { parts, mid, usage, lastUsage, stats, startedAt, finishedAt ->
                captured.clear()
                captured += parts
                if (isFinal) {
                    messageRepo.appendAssistant(
                        sessionId = sessionId,
                        id = replyId,
                        parentId = userId,
                        parts = parts,
                        modelId = mid,
                        usage = usage,
                        lastUsage = lastUsage,
                        stats = stats,
                        createdAt = startedAt,
                        finishedAt = finishedAt,
                    )
                    sessionRepo.touch(sessionId)
                }
            },
            onDelta = {},
            listener = listener,
            scope = GenerationScope(sessionId = sessionId),
            sessionModelId = modelId,
        )
        val output = captured.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        logNode(sessionId, com.mine.minechat.core.model.session.SessionEventTypes.NODE_OUTPUT, node.name, output)
        return output
    }

    private companion object {
        const val TAG = "MineChat"
    }
}

/**
 * ChatSendCoordinator 专用装配（#65 M2 T1.7）：缺的仓（model/message/flow/recorder）经 GlobalContext 取——
 * 守 coordinator 300 硬门（同 wireKernelFacade 先例）。
 */
internal fun FlowTurnService(
    runner: () -> ChatGenerationRunner,
    sessionRepo: SessionRepository,
    assistantRepo: AssistantRepository,
    sessions: ChatSessionManager,
): FlowTurnService {
    val koin = org.koin.core.context.GlobalContext.get()
    return FlowTurnService(
        runner, sessionRepo, assistantRepo,
        koin.get(), koin.get(), koin.get(), sessions,
        recorder = koin.get(),
    )
}
