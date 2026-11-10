package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.orchestrate.ChatGenerationRunner
import com.mine.minechat.core.agent.orchestrate.generateWithPresenter
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

// 程序化一轮：定时/后台作业/子代理回报/goal 续跑的统一入口；submit 只提交 TurnRequest.Send 数据
// （内核排队/串行/取消），执行体是宿主注入的 ChatTurnExecutor（经 runSend 落到这里）。
// 落库口径：user 行按 user 角色落（模型历史/消息树锚，来源由 RunSource 承载）；
// 已受理 ⇒ 本条必落库（appendUser+touch 包 NonCancellable，与 UI 主路径同律）。
internal class ChatProgrammaticTurns(
    private val kernel: AgentKernel,
    private val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：会话 + 助手统一解析；失败静默返回（与旧逐仓直查同语义）。
    private val resolver: SessionTaskResolver,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    // 宿主 UI 基底态：判「目标会话是否正被显示」= 是否走 live 叠加。
    private val uiState: MutableStateFlow<ChatUiState>,
    // 在飞注册 + 落库收尾（persistReply 内含 reload/通知/完成回调）。
    private val writer: ChatTimelineWriter,
    // 宿主 lazy runner 的取值口（避免构造期拉起工具链）。
    private val runner: () -> ChatGenerationRunner,
    // 收口后 goal 续跑检查（宿主注入；null = 不检查）。
    private val onGoalCheck: ((String) -> Unit)? = null,
    // 压缩决策（内核管线内自动判断；null = 不压缩）。
    private val compressor: ChatCompressor? = null,
) {

    // 投递一轮程序化生成；返回 false = 入参无效（空文本/空会话）未提交。
    // true 只代表内核已受理（排队或开跑），不代表生成成功；失败只记日志（程序化轮没有「正在看」的页面）。
    fun submit(sessionId: String, parts: List<ChatMessagePart>, source: RunSource): Boolean {
        if (sessionId.isBlank() || parts.isEmpty()) return false
        kernel.submit(TurnRequest.Send(sessionId = sessionId, input = parts, source = source))
        return true
    }

    // Send(程序化) 执行体：ChatTurnExecutor 直调（排队/取消由内核做）——「解析→压缩→落用户行→生成→落回复」。
    internal suspend fun runSend(request: TurnRequest.Send, listener: AgentLoopListener) {
        runTurn(request.sessionId, request.input, request.source, listener)
    }

    private suspend fun runTurn(
        sessionId: String,
        parts: List<ChatMessagePart>,
        source: RunSource,
        listener: AgentLoopListener,
    ) {
        // 会话 + 助手经解析口一次拿全（T9.1，回退会话归属；失败静默返回）
        val resolution = resolver.resolve(sessionId)
        if (resolution !is SessionResolution.Resolved) return
        val session = resolution.session
        val assistant = resolution.assistant
        // 模型解析与 UI 路径对齐：不提前兜底 assistant，让 resolveModelId 的完整回退链自己处理
        // （保证两条路径用同一个模型，含思考配置）
        val modelId = session.modelId?.takeIf { it.isNotBlank() }
        if (modelId != null && modelRepo.getById(modelId) == null) return

        val history = messageRepo.getTimeline(sessionId).messages
        // 压缩下沉：内核管线自动判断（与 UI 发送路径同一决策）；折叠链进 prompt，原链做锚
        val newText = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val sent = compressor?.forSend(assistant, sessionId, history, newText)
        val promptChain = sent?.chain ?: history
        val userId = sessions.nextId()
        val replyId = sessions.nextId()
        // 永远走 live 叠加，withLive 按会话过滤渲染——无论谁发起（UI/ADB/定时/子代理），UI 都实时看到流式输出。
        var persisted = false
        writer.register(LiveGeneration(replyId = replyId, sessionId = sessionId, assistantId = assistant.id))
        try {
            withContext(NonCancellable) {
                // 落库口径：role 恒 User（模型历史锚），source 记「谁叫醒的」（RunSource 枚举名小写即 MessageSource 字面量）
                messageRepo.appendUser(sessionId, userId, parts, history.lastOrNull()?.id, source.name.lowercase())
                sessionRepo.touch(sessionId)
            }
            sessions.reload(sessionId)
            // 程序化轮身份：会话 + 预生成终稿锚 + 唤醒源（goal 续跑 = GOAL，定时 = SCHEDULE）；根会话 = 自身
            val identity = TurnIdentity(
                sessionId = sessionId,
                replyId = replyId,
                runSource = source,
                rootSessionId = sessionId,
            )
            runner().generateWithPresenter(
                identity = identity,
                presenter = writer,
                replyId = replyId,
                sessionId = sessionId,
                userId = userId,
                assistant = assistant,
                sessionConfig = session.config,
                history = promptChain,
                userInput = parts,
                modelId = modelId,
                listener = listener,
                // scope 只带 sessionId（会话行是模型/工具的唯一权威——带快照会遮蔽逐请求刷新）
                scope = GenerationScope(sessionId = sessionId),
                // 每步现读整个会话行——中途改模型/配置/工具下一步立刻生效
                sessionRefresher = { sessionRepo.getById(sessionId) },
                // 步边界插话轮内注入：程序化轮（定时/子代理/goal）与 UI 轮同一循环同语义
                landSteer = { steers ->
                    landSteerSegment(writer, messageRepo, sessions, sessionId, assistant.id.orEmpty(), steers)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 程序化轮失败也走事件流（投影层订阅 → Snackbar），不再静默吞掉；
            // 子代理/定时器各自的终局语义不受影响（它们各自还监听 run 终态）。
            MineLog.w(TAG, "[programmatic] $sessionId 生成失败：${e.message}")
            listener.onTurnFailed(generationErrorText(e))
        } finally {
            // 取消/失败时清掉可能残留的在飞态（成功路径已由 persistReply 摘除，幂等）
            if (!persisted) writer.remove(replyId)
        }
        // 收口后 goal 续跑检查（取消/失败也查——goal 可能还在，下轮继续）
        onGoalCheck?.invoke(sessionId)
    }

    private companion object {
        const val TAG = "MineChat"
    }
}
