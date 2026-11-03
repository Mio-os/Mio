package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 内容投影层（#10 / P6-C，2026-11-02——勿与 #64 的 P6 里程碑撞名：本类的「P6」是 #10 流式渲染分期）：
 * **订阅内核事件 → 更新 writer 的在飞内容 / 展示失败**。
 *
 * 内核只暴露事实；本类订阅后自主决定渲染方式：
 * - PartsSnapshot = "这是当前 parts 快照" → 找到该会话的在飞态 → 更新 parts → Compose 重组
 * - TurnFailed = "这一轮失败了" → 弹 Snackbar（不管谁发起——UI/ADB/定时/goal 失败都有回音）
 *
 * 与 caller 的 onDelta 回调并存（16ms 合帧去重，步骤 C 后由本类成为唯一驱动源）。
 */
internal class KernelEventProjection(
    private val kernel: AgentKernel,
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
                    // NodeStarted 不再在此消费——#64 P6 起节点进度是内核状态（KernelLive.flowNode），
                    // UI 从 kernel.liveFor 派生；本类只管「内容投影」（PartsSnapshot）与失败回音。
                    // TurnStarted/TurnEnded 由 caller 的 register/persistReply 处理（生命周期归 caller）
                    else -> {}
                }
            }
        }
    }
}
