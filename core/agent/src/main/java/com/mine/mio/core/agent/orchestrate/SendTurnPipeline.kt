package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.agent.PartialStepInputWrite
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.inboxRowId
import com.mine.mio.core.agent.runtime.GenerationScope
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.session.TurnPresenter
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.domain.tool.resolveRunContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ReceiptPlacement
import com.mine.mio.core.model.inheritsSessionWakeConfig
import com.mine.mio.core.model.isSupportedSetup
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.model.observability.FlowPhase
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
    private val automationTasks: com.mine.mio.core.domain.repository.AutomationRepository? = null,
    private val automationPresets: com.mine.mio.core.domain.repository.PresetRepository? = null,
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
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
        val session = resolution.session
        val assistant = resolution.effectiveAssistant
        val automation = (request.automationTaskId ?: request.context.automationTaskId)?.let { taskId ->
            automationTasks?.getById(taskId)?.takeIf {
                val manual = request.useFrozenAutomationConfig && request.source == com.mine.mio.core.model.RunSource.EXTERNAL
                val inheritsSession = it.inheritsSessionWakeConfig()
                (manual || it.enabled) && it.scopeAvailable && it.isSupportedSetup() &&
                    (when {
                        request.useFrozenAutomationConfig -> it.recipe != null
                        inheritsSession -> true
                        else -> automationPresets?.getById(it.presetId) != null
                    })
            } ?: run {
                listener.onRunSkipped("AUTOMATION_UNAVAILABLE", "自动化任务或其预设已不可用")
                return
            }
        }
        val inheritsSessionWake = automation != null &&
            !request.useFrozenAutomationConfig &&
            automation.inheritsSessionWakeConfig() &&
            automation.bindingOverrides.fields.isEmpty()
        val configured = automation?.takeUnless { request.useFrozenAutomationConfig || inheritsSessionWake }
            ?.let { AgentConfigResolver.forAutomation(it).values }
        val override = request.context.overrideConfig ?: configured
        check(request.context.overrideConfig == null || configured == null || override == configured) {
            "RESOURCE_CHANGED: 自动化执行配置已改变"
        }
        val effective = override ?: resolution.config

        val history = receipts?.history ?: messageRepo.getTimeline(sessionId).messages
        // 驱动器续跑的待发项带确定性行 id（q_ + inbox id）：崩溃后重投走 upsert 幂等复用原槽位。
        val userId = receipts?.tailId ?: request.inboxUserId ?: nextId()
        val replyId = request.replyId ?: nextId()
        val entryFrom = when (request.source) {
            com.mine.mio.core.model.RunSource.SCHEDULE,
            com.mine.mio.core.model.RunSource.GOAL,
            com.mine.mio.core.model.RunSource.SUBAGENT,
            -> FlowModules.SUBAGENT
            else -> FlowModules.CLIENT
        }
        flowHub.emitInstant(
            from = entryFrom,
            to = FlowModules.INBOX,
            label = if (entryFrom == FlowModules.SUBAGENT) "后台唤醒入队" else "收到用户消息",
            sessionId = sessionId,
            runId = replyId,
            fromPort = if (entryFrom == FlowModules.SUBAGENT) "subagent.$sessionId" else FlowPorts.CLIENT_SEND,
            toPort = FlowPorts.INBOX_INGRESS,
            subTarget = request.source.name.lowercase(),
        )
        listener.onReplyAnchor(replyId)
        // 永远走 live 叠加，withLive 按会话过滤渲染——无论谁发起（UI/ADB/定时/子代理），UI 都实时看到流式输出。
        presenter.register(replyId, sessionId, assistant.id)
        try {
            // 先落库再压缩（对齐 ZCode persist-then-history）：排队消息的丢失窗口从
            // 「fold 可能跑整轮压缩的秒级」缩到读链的毫秒级；fold 与生成用预读链，输入分离传入，语义不变。
            if (receipts == null) withContext(NonCancellable) {
                flowHub.withFlow(
                    from = FlowModules.INBOX,
                    to = FlowModules.STORAGE,
                    label = "用户消息落库",
                    sessionId = sessionId,
                    runId = replyId,
                    fromPort = FlowPorts.INBOX_INGRESS,
                    toPort = FlowPorts.STORAGE_MESSAGES,
                    subTarget = "mio.db",
                ) {
                    // 落库口径：role 恒 User（模型历史锚），source 记「谁叫醒的」（RunSource 枚举名小写即 MessageSource 字面量）
                    parts = messageRepo.appendUser(
                        sessionId, userId, parts,
                        request.source.name.lowercase(),
                    ).parts
                    sessionRepo.touch(sessionId)
                }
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
            // 触顶同步压缩：越过触顶线时占用前台阻塞状态；失败直接报错停下，绝不强发超限上下文。
            val newText = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
            val sent = if (override == null && budget != null) {
                val compactHandle = flowHub.begin(
                    from = FlowModules.PROMPT,
                    to = FlowModules.COMPACTION,
                    label = "预算检查与前置压缩",
                    sessionId = sessionId,
                    runId = replyId,
                    subTarget = "pre_compaction",
                )
                try {
                    val outcome = budget.fold(
                        assistant = assistant,
                        sessionId = sessionId,
                        chain = history,
                        trigger = Trigger.Auto,
                        pendingInput = newText,
                        onStatus = { label ->
                            if (label != null) {
                                compactHandle.pulse(label = label)
                                listener.onActivityStarted(UserTurnPreparation.COMPACT_ACTIVITY_ID, UserTurnPreparation.COMPACT_STAGE, label)
                            } else {
                                listener.onActivityEnded(UserTurnPreparation.COMPACT_ACTIVITY_ID, UserTurnPreparation.COMPACT_STAGE)
                            }
                        },
                    )
                    when (outcome) {
                        is BudgetOutcome.Compressed -> compactHandle.finish(FlowPhase.OK, label = "上下文已压缩", count = outcome.chain.size.toLong())
                        is BudgetOutcome.Failed -> compactHandle.finish(FlowPhase.ERROR, label = "压缩失败", detail = { outcome.reason })
                        else -> compactHandle.finish(FlowPhase.OK, label = "无需压缩")
                    }
                    outcome
                } catch (e: CancellationException) {
                    compactHandle.finish(FlowPhase.CANCELLED)
                    throw e
                } catch (e: Throwable) {
                    compactHandle.finish(FlowPhase.ERROR, detail = { e.message })
                    throw e
                } finally {
                    compactHandle.close()
                }
            } else null
            if (sent is BudgetOutcome.Failed) {
                val reason = sent.reason?.takeIf(String::isNotBlank) ?: "压缩失败"
                listener.onTurnFailed("上下文压缩失败：$reason")
                return
            }
            val compressed = sent as? BudgetOutcome.Compressed
            val promptChain = compressed?.chain ?: history
            val compactReminder = compressed?.injectedContexts?.let {
                com.mine.mio.core.domain.lifecycle.SessionContextDiff()
                    .project(it, com.mine.mio.core.domain.lifecycle.SessionLifecycleSource.COMPACT)
            }
            val sessionReminders = if (compactReminder == null) request.sessionReminders else request.sessionReminders + compactReminder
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
                assistant = assistant,
                sessionConfig = effective,
                history = promptChain,
                userInput = if (automation == null || automation.recipe != null || automation.prompt.isNotBlank()) parts else listOf(ChatMessagePart.Text("自动化任务已触发。")),
                modelId = modelId,
                listener = listener,
                isMainSession = session.sessionType == com.mine.mio.core.model.SessionType.MAIN,
                receiptMessages = receipts?.messages.orEmpty(),
                sessionReminders = sessionReminders,
                resumed = request.resumed,
                // scope 只带 sessionId（会话行是模型/工具的唯一权威——带快照会遮蔽逐请求刷新）
                scope = GenerationScope(sessionId = sessionId),
                // 每步现读整个会话行——中途改模型/配置/工具下一步立刻生效
                sessionRefresher = if (override == null) ({ sessionRepo.getById(sessionId) }) else null,
                // 每步现读助手行——角色卡/背景改动下一个请求即生效（助手被删 = null ⇒ 回落冻结快照）
                assistantRefresher = {
                    (resolver.resolve(sessionId) as? SessionResolution.Resolved)?.assistant
                },
                landInputs = { inputs -> landInputs(sessionId, assistant.id.orEmpty(), inputs) },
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
    }

    // 前段已落库。插话和回执各自保留来源、稳定行 ID，同一批输入按槽位顺序依次落地。
    suspend fun landInputs(sessionId: String, assistantId: String, inputs: List<PendingInput>): String {
        val timeline = messageRepo.getTimeline(sessionId).messages
        val existing = timeline.mapTo(HashSet()) { it.id }
        val receiptIds = mutableListOf<String>()
        var written = 0
        try {
            for (input in inputs) {
                val id = if (input.kind == PendingKind.RECEIPT) receiptRowId(sessionId, input.id) else inboxRowId(input.id)
                if (input.kind == PendingKind.RECEIPT) receiptIds.add(id)
                if (id !in existing) {
                    messageRepo.appendUser(sessionId, id, input.deliveryParts(), input.source.name.lowercase())
                }
                written++
            }
            if (receiptIds.isNotEmpty()) messageRepo.setReceiptPlacement(receiptIds, ReceiptPlacement.SAME_RUN)
            reload(sessionId)
            val newReplyId = nextId()
            presenter.register(newReplyId, sessionId, assistantId)
            return newReplyId
        } catch (failure: Exception) {
            if (written > 0 && inputs.first().kind == PendingKind.STEER && inputs.last().kind == PendingKind.RECEIPT) {
                throw PartialStepInputWrite(inputs.take(written).takeWhile { it.kind == PendingKind.STEER }, failure)
            }
            throw failure
        }
    }

    private companion object {
        const val TAG = "Mio"
    }
}
