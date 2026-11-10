package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.session.BudgetOutcome
import com.mine.minechat.core.domain.session.ContextBudget
import com.mine.minechat.core.domain.task.SkipReason
import com.mine.minechat.core.domain.task.Trigger
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// 本轮发送该用哪条历史：摘要已接在缝上的新链 + 是否真压过（真压过 ⇒ 调用方需重载一次把摘要卡带上屏）。
internal data class SendHistory(val chain: List<ChatMessage>, val compressed: Boolean)

// 上下文压缩的聊天侧接线（判定与执行已下沉 core:agent/orchestrate/ContextBudgetImpl，T9.2）：
// 本类只剩 UI 壳——发送前钩子 / 手动档入口 + Skip/失败回音（文案在此，core 只带原因不带文案）。
// 铁律：失败绝不阻塞发送（forSend 不抛异常，只透传取消）；不碰 prompt 管线。
internal class ChatCompressor(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ChatUiState>,
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val messageRepo: MessageRepository,
    private val sessions: ChatSessionManager,
    private val writer: ChatTimelineWriter,
    // 压缩决策口（T9.2）：判定 + 执行全在 core；本壳只映射回音。
    private val budget: ContextBudget,
    // 压缩失败的降级提示（发送路径上失败 = 本轮照发，用户需知情）。
    private val errorEvents: MutableSharedFlow<String>,
    // 手动压缩成功的轻提示。
    private val noticeEvents: MutableSharedFlow<String>,
) {

    // 发送前钩子（自动档）：未越闸 / 无可压 / 失败 / 超时 ⇒ 原链照发。
    // chain = 发送瞬间快照的完整链（含已折叠老行）。
    suspend fun forSend(
        assistant: Assistant,
        sessionId: String,
        chain: List<ChatMessage>,
        pendingInput: String,
    ): SendHistory {
        val outcome = budget.fold(assistant, sessionId, chain, Trigger.Auto, pendingInput)
        return when (outcome) {
            is BudgetOutcome.Compressed -> SendHistory(outcome.chain, true)
            is BudgetOutcome.Skipped -> {
                // 自动档 Skip 静默（notifySkip 内部判 Manual 才出声，语义与下沉前一致）
                notifySkip(Trigger.Auto, outcome.reason)
                SendHistory(chain, false)
            }
            is BudgetOutcome.Failed -> {
                notifyFailure(Trigger.Auto, outcome.reason)
                SendHistory(chain, false)
            }
        }
    }

    // 手动档（配置窗「立即压缩」）：压当前显示会话，每条 Skip/失败都给 Snackbar（自动档静默）。
    // 生成中不受理（链正在追加，压缩边界当场作废）。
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
            when (val outcome = budget.fold(assistant, sessionId, chain, Trigger.Manual, pendingInput = "")) {
                is BudgetOutcome.Compressed -> {
                    noticeEvents.tryEmit("已压缩历史：${outcome.foldedCount} 条折叠为摘要")
                    // 手动档没有随后的生成收尾来重载 ⇒ 这里自己刷一次，摘要卡当场可见
                    sessions.reload(sessionId)
                }
                is BudgetOutcome.Skipped -> notifySkip(Trigger.Manual, outcome.reason)
                is BudgetOutcome.Failed -> notifyFailure(Trigger.Manual, outcome.reason)
            }
        }
    }

    // 手动档的「没压成」回音（自动档静默）；文案对应各自门禁，逐条给。
    private fun notifySkip(trigger: Trigger, reason: SkipReason?) {
        if (trigger != Trigger.Manual || reason == null) return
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

    private fun notifyFailure(trigger: Trigger, reason: String?) {
        val text = reason?.takeIf { it.isNotBlank() } ?: "压缩失败"
        errorEvents.tryEmit(
            if (trigger == Trigger.Auto) "压缩失败：$text（本轮仍用原历史发送）" else "压缩失败：$text",
        )
    }
}
