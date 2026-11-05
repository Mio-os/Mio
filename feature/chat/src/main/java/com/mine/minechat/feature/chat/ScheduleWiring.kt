package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// 定时唤醒投递接线：收 ScheduleRuntime.wakes 直接交内核（kernel.submit(source=SCHEDULE)），
// 不伪造用户发送、不看会话是否在屏；提交成功即 confirm，由内核排队执行。
internal class ScheduleWiring(
    private val runtime: ScheduleRuntime,
    private val programmatic: ChatProgrammaticTurns,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            runtime.wakes.collect { schedule ->
                val accepted = programmatic.submit(
                    sessionId = schedule.sessionId,
                    // 模型侧框定：定时轮的正文自述「这是定时唤醒」——不靠 source 隐式注入 prompt
                    parts = listOf(ChatMessagePart.Text("[定时唤醒] ${schedule.message}")),
                    source = RunSource.SCHEDULE,
                )
                // 受理即确认：内核已拥有这一轮（排队也算送达），避免 30s 后重复投递
                if (accepted) runCatching { runtime.confirm(schedule) }
            }
        }
    }
}
