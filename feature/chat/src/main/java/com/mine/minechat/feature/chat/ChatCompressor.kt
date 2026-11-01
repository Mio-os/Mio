package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.runtime.resolveModelId
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.task.CompressConfig
import com.mine.minechat.core.domain.task.CompressionBudget
import com.mine.minechat.core.domain.task.CompressionOutcome
import com.mine.minechat.core.domain.task.CompressionPlanner
import com.mine.minechat.core.domain.task.ContextCompressor
import com.mine.minechat.core.domain.task.Decision
import com.mine.minechat.core.domain.task.FoldPlan
import com.mine.minechat.core.domain.task.SkipReason
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.domain.task.Trigger
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

/** 本轮发送该用哪条历史：摘要已接在缝上的新链 + 是否真压过（真压过 ⇒ 调用方需重载一次把摘要卡带上屏）。 */
internal data class SendHistory(val chain: List<ChatMessage>, val compressed: Boolean)

/**
 * 上下文压缩的聊天侧接线（阶段 4）：把「判定 → 生成摘要 → 落摘要行 → 给出本轮该用的链」收成一个协作类。
 * **手动**（配置窗「立即压缩」）与**自动**（发送前钩子）共用同一份实现 —— 二者只差 `Trigger`，
 * 门禁全在 [CompressionPlanner.decide] 里，本类**不重写任何判定**
 * （判定口径 = `design/功能/自动压缩/方案.md` §3.3；本类只负责**装弹**：把两把尺子要的输入凑齐）。
 *
 * 两条铁律：
 *  ① **失败绝不阻塞发送**（`功能/上下文压缩/方案.md` §5.1 失败降级放行）：[forSend] 不向调用方抛异常，任何失败/超时都退化为
 *    「本轮用原历史照发 + 一条 Snackbar」。唯一透传的是 [CancellationException]（取消语义不得被改写）。
 *  ② **不碰 prompt 管线**：本类只落一条摘要行 + 返回内存版的那条链，prompt 侧的折叠缝识别在
 *    `ChainWindow.promptWindow`（[ChatPromptAssembler][com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler] 消费）——压缩不注入 prompt、不改四件套语义。
 *
 * 提示文案用中文字面量而非 `stringResource`：本类是宿主侧的**非组合**代码（拿不到 Context），
 * 与既有两条事件总线（「已切换助手，本次发送已取消」/「功能正在开发」）同一先例。
 * 卡片与按钮上的静态文案仍走 strings.xml（那些在 Composable 里）。
 */
