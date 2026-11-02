package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.TurnJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * P6 投影层：**订阅内核事件 → 更新 writer 的在飞态 / 展示失败**。
 *
 * 内核只暴露事实；本类订阅后自主决定渲染方式：
 * - PartsSnapshot = "这是当前 parts 快照" → 找到该会话的在飞态 → 更新 parts → Compose 重组
 * - TurnFailed = "这一轮失败了" → 弹 Snackbar（不管谁发起——UI/ADB/定时/goal 失败都有回音）
 *
 * 与 caller 的 onDelta 回调并存（16ms 合帧去重，步骤 C 后由本类成为唯一驱动源）。
 */
internal class KernelEventProjection(
    private val kernel: AgentKernel<TurnJob>,
    private val writer: ChatTimelineWriter,
    private val errorEvents: kotlinx.coroutines.flow.MutableSharedFlow<String>,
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
                    is KernelEvent.TurnFailed -> {
                        // 内核说"这一轮失败了" → UI 自主决定：弹 Snackbar（P8-3：程序化轮失败不再静默）
                        errorEvents.tryEmit(event.message)
                    }
                    // #65 M2：流程节点进度 → 在飞态（列表底部转圈旁显示当前节点名；收口由 remove 整条清理）
                    is KernelEvent.NodeStarted -> {
                        val live = writer.liveFor(event.sessionId) ?: return@collect
                        writer.updateFlowNode(live.replyId, event.name)
                    }
                    // TurnStarted/TurnEnded 由 caller 的 register/persistReply 处理（生命周期归 caller）
                    else -> {}
                }
            }
        }
    }
}
