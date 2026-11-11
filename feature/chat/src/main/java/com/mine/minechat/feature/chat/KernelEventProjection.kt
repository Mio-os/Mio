package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 内容投影层：订阅内核事件 → 更新 writer 的在飞内容 / 展示失败——内核只暴露事实，渲染方式由本类决定；
// PartsSnapshot 更新在飞 parts（Compose 重组），TurnFailed 弹 Snackbar（不管谁发起的轮都有回音）。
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
                    is KernelEvent.LiveStats -> {
                        // 实时统计（req 数 / token 估算 / 活体耗时）：同款找在飞态，同窗口合并落屏
                        val live = writer.liveFor(event.sessionId) ?: return@collect
                        writer.updateLiveStats(live.replyId, event.usage, event.stats)
                    }
                    is KernelEvent.TurnFailed -> {
                        // 内核说"这一轮失败了" → 弹 Snackbar
                        errorEvents.tryEmit(event.message)
                    }
                    // NodeStarted 不在此消费——节点进度是内核状态（KernelLive.flowNode），UI 从 kernel.liveFor 派生；
                    // TurnStarted/TurnEnded 由 caller 的 register/persistReply 处理（生命周期归 caller）
                    else -> {}
                }
            }
        }
    }
}
