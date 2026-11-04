package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 定时唤醒投递接线（T3 / T1.6 收口）：收 [ScheduleRuntime.wakes]，**直接交内核**——
 * `kernel.submit(source=SCHEDULE)`，不再伪造用户发送、不再按「是否正在看该会话」丢弃。
 *
 * 语义变化（知情项）：过去只有目标会话正在屏上且空闲才投递，其余情况等下一轮 tick（v1 补投）；
 * 现在只要提交成功就 `confirm`，由内核排队执行——与 DSH「定时 = 向原会话投 followup」同构。
 * 代价：会话不在屏上时也会真实跑一轮（这正是「任意源唤醒」要的能力）。
 */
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
                    // 模型侧框定（对齐 DSH SCHEDULED_MESSAGE_FRAMING，2026-11-04）：定时轮的正文
                    // 自述「这是定时唤醒」——不靠 source 隐式注入 prompt；触发卡正文同款可见
                    parts = listOf(ChatMessagePart.Text("[定时唤醒] ${schedule.message}")),
                    source = RunSource.SCHEDULE,
                )
                // 受理即确认：内核已拥有这一轮（排队也算送达），避免 30s 后重复投递
                if (accepted) runCatching { runtime.confirm(schedule) }
            }
        }
    }
}
