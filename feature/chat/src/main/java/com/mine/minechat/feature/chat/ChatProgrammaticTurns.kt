package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * **程序化一轮**（T1.6）：定时 / 后台作业 / 子代理回报 / goal 续跑的统一入口。
 *
 * P7 收官（2026-11-03）：本类不再自带闭包——[submit] 只提交 [TurnRequest.Send] 数据
 * （内核排队/串行/取消），执行体是宿主注入的 ChatTurnExecutor（经 [runSend] 落到这里）。
 *
 * 落库口径：user 行是模型历史与消息树必需的锚，仍按 user 角色落（DSH 的 followup 同款——
 * 来源由 `RunSource` 与消息正文自述承载，不做隐式 prompt 注入）。
 * 取消语义统一（P7 修正）：appendUser+touch 包 `NonCancellable`——「已受理 ⇒ 本条必落库」
 * 与 UI 主路径 ⑨ 同律（旧版裸落、取消即丢，两条路径语义分叉的债清了）。
 */
internal class ChatProgrammaticTurns(
    private val kernel: AgentKernel,
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    /** 宿主 UI 基底态：判「目标会话是否正被显示」= 是否走 live 叠加。 */
    private val uiState: MutableStateFlow<ChatUiState>,
    /** 在飞注册 + 落库收尾（`persistReply` 内含 reload / 通知 / 完成回调）。 */
    private val writer: ChatTimelineWriter,
    /** 宿主 lazy runner 的取值口（避免构造期拉起工具链）。 */
    private val runner: () -> ChatGenerationRunner,
    /** P5：收口后 goal 续跑检查（宿主注入；null = 不检查）。 */
    private val onGoalCheck: ((String) -> Unit)? = null,
    /** P6：压缩决策（内核管线内自动判断；null = 不压缩）。 */
    private val compressor: ChatCompressor? = null,
) {

    /**
     * 投递一轮程序化生成；返回 false = 入参无效（空文本 / 空会话）未提交。
     *
     * 注意：true 只代表**内核已受理**（排队或开跑），不代表生成成功——终局语义与 UI 发送一致
     * （落库成功才算完成；失败只记日志，不弹 Snackbar：程序化轮没有"正在看"的页面）。
     */
    fun submit(sessionId: String, parts: List<ChatMessagePart>, source: RunSource): Boolean {
        if (sessionId.isBlank() || parts.isEmpty()) return false
        kernel.submit(TurnRequest.Send(sessionId = sessionId, input = parts, source = source))
        return true
    }

    /** Send(程序化) 执行体：ChatTurnExecutor 直调（排队/取消由内核做）——「解析→压缩→落用户行→生成→落回复」。 */
    internal suspend fun runSend(request: TurnRequest.Send, listener: AgentLoopListener) {
        runTurn(request.sessionId, request.input, request.source, listener)
    }

    private suspend fun runTurn(
        sessionId: String,
        parts: List<ChatMessagePart>,
        source: RunSource,
        listener: AgentLoopListener,
    ) {
        val session = sessionRepo.getById(sessionId) ?: return
        val assistant = assistantRepo.getById(session.assistantId) ?: return
        // 模型解析与 UI 路径对齐：不提前兜底 assistant，让 resolveModelId 的完整回退链自己处理
        // （session.modelId → UI 选中态 → assistant.modelId），保证两条路径用同一个模型（含思考配置）
        val modelId = session.modelId?.takeIf { it.isNotBlank() }
        if (modelId != null && modelRepo.getById(modelId) == null) return

        val history = messageRepo.getTimeline(sessionId).messages
        // P6 压缩下沉：内核管线自动判断（与 UI 发送路径同一决策）；折叠链进 prompt，原链做锚
        val newText = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val sent = compressor?.forSend(assistant, sessionId, history, newText)
        val promptChain = sent?.chain ?: history
        val userId = sessions.nextId()
        val replyId = sessions.nextId()
        // P6 投影：去掉可见性守卫——永远走 live 叠加，withLive 按会话过滤渲染。
        // 无论谁发起（UI / ADB / 定时 / 子代理），UI 都实时看到流式输出。
        var persisted = false
        writer.register(LiveGeneration(replyId = replyId, sessionId = sessionId, assistantId = assistant.id))
        try {
            withContext(NonCancellable) {
                // 落库口径：role 恒 User（模型历史锚），source 记「谁叫醒的」——RunSource 枚举名
                // 小写即 MessageSource 字面量（契约见 MessageSourceContractTest），UI 按 source 分叉触发卡
                messageRepo.appendUser(sessionId, userId, parts, history.lastOrNull()?.id, source.name.lowercase())
                sessionRepo.touch(sessionId)
            }
            sessions.reload(sessionId)
            runner().generateWithWriter(
                writer = writer,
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
                // P8 全订阅：每步现读整个会话行——中途改模型/配置/工具（UI/ADB/内核 API）下一步立刻生效
                sessionRefresher = { sessionRepo.getById(sessionId) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // P8-3：程序化轮失败也走事件流（投影层订阅 → Snackbar）——不再静默吞掉；
            // 子代理/定时器各自的终局语义不受影响（它们各自还监听 run 终态）。
            MineLog.w(TAG, "[programmatic] $sessionId 生成失败：${e.message}")
            listener.onTurnFailed(generationErrorText(e))
        } finally {
            // 取消/失败时清掉可能残留的在飞态（成功路径已由 persistReply 摘除，幂等）
            if (!persisted) writer.remove(replyId)
        }
        // P5：收口后 goal 续跑检查（取消/失败也查——goal 可能还在，下轮继续）
        onGoalCheck?.invoke(sessionId)
    }

    private companion object {
        const val TAG = "MineChat"
    }
}
