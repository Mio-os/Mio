package com.mine.mio.core.agent

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.session.TurnEndReason
import com.mine.mio.core.session.SessionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Agent 主循环：回合 → 步 → 工具 → 再决定的状态机（纯 JVM）。本类只做时序与事件，
// 外部能力全在 AgentPorts 背后；立即插话在步边界生效，领到时当前段就地收尾。
class AgentLoop<I>(
    private val ports: AgentPorts<I>,
    private val info: AgentSessionInfo,
    private val recorder: SessionRecorder = SessionRecorder.Noop,
    private val inbox: AgentInbox<I> = AgentInbox(),
    // 可选单回合步数上限：默认 null（不限，依赖死循环熔断与用户中断）；显式指定时到达上限后软着陆汇报进度。
    private val maxSteps: Int? = DEFAULT_MAX_STEPS,
    // 回合/步边界上报口；默认零成本。
    private val listener: AgentLoopListener = AgentLoopListener.None,
    // 四闸与续跑扩展点：pre-step / request / turn-stopping 在循环里执行；默认空 = 全放行。
    private val hooks: com.mine.mio.core.domain.tool.AgentHookBus =
        com.mine.mio.core.domain.tool.AgentHookBus.EMPTY,
    // Stop 钩子同轮续跑硬上限（对齐 ZCode MAX_STOP_HOOK_CONTINUATIONS = 3，防死循环）。
    private val maxStopContinuations: Int = DEFAULT_MAX_STOP_CONTINUATIONS,
) {

    // 投一条立即插话：当前轮下一个步边界生效（轮内注入）。返回 id 供撤回。
    fun steer(message: PromptMessage, preview: String = "", parts: List<ChatMessagePart>? = null): String =
        inbox.offerSteer(message, preview, parts)

    // 立即档快照（输入区「已就绪」判据）。
    val steers: kotlinx.coroutines.flow.StateFlow<List<InboxSteer>> get() = inbox.steers

    // 投一条排队：本轮完整收口后作为新用户消息开新一轮。返回 id 供撤回。
    fun followUp(message: PromptMessage, preview: String = "", parts: List<ChatMessagePart>? = null): String =
        inbox.offerTurn(message, preview, parts)

    // 排队档快照（输入区排队栏数据源）。
    val queued: kotlinx.coroutines.flow.StateFlow<List<InboxTurn>> get() = inbox.turns

    // 把一条排队项升级为立即插话（下一步生效）。
    fun promote(id: String): Boolean = inbox.promote(id)

    // 取一条待送达输入（宿主在整轮收口后调用）。
    fun takeNextPending(): List<PendingInput> = inbox.claim(ClaimTarget.TURN)

    // 跑一个回合；步边界领到立即插话时轮内注入继续（端口不支持则回退收段语义）。
    suspend fun run(input: I): AgentRunResult = runTurn(input)

    private suspend fun runTurn(input: I): AgentRunResult {
        recorder.turnStart(info.sessionId, info.assistantId, info.modelWireId)
        listener.onTurnStart(TURN)
        var step = 0
        try {
            var messages = ports.assemble(0, input)
            // 单回合 KV 静态前缀锁定：记录首拼配置指纹，step>0 仅在指纹变化（或端口返回 null）时重拼前缀。
            var lastPrefixRevision = ports.prefixRevision()
            // 逐请求重拼（REQ 级实时注入）：prefixLen = 上次组装产物条数，其后全部是本 RUN 在飞尾巴
            // （assistant 工具调用 / 工具结果 / 插话）。prefixFrozen = 本 RUN 已被轮间瘦身或溢出恢复
            // 改写过消息表——再重拼会冲掉清旧占位与摘要行，并可能每步重复触发摘要调用。
            var prefixLen = messages.size
            var prefixFrozen = false
            // 首步前端口不支持注入时推迟领取（步末收口支再处理），防步首重复 claim 死循环
            var deferSteer = false
            var afterTools = false
            var totalToolCalls = 0
            var stopContinuations = 0
            val requiredReceipts = mutableSetOf<String>()
            var waitingForReceipts = false
            while (true) {
                val requiredContext = if (requiredReceipts.isEmpty()) null else checkNotNull(ports.receiptContext(null))
                fun acceptsSteer(item: PendingInput): Boolean = requiredContext == null ||
                    ports.receiptContext(item)?.compatible(requiredContext) == true
                if (waitingForReceipts) {
                    inbox.awaitRequiredInput(requiredReceipts, checkNotNull(requiredContext), ::acceptsSteer)
                }
                val steers = when {
                    deferSteer -> emptyList()
                    requiredContext == null -> inbox.peekSteers()
                    else -> inbox.peekSteers().takeWhile(::acceptsSteer)
                }
                deferSteer = false
                val withinLimit = maxSteps == null || step < maxSteps
                val receipts = if (step >= 1 && withinLimit && (afterTools || waitingForReceipts || steers.isNotEmpty())) {
                    ports.receiptContext(steers.lastOrNull())?.let { inbox.claimStepReceipts(it, requiredReceipts) }.orEmpty()
                } else emptyList()
                val inputs = if (receipts.isEmpty()) steers else steers + receipts
                if (waitingForReceipts && inputs.isEmpty()) continue // 上提在唤醒后被撤回，继续挂起。
                waitingForReceipts = false
                if (inputs.isNotEmpty()) {
                    suspend fun land(): Boolean {
                        ports.finishSegment(AgentRunResult(AgentStatus.COMPLETED, step))
                        val accepted = try {
                            ports.onStepInputs(inputs)
                        } catch (failure: PartialStepInputWrite) {
                            inbox.confirmSteers(failure.persistedSteers)
                            throw failure.original
                        }
                        if (accepted) inbox.confirmSteers(steers)
                        if (receipts.isNotEmpty()) inbox.finishStepReceipts(persisted = accepted)
                        return accepted
                    }
                    val injected = if (receipts.isEmpty()) land() else withContext(NonCancellable) { land() }
                    if (!injected) {
                        check(requiredReceipts.isEmpty()) { "必需的子代理回执无法交付给当前任务" }
                        if (step == 0) {
                            deferSteer = true
                            continue
                        }
                        val done = AgentRunResult(AgentStatus.COMPLETED, step)
                        recorder.turnEnd(info.sessionId, TurnEndReason.COMPLETED, null)
                        listener.onCompleted(done)
                        return done
                    }
                    if (steers.isNotEmpty()) {
                        listener.onSteerClaimed(steers)
                        recorder.custom(info.sessionId, "steer/claimed", buildJsonObject {
                            put("step", step)
                            put("count", steers.size)
                        })
                    }
                    messages = messages + inputs.map { it.message }
                }
                // ★ 单回合 KV 静态前缀锁定：默认沿用首拼前缀；仅在配置指纹变化（用户真的修改了预设/配置）
                // 或端口未提供版本指纹（返回 null）时重拼前缀，原样接回本 RUN 尾巴。
                if ((step > 0 || inputs.isNotEmpty()) && !prefixFrozen) {
                    val currentRevision = ports.prefixRevision()
                    if (currentRevision == null || currentRevision != lastPrefixRevision) {
                        val tail = messages.subList(prefixLen, messages.size).toList()
                        val fresh = ports.assemble(step, input)
                        messages = fresh + tail
                        prefixLen = fresh.size
                        lastPrefixRevision = currentRevision
                    }
                }
                step++
                val limit = maxSteps
                if (limit != null && step > limit) {
                    val softLanding = messages + PromptMessage(
                        role = "user",
                        texts = listOf(
                            "已达到本次预设的最大执行步数（$limit 步），工具调用已暂停。" +
                                "请不要再调用任何工具，直接用纯文字向用户简明总结当前已完成的工作、关键发现以及剩余待办事项。",
                        ),
                    )
                    recorder.stepStart(info.sessionId, step)
                    recorder.promptAssembled(info.sessionId, step, info.modelWireId, softLanding)
                    listener.onStepStart(TURN, step)
                    val summary = ports.requestFinalSummary(step, softLanding)
                    recorder.assistantMessage(info.sessionId, step, summary.text, emptyList())
                    recorder.stepEnd(info.sessionId, step, summary.usage)
                    listener.onStepEnd(TURN, step)
                    if (summary.text.isNotBlank()) listener.onOutputReady(text = summary.text)
                    val done = AgentRunResult(AgentStatus.COMPLETED, limit)
                    ports.finish(done)
                    listener.afterTerminal { status ->
                        val reason = when (status) {
                            AgentStatus.COMPLETED -> TurnEndReason.COMPLETED
                            AgentStatus.ABORTED -> TurnEndReason.ABORTED
                            AgentStatus.FAILED -> TurnEndReason.FAILED
                        }
                        recorder.turnEnd(info.sessionId, reason, null)
                        if (status == AgentStatus.COMPLETED) listener.onCompleted(done)
                    }
                    return done
                }
                val activeAssistantId = info.assistantId.takeIf { it.isNotBlank() }
                val preStep = hooks.evaluatePreStep(step, messages, info.sessionId, activeAssistantId, info.runId)
                preStep.rejectedReason?.let { error("pre-step 被拒绝：$it") }
                if (preStep.messages !== messages) {
                    messages = preStep.messages
                    if (preStep.rewritten) prefixFrozen = true
                }
                recorder.stepStart(info.sessionId, step)
                recorder.promptAssembled(info.sessionId, step, info.modelWireId, messages)
                val requestGate = hooks.evaluateRequest(
                    step = step,
                    model = info.modelWireId,
                    sessionId = info.sessionId,
                    assistantId = activeAssistantId,
                    runId = info.runId,
                )
                requestGate.blockedReason?.let { error("request 被阻断：$it") }
                listener.onStepStart(TURN, step)
                val firstRequired = if (requiredReceipts.isEmpty()) -1 else receipts.indexOfFirst { it.id in requiredReceipts }
                val keepTail = if (firstRequired < 0) 0 else receipts.size - firstRequired
                val reqStartedNano = System.nanoTime()
                val result = ports.request(step, messages, keepTail, requestGate)
                hooks.notifyRequestAfter(
                    com.mine.mio.core.domain.tool.RequestAfterContext(
                        step = step,
                        modelId = requestGate.modelIdOverride ?: info.modelWireId,
                        textLength = result.text.length,
                        toolCallCount = result.toolCalls.size,
                        promptTokens = result.usage?.promptTokens ?: 0,
                        completionTokens = result.usage?.completionTokens ?: 0,
                        totalTokens = result.usage?.let { it.promptTokens + it.completionTokens } ?: 0,
                        durationMs = (System.nanoTime() - reqStartedNano) / 1_000_000L,
                        sessionId = info.sessionId,
                        assistantId = activeAssistantId,
                        runId = info.runId,
                    ),
                )
                receipts.forEach { requiredReceipts.remove(it.id) }
                // 端口回传的改写消息表立刻接管，下一步看到的就是它
                // （改写 = 溢出恢复等结构性变更 ⇒ 本 RUN 停止重拼，避免与压缩产物打架）
                result.rewritten?.let {
                    messages = it
                    prefixFrozen = true
                }

                recorder.assistantMessage(info.sessionId, step, result.text, result.toolCalls.map { it.id })
                recorder.stepEnd(info.sessionId, step, result.usage)
                listener.onStepEnd(TURN, step)
                if (result.text.isNotBlank()) listener.onOutputReady(text = result.text)

                if (result.toolCalls.isEmpty() || result.concludesTurn) {
                    // 文本可作为进度留在当前 run，等待被唤醒后再领取输入。
                    waitingForReceipts = requiredReceipts.isNotEmpty()
                    if (waitingForReceipts || inbox.hasSteer()) {
                        check(!waitingForReceipts || maxSteps == null || step < maxSteps) { "达到步数上限，尚有必需的子代理回执未读" }
                        afterTools = false
                        messages = messages + (result.assistant ?: assistantMessage(result))
                        continue
                    }
                    // 对齐 DsHerness agent/turn-stopping 与 ZCode Stop hook：收口前允许插件同轮注入续跑指令。
                    if (!result.concludesTurn && stopContinuations < maxStopContinuations && (maxSteps == null || step < maxSteps)) {
                        val stopDecision = hooks.turnStopping(
                            com.mine.mio.core.domain.tool.TurnStoppingContext(
                                sessionId = info.sessionId,
                                step = step,
                                continuationCount = stopContinuations,
                                lastAssistantText = result.text,
                                toolCallCount = totalToolCalls,
                                assistantId = activeAssistantId,
                                runId = info.runId,
                            ),
                        )
                        if (stopDecision is com.mine.mio.core.domain.tool.TurnStoppingDecision.Continue) {
                            stopContinuations++
                            recorder.custom(
                                info.sessionId,
                                "hook/stop-continue",
                                buildJsonObject {
                                    put("step", step)
                                    put("continuation", stopContinuations)
                                    stopDecision.reason?.let { put("reason", it) }
                                },
                            )
                            afterTools = false
                            messages = messages + (result.assistant ?: assistantMessage(result)) + stopDecision.injectedMessage
                            continue
                        }
                    }
                    // 真收口：排队不注入本轮，由宿主在本 run 结束后逐条作为新用户消息送出。
                    val done = AgentRunResult(AgentStatus.COMPLETED, step)
                    ports.finish(done)
                    listener.afterTerminal { status ->
                        val reason = when (status) {
                            AgentStatus.COMPLETED -> TurnEndReason.COMPLETED
                            AgentStatus.ABORTED -> TurnEndReason.ABORTED
                            AgentStatus.FAILED -> TurnEndReason.FAILED
                        }
                        recorder.turnEnd(info.sessionId, reason, null)
                        if (status == AgentStatus.COMPLETED) listener.onCompleted(done)
                    }
                    return done
                }
                listener.onTools(TURN, step, result.toolCalls.size)
                totalToolCalls += result.toolCalls.size
                result.toolCalls.forEach {
                    recorder.toolCall(info.sessionId, step, it.id, it.name, it.arguments.toString())
                }
                val tools = ports.executeTools(step, result.toolCalls)
                tools.outcomes.forEach {
                    it.requiredReceiptId?.let(requiredReceipts::add)
                    recorder.toolResult(info.sessionId, step, it.callId, it.isError, it.text)
                }
                // 视觉通道留痕：工具结果注入的模型可见图片数（审计面；完整请求另存 prompt 快照）
                tools.messages.count { it.role == "user" && it.images.isNotEmpty() }.takeIf { it > 0 }?.let { count ->
                    recorder.custom(
                        info.sessionId,
                        "tool/image-result",
                        buildJsonObject {
                            put("step", step)
                            put("images", count)
                        },
                    )
                }
                messages = messages + (result.assistant ?: assistantMessage(result)) + tools.messages
                val shrunk = com.mine.mio.core.domain.session.withTraceFields({ put("step", step) }) {
                    ports.beforeNextStep(step, messages)
                }
                val postStep = hooks.evaluatePostStep(step, shrunk, info.sessionId, activeAssistantId, info.runId)
                // 瘦身或步后钩子改写了结构（清旧占位/前缀摘要）⇒ 本 RUN 冻结重拼：
                // 重拼会以原始尾部覆盖压缩产物，且越线 RUN 会每步重复触发摘要调用。
                if (shrunk != messages || postStep.rewritten) prefixFrozen = true
                messages = postStep.messages
                afterTools = true
            }
        } catch (e: CancellationException) {
            listener.onTurnAborted()
            recorder.turnEnd(info.sessionId, TurnEndReason.ABORTED, null)
            throw e
        } catch (t: Throwable) {
            recorder.turnEnd(info.sessionId, TurnEndReason.FAILED, null)
            throw t
        }
    }

    private fun assistantMessage(result: AgentStepResult): PromptMessage = PromptMessage(
        role = "assistant",
        texts = listOfNotNull(result.text.takeIf { it.isNotBlank() }),
        toolCalls = result.toolCalls,
    )

    companion object {
        // 默认不设步数硬上限（对齐 docs/specs/agent-limits.md）；调用方可显式传入可选上限触发软着陆。
        val DEFAULT_MAX_STEPS: Int? = null
        const val DEFAULT_MAX_STOP_CONTINUATIONS = 3
        // 一次 run = 一个回合（多回合由宿主逐条 submit）。
        private const val TURN = 1
    }
}
