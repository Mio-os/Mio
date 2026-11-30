package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.domain.automation.RoundAutomation
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.log.MineLog

// 回合自动化兼容插槽：将旧 RoundAutomation（before/after）封装为标准可插拔钩子，
// 后续清理旧回合自动化时只需取消注册本钩子，无需触碰核心执行器。
class RoundAutomationTurnHook(
    private val automation: Lazy<RoundAutomation>,
    private val onAttached: suspend (String) -> Unit = {},
) : TurnLifecycleHook {
    override val id: String = HOOK_ID
    override val priority: Int = 60

    override fun appliesTo(context: TurnLifecycleContext): Boolean =
        context.runMode == RunMode.FREE && context.isMainSession

    override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
        val turn = context.turn
        turn.reportActivity(TurnActivity(HOOK_ID, "BEFORE_REPLY", "前置自动化"))
        val pre = automation.value.before(
            identity = turn.identity,
            assistant = turn.assistant,
            config = turn.config,
            modelId = turn.modelId,
            history = turn.history(),
            input = turn.input,
        )
        if (pre.text.isBlank() && pre.attachments.isEmpty() && pre.modelImages.isEmpty()) {
            return TurnBeforeResult.PASS
        }
        return TurnBeforeResult.Continue(
            attachments = pre.attachments,
            promptAdditions = listOfNotNull(pre.text.takeIf { it.isNotBlank() }),
            modelImages = pre.modelImages,
        )
    }

    override fun onTurnCommitted(context: TurnCommittedContext) {
        runCatching {
            automation.value.after(context.sessionId, context.replyId, context.source, context.context) {
                onAttached(context.sessionId)
            }
        }.onFailure { MineLog.w("RoundAutomationTurnHook", "提交后置回合自动化失败", it) }
    }

    companion object {
        const val HOOK_ID = "builtin.round_automation"
    }
}
