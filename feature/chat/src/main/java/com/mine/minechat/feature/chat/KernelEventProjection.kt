package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.TurnJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * P6 投影层：**订阅内核事件 → 更新 writer 的在飞态**。
 *
 * 内核只暴露事实（PartsSnapshot = "这是当前 parts 快照"）；
 * 本类订阅后自主决定渲染方式（找到该会话的在飞态 → 更新 parts → Compose 重组）。
 *
 * 与 caller 的 onDelta 回调**并存不冲突**：两者写同一份 parts 数据，
 * writer 的 StreamFrameCoalescer（16ms 合帧）保证每帧至多一次落屏。
 * 步骤 C 验证稳定后退役 onDelta，由本类成为唯一驱动源。
 *
 * 覆盖范围：**所有来源**（UI / ADB / 定时 / goal / 子代理）的生成都经过这里——
 * 不管谁发起，只要用户在看目标会话，就能实时看到流式内容。
 */
internal class KernelEventProjection(
    private val kernel: AgentKernel<TurnJob>,
    private val writer: ChatTimelineWriter,
    scope: CoroutineScope,
) {
    init {
        scope.launch {
            kernel.events.collect { event ->
                when (event) {
                    is KernelEvent.PartsSnapshot -> {
                        // 找到该会话的在飞态；没注册（不在屏/已收口）= 静默跳过
                        val live = writer.liveFor(event.sessionId) ?: return@collect
                        writer.updateParts(live.replyId, event.parts)
                    }
                    // TurnStarted/TurnEnded 由 caller 的 register/persistReply 处理（生命周期归 caller）
                    // TextDelta/ThinkingDelta 是 PartsSnapshot 的子集，不单独消费
                    else -> {}
                }
            }
        }
    }
}
