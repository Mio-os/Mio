package com.mine.minechat.feature.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 定时唤醒投递接线（T3）：进程级单例，收 [ScheduleRuntime.wakes] 并**只在目标会话正被查看**时投递——
 * 草稿为空且不在生成中 → 把 message 灌进草稿并走一次正常发送（= 显式用户消息拉起一轮）；
 * 其余情况不确认 → 条目保持到期态，下一轮 tick 重发，待用户回到该会话再投（v1 补投口径）。
 */
internal class ScheduleWiring(
    private val host: ChatGenerationHost,
    private val runtime: ScheduleRuntime,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            runtime.wakes.collect { schedule ->
                val state = host.uiState.value
                if (state.sessionId != schedule.sessionId) return@collect
                if (state.generating || state.awaitingFirstToken) return@collect
                if (state.draft.isNotBlank()) return@collect
                host.onDraftChange(schedule.message)
                host.onSendClick()
                runCatching { runtime.confirm(schedule) }
            }
        }
    }
}