internal class ChatCompressor(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    /** 压缩四件读会话 config 快照（#47；无会话 = 回退助手一次）。 */
    private val sessionRepo: SessionRepository,
    private val messageRepo: MessageRepository,
    /** 只为取**分母**（聊天模型的上下文窗口，§3.4）——判定用的那条链与它无关。 */
    private val modelRepo: ModelRepository,
    private val settingsRepo: SettingsRepository,
    private val sessions: ChatSessionManager,
    private val writer: ChatTimelineWriter,
    private val engine: ContextCompressor,
    /** 第⑥触发器（P4-T7）：摘要行落库成功后通知沉淀调度器（有 pending 才跑）。 */
    private val consolidation: MemoryConsolidationScheduler,
    /** 压缩失败的降级提示（发送路径上失败 = 本轮照发，用户需知情）。 */
    private val errorEvents: MutableSharedFlow<String>,
    /** 手动压缩成功的轻提示。 */
    private val noticeEvents: MutableSharedFlow<String>,
) {

    /**
     * 发送前钩子（自动档，§5.1 滞回 + 先压后发）：未越闸 / 无可压 / 失败 / 超时 ⇒ **原链照发**。
     * [chain] = 发送瞬间快照的**完整链**（含已被折叠的老行，判定与预算各自按折叠缝取窗口）。
     */
    suspend fun forSend(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        pendingInput: String,
    ): SendHistory {
        val folded = fold(assistant, sessionId, chain, Trigger.Auto, pendingInput)
        return SendHistory(folded ?: chain, folded != null)
    }

    /**
     * 手动档（配置窗「立即压缩」，§5.2）：压当前**显示**会话。用户点了按钮就必须有回音 ——
     * 每一条 Skip 与失败都给 Snackbar（自动档反之，静默）。
     * 生成中不受理（与消息级操作同一门卫）：那时链正在被追加，压缩边界当场作废。
     */
    fun compressNow() {
        val sessionId = uiState.value.sessionId
        if (sessionId.isNullOrBlank()) {
            errorEvents.tryEmit("当前会话还没有可压缩的历史")
            return
        }
        if (writer.isGenerating(sessionId)) {
            errorEvents.tryEmit("正在生成回复，等这轮结束后再压缩")
            return
        }
        scope.launch {
            val assistant = assistantRepo.getById(selection.currentAssistantId.value) ?: return@launch
            val chain = messageRepo.getTimeline(sessionId).messages
            if (fold(assistant, sessionId, chain, Trigger.Manual, pendingInput = "") != null) {
                // 手动档没有随后的生成收尾来重载 ⇒ 这里自己刷一次，摘要卡当场可见
                sessions.reload(sessionId)
            }
        }
    }

    /**
     * 判定 + 执行。返回接好摘要的**新链**，或 `null` = 本轮不压（原链照用）。
     *
     * 提示分工：Skip 与失败**只对手动档出声**（自动档的「没越闸 / 无可压」是正常工作态，出声 = 噪音）。
     */
    private suspend fun fold(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        trigger: Trigger,
        pendingInput: String,
    ): List<ChatMessage>? {
        // #47 零引用：四件全读会话快照，缺快照才回退助手一次。
        // 会话行不在 = 刚被删除（删除与发送赛跑）：不再压缩，直接原链返回，让发送链的墓碑门卫收尾。
        val session = sessionRepo.getById(sessionId) ?: return null
        val sessionConfig = PromptRouteResolver.effectiveConfig(session.config, assistant)
        // **分母取哪个模型行：走与发送链路同一个解析序**。
        // 旧写法是 `assistant.modelId`（助手出厂模型），而真正发请求的是
        // `resolveModelId(scope, session.modelId, 选中态, assistant)`（见 GenerationScope.kt）——
        // 用户在会话里切了模型/只给该模型填了窗口时，压缩会按**另一个模型**的窗口算分母，
        // 与输入栏上下文环（读当前生效模型）对不上账。此处 scope = null（压缩无无头覆盖）。
        val chatModelId = resolveModelId(
            scope = null,
            sessionModelId = session.modelId,
            selectedModelId = selection.currentModelId.value,
            assistant = assistant,
        )
        val config = CompressConfig(
            modelId = TaskModelResolver.compressModelId(sessionConfig),
            // 分母 = 聊天模型的窗口（不是压缩模型的，二者常差十倍）；未手填按默认 262000，模型行缺失 ⇒ 0 ⇒ decide 拦下
            windowTokens = TaskModelResolver.chatWindowTokens(modelRepo.getById(chatModelId)),
            triggerPercent = sessionConfig.compressTriggerPercent,
            // 保留比例的分母是**本次实际上下文**，由 decide 内部的 budgetTokens 承担
            keepPercent = sessionConfig.compressKeepPercent,
            // 原样摘来不夹范围：生效值由 CompressionPlanner.effectiveRatio 一处解析
            ratio = sessionConfig.compressRatio,
        )
        val budget = CompressionBudget.historyTokens(chain, pendingInput)
        return when (val decision = CompressionPlanner.decide(chain, config, trigger, budget)) {
            is Decision.Skip -> {
                notifySkip(trigger, decision.reason)
                null
            }
            is Decision.Compress -> run(assistant, sessionId, chain, decision.plan, trigger)
        }
    }

    /** 一次真压缩：引擎 → 落摘要行 → 内存里把摘要接回缝上（顺序即契约，见方案 §4.1 顺序不变量）。 */
    private suspend fun run(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        plan: FoldPlan,
        trigger: Trigger,
    ): List<ChatMessage>? {
        val profile = settingsRepo.userProfile.first()
        val macro = MacroContext(user = profile.name, char = assistant.name)
        val outcome = try {
            engine.compress(plan, macro, Locale.getDefault().toLanguageTag())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return notifyFailure(trigger, e.message)
        }
        // 失败即整体失败（§7.2）：`Failed` 无半截文本，本轮原链照发
        val success = when (outcome) {
            is CompressionOutcome.Failed -> return notifyFailure(trigger, outcome.reason)
            is CompressionOutcome.Success -> outcome
        }

        return try {
            val row = messageRepo.insertSummary(
                sessionId = sessionId,
                id = sessions.nextId(),
                content = success.content,
                foldedFromId = plan.foldedFromId,
                foldedToId = plan.foldedToId,
                modelId = success.modelId,
            )
            // 第⑥触发器（P4-T7）：摘要行落库成功 = 老历史刚被折进摘要，此刻整理一轮收益最高
            consolidation.onContextCompacted(sessionId)
            val newChain = plan.applyTo(chain, row)
            if (trigger == Trigger.Manual) {
                noticeEvents.tryEmit("已压缩历史：${foldedRealCount(plan)} 条折叠为摘要")
            }
            newChain
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 落库门卫（四条）/ 接缝不匹配：链在判定与落库之间被改过 ⇒ 本轮不压，绝不半途改 prompt
            notifyFailure(trigger, e.message)
        }
    }

    /** 折叠区里的**真消息**条数（不含被吸收的上一条摘要行——提示文案说的是「几条对话」）。 */
    private fun foldedRealCount(plan: FoldPlan): Int = plan.foldedMessages.count { !CompressionPlanner.isSummary(it) }

    /**
     * 手动档的「没压成」回音（自动档静默：没越线/无可压是正常工作态）。
     * 文案对应各自的门禁，**逐条**给（`WindowNotConfigured` 现在只剩「聊天模型行不存在」一种来历：
     * 未手填窗口按默认 262000 计算；真正拿不到分母 ⇒ 必须说清去哪儿选模型）。
     */
    private fun notifySkip(trigger: Trigger, reason: SkipReason) {
        if (trigger != Trigger.Manual) return
        errorEvents.tryEmit(
            when (reason) {
                SkipReason.ModelNotConfigured ->
                    "未配置压缩模型，无法压缩。请到助手「模型配置 → 模型设置 → 压缩模型」中选择"
                SkipReason.WindowNotConfigured ->
                    "聊天模型未配置或已删除，压缩不可用。请先在助手「模型设置」里选择聊天模型"
                SkipReason.NothingToFold ->
                    "链尾这些内容还不够保留比例，没有可折叠的部分"
                SkipReason.FoldNotWorthIt ->
                    "可折叠的历史比摘要目标还小，压了反而更长"
                // 手动档不受「自动档开关 + 越线」这组门禁约束（decide 已豁免）；真到了也不静默
                else -> "当前不需要压缩"
            },
        )
    }

    private fun notifyFailure(trigger: Trigger, reason: String?): List<ChatMessage>? {
        val text = reason?.takeIf { it.isNotBlank() } ?: "压缩失败"
        errorEvents.tryEmit(
            if (trigger == Trigger.Auto) "压缩失败：$text（本轮仍用原历史发送）" else "压缩失败：$text",
        )
        return null
    }
}