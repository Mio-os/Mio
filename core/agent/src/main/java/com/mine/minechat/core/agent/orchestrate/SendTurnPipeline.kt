package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.inboxRowId
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.BudgetOutcome
import com.mine.minechat.core.domain.session.ContextBudget
import com.mine.minechat.core.domain.session.SessionResolution
import com.mine.minechat.core.domain.session.SessionTaskResolver
import com.mine.minechat.core.domain.session.TurnPresenter
import com.mine.minechat.core.domain.task.Trigger
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.tool.resolveRunContext
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.isSupportedSetup
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// Send(程序化) 管道（服务化方案 T9.3 SendPipeline 自持姿态，自 feature:chat ChatProgrammaticTurns.runTurn 随迁）：
// 「解析→压缩→落用户行→生成→落回复」全链 core 闭环；UI 姿态（预办事实）在执行体分派层，T9.3 后续并入。
// 落库口径：user 行按 user 角色落（模型历史/消息树锚，来源由 RunSource 承载）；
// 已受理 ⇒ 本条必落库（appendUser+touch 包 NonCancellable，与 UI 主路径同律）。
class SendTurnPipeline(
    private val sessionRepo: SessionRepository,
    // 会话任务解析口（T9.1）：会话 + 助手统一解析；会话缺 = 静默、助手缺 = 可读失败（见 runSend）。
    private val resolver: SessionTaskResolver,
    private val modelRepo: ModelRepository,
    private val messageRepo: MessageRepository,
    // 压缩决策口（T9.2）；null = 不压缩。
    private val budget: ContextBudget?,
    // 表现层端口（T9.3）：在飞登记 / 落库收尾 / 摘除。
    private val presenter: TurnPresenter,
    // 宿主 lazy runner 的取值口（避免构造期拉起工具链）。
    private val runner: () -> ChatGenerationRunner,
    // 新行 id（宿主注入，UUID v4）。
    private val nextId: () -> String,
    // 落用户行后刷新 UI 缓存（宿主注入）。
    private val reload: suspend (String) -> Unit,
    // 生成失败文案（宿主注入 UI 文案映射；core 只带事实不带文案）。
    private val errorText: (Throwable) -> String,
    // 收口后 goal 续跑检查（宿主注入；null = 不检查）。
    private val onGoalCheck: ((String) -> Unit)? = null,
    private val automationTasks: com.mine.minechat.core.domain.repository.AutomationRepository? = null,
    private val automationPresets: com.mine.minechat.core.domain.repository.PresetRepository? = null,
) {

    internal suspend fun prepareReceipts(request: TurnRequest.Send, listener: AgentLoopListener): ReceiptDelivery? {
        if (request.receipts.isEmpty()) return null
        return persistReceiptDelivery(request, listener, messageRepo, sessionRepo, nextId).also { reload(request.sessionId) }
    }

    // Send(程序化) 执行体（执行体分派层直调；排队/取消由内核做）。
    suspend fun runSend(
        request: TurnRequest.Send,
        listener: AgentLoopListener,
        resolution: SessionResolution.Resolved,
        receipts: ReceiptDelivery? = null,
    ) {
        val sessionId = request.sessionId
        var parts = request.input
        val (session, assistant) = resolution
        val automation = (request.automationTaskId ?: request.context.automationTaskId)?.let { taskId ->
            automationTasks?.getById(taskId)?.takeIf {
                it.enabled && it.scopeAvailable && it.isSupportedSetup() && automationPresets?.getById(it.presetId) != null
            } ?: run {
                listener.onRunSkipped("AUTOMATION_UNAVAILABLE", "自动化任务或其预设已不可用")
                return
            }
        }
        val configured = automation?.takeUnless { request.useFrozenAutomationConfig }?.let { AgentConfigResolver.forAutomation(it).values }
        val override = request.context.overrideConfig ?: configured
        check(request.context.overrideConfig == null || configured == null || override == configured) {
            "RESOURCE_CHANGED: 自动化执行配置已改变"
        }
        val effective = override ?: resolution.config

        val history = receipts?.history ?: messageRepo.getTimeline(sessionId).messages
        // 驱动器续跑的待发项带确定性行 id（q_ + inbox id）：崩溃后重投走 upsert 幂等不重复；
        // 父锚排除自身——重投时链尾可能已含上次半途落库的本行，不自挂。
        val userId = receipts?.parentId ?: request.inboxUserId ?: nextId()
        val replyId = request.replyId ?: nextId()
        listener.onReplyAnchor(replyId)
        // 永远走 live 叠加，withLive 按会话过滤渲染——无论谁发起（UI/ADB/定时/子代理），UI 都实时看到流式输出。
        presenter.register(replyId, sessionId, assistant.id)
        try {
            // 先落库再压缩（对齐 ZCode persist-then-history）：排队消息的丢失窗口从
            // 「fold 可能跑整轮压缩的秒级」缩到读链的毫秒级；fold 与生成用预读链，输入分离传入，语义不变。
            if (receipts == null) withContext(NonCancellable) {
                // 落库口径：role 恒 User（模型历史锚），source 记「谁叫醒的」（RunSource 枚举名小写即 MessageSource 字面量）
                parts = messageRepo.appendUser(
                    sessionId, userId, parts,
                    history.lastOrNull { it.id != userId }?.id,
                    request.source.name.lowercase(),
                ).parts
                sessionRepo.touch(sessionId)
            }
            reload(sessionId)
            // 模型解析与 UI 路径对齐：不提前兜底 assistant，让 resolveModelId 的完整回退链自己处理
            // （保证两条路径用同一个模型，含思考配置）。放在落库之后：模型没了也先让用户行在库 +
            // 可读失败，不静默吞掉一次唤醒。
            val modelId = effective.chatModelId.takeIf { it.isNotBlank() }
            if (override != null && modelId == null) {
                listener.onTurnFailed("自动化未绑定可用的聊天模型")
                return
            }
            if (modelId != null && modelRepo.getById(modelId) == null) {
                listener.onTurnFailed("会话绑定的模型已被删除，请重新选择模型")
                return
            }
            // 压缩下沉：管线自动判断（与 UI 发送路径同一决策）；折叠链进 prompt，原链做锚
            val newText = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
            val sent = if (override == null) budget?.fold(assistant, sessionId, history, Trigger.Auto, newText) else null
            val promptChain = if (sent is BudgetOutcome.Compressed) sent.chain else history
            // 程序化轮身份：会话 + 预生成终稿锚 + 唤醒源（goal 续跑 = GOAL，定时 = SCHEDULE）；根会话 = 自身
            val identity = TurnIdentity(
                sessionId = sessionId,
                replyId = replyId,
                runSource = request.source,
                rootSessionId = sessionId,
                userMessageId = if (receipts == null) userId else receipts.userMessageId,
                context = sessionRepo.resolveRunContext(sessionId, request.context).copy(overrideConfig = override, automationTaskId = automation?.id),
                toolScopeId = replyId.takeIf { override != null },
            )
            runner().generateWithPresenter(
                identity = identity,
                presenter = presenter,
                replyId = replyId,
                sessionId = sessionId,
                userId = userId,
                assistant = assistant,
                sessionConfig = effective,
                history = promptChain,
                userInput = if (automation == null) parts else listOf(ChatMessagePart.Text("自动化任务已触发。")),
                modelId = modelId,
                listener = listener,
                receiptMessages = receipts?.messages.orEmpty(),
                // scope 只带 sessionId（会话行是模型/工具的唯一权威——带快照会遮蔽逐请求刷新）
                scope = GenerationScope(sessionId = sessionId),
                // 每步现读整个会话行——中途改模型/配置/工具下一步立刻生效
                sessionRefresher = if (override == null) ({ sessionRepo.getById(sessionId) }) else null,
                // 每步现读助手行——角色卡/背景改动下一个请求即生效（助手被删 = null ⇒ 回落冻结快照）
                assistantRefresher = {
                    (resolver.resolve(sessionId) as? SessionResolution.Resolved)?.assistant
                },
                // 步边界插话轮内注入：程序化轮（定时/子代理/goal）与 UI 轮同一循环同语义
                landSteer = { steers -> landSteer(sessionId, assistant.id.orEmpty(), steers) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 程序化轮失败也走事件流（投影层订阅 → Snackbar），不再静默吞掉；
            // 子代理/定时器各自的终局语义不受影响（它们各自还监听 run 终态）。
            MineLog.w(TAG, "[programmatic] $sessionId 生成失败：${e.message}")
            listener.onTurnFailed(errorText(e))
        } finally {
            // 取消/失败时清掉可能残留的在飞态（成功路径已由 persistReply 摘除，幂等）
            presenter.remove(replyId)
        }
        // 收口后 goal 续跑检查（取消/失败也查——goal 可能还在，下轮继续）
        onGoalCheck?.invoke(sessionId)
    }

    // 步边界插话段切换落地器（T9.3 自 feature:chat SteerInjection.landSteerSegment 随迁；UI 主路径共用）：
    // 逐条 appendUser（原始 parts 保真，首条挂链尾、后续串链）→ reload 上屏 → 登记新段在飞态 → 返回新段锚
    // （新段助手行 id + 末条插话行 id）。消息树形状与旧「断轮重发」一致（U1→A1→U2→A2，段 2 同 run 内继续）。
    // 行 id = 确定性（q_ + inbox id）：崩溃后重投走 upsert 幂等不重复；首条父锚排除本批 id——
    // 重投时链尾可能已含上次半途落库的本批行，不自挂。
    suspend fun landSteer(sessionId: String, assistantId: String, steers: List<PendingInput>): Pair<String, String> {
        var parentId: String? = null
        var lastUserId = ""
        val batchIds = steers.map { inboxRowId(it.id) }.toSet()
        for (steer in steers) {
            val id = inboxRowId(steer.id)
            val parts = steer.parts ?: rebuildParts(steer)
            // 首条挂链尾（段 1 已由 finishSegment 落库；空段时为原链尾），后续条目依次串链；
            // 排除本批行自身（重投场景链尾即本批上次半途落库的行）
            val parent = parentId ?: messageRepo.getTimeline(sessionId).messages.lastOrNull { it.id !in batchIds }?.id
            messageRepo.appendUser(sessionId, id, parts, parent)
            parentId = id
            lastUserId = id
        }
        reload(sessionId)
        val newReplyId = nextId()
        presenter.register(newReplyId, sessionId, assistantId)
        return newReplyId to lastUserId
    }

    // 兜底重建：原始 parts 缺失时由 PromptMessage 还原（Text+Image；Document 已在入队时拍平，无法还原）。
    private fun rebuildParts(steer: PendingInput): List<ChatMessagePart> =
        steer.message.texts.map { ChatMessagePart.Text(it) } +
            steer.message.images.map { ChatMessagePart.Image(it.url) }

    private companion object {
        const val TAG = "MineChat"
    }
}
