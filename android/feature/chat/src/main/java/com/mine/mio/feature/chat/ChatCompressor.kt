package com.mine.mio.feature.chat

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.session.BudgetOutcome
import com.mine.mio.core.domain.session.ContextBudget
import com.mine.mio.core.domain.session.SessionResolution
import com.mine.mio.core.domain.session.SessionTaskResolver
import com.mine.mio.core.domain.task.SkipReason
import com.mine.mio.core.domain.task.Trigger
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

internal class ChatCompressor(
    private val scope: CoroutineScope,
    private val commands: com.mine.mio.core.domain.session.AgentCommands,
    private val errorEvents: MutableSharedFlow<String>,
    // 手动压缩成功的轻提示。
    private val noticeEvents: MutableSharedFlow<String>,
) {
    private val inFlightSessions = HashSet<String>()

    // 手动档（配置窗「立即压缩」）：压当前显示会话，每条 Skip/失败都给 Snackbar（自动档静默）。
    // 生成中不受理（链正在追加，压缩边界当场作废）；同一会话压缩在飞时防连点重入。
    fun compressNow(sessionId: String?) {
        if (sessionId.isNullOrBlank()) {
            errorEvents.tryEmit("当前会话还没有可压缩的历史")
            return
        }
        if (commands.busy(sessionId)) {
            errorEvents.tryEmit("正在生成回复，等这轮结束后再压缩")
            return
        }
        if (!inFlightSessions.add(sessionId)) return
        scope.launch {
            try {
                noticeEvents.tryEmit("正在压缩上下文…")
                val outcome = runSuspendCatching { commands.compress(sessionId) }
                    .onFailure { err ->
                        MineLog.w("ChatCompressor", "手动压缩上下文失败: $sessionId", err)
                        notifyFailure(Trigger.Manual, err.message)
                    }
                    .getOrNull() ?: return@launch
                when (outcome) {
                    is BudgetOutcome.Compressed -> {
                        noticeEvents.tryEmit("已压缩历史：${outcome.foldedCount} 条折叠为摘要")
                    }
                    is BudgetOutcome.Skipped -> notifySkip(Trigger.Manual, outcome.reason)
                    is BudgetOutcome.Failed -> notifyFailure(Trigger.Manual, outcome.reason)
                }
            } finally {
                inFlightSessions.remove(sessionId)
            }
        }
    }

    // 手动档的「没压成」回音（自动档静默）；文案对应各自门禁，逐条给。
    private fun notifySkip(trigger: Trigger, reason: SkipReason?) {
        if (trigger != Trigger.Manual || reason == null) return
        errorEvents.tryEmit(
            when (reason) {
                SkipReason.ModelNotConfigured ->
                    "未选择聊天模型，无法压缩。请先选择聊天模型"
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
