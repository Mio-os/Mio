package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

// 在飞生成注册表 + 生成结果落库收尾：注册表键 = LiveGeneration.replyId（会话内唯一），
// [_live] 全项目只准本类写；流式增量经 StreamFrameCoalescer 落屏合并窗口（约一帧一次）。
internal class ChatTimelineWriter(
    private val _live: MutableStateFlow<Map<String, LiveGeneration>>,
    // 落屏合并窗口的排期（宿主注入 `scope.launch { delay(STREAM_COALESCE_MS); … }`）。
    scheduleFlush: (block: () -> Unit) -> Unit,
) {

    // 增量落屏合并器（每个窗口每个在飞生成至多写一次；判据与语义见 [StreamFrameCoalescer]）。
    private val coalescer = StreamFrameCoalescer(scheduleFlush = scheduleFlush, onFlush = ::commitParts)

    fun register(replyId: String, sessionId: String, assistantId: String) =
        register(LiveGeneration(replyId = replyId, sessionId = sessionId, assistantId = assistantId))

    // 指定会话的在飞生成态（UI 派生叠加用）。
    fun liveFor(sessionId: String?): LiveGeneration? = _live.value.liveFor(sessionId)

    // Return sampling includes the coalescer's current source without publishing or flushing it.
    fun sourceSnapshot(sessionId: String): LiveGeneration? {
        val live = liveFor(sessionId) ?: return null
        val parts = coalescer.snapshotParts(live.replyId) ?: return live
        return if (parts === live.parts) live else live.copy(parts = parts)
    }

    // 令牌维度的在飞态：收尾方（launcher）要在摘除前取「本轮所属会话」——插话送达按它走，不读显示态。
    fun live(token: String): LiveGeneration? = _live.value[token]

    // 指定会话是否有生成在飞（门卫与「停止」按钮唯一判据）。
    fun isGenerating(sessionId: String?): Boolean = _live.value.isGeneratingFor(sessionId)

    // 登记一次生成（点发送 / 点重生成瞬间**同步**调用：门卫立即生效，不等 suspend 的建会话/读库）。
    fun register(live: LiveGeneration) {
        _live.update { it + (live.replyId to live) }
    }

    // 把新会话槽位的生成态挂到真实会话 id 上（新会话首发的 ensureSession 之后调用）；句柄不变，无须重绑。
    fun attachSession(replyId: String, sessionId: String) {
        _live.update { m -> m[replyId]?.let { m + (replyId to it.copy(sessionId = sessionId)) } ?: m }
    }

    // 流式增量：交给合并窗口——窗口尾随补发，每个窗口至多落屏一次；[parts] 是全量快照，合并只影响「什么时候写」。
    fun updateParts(replyId: String, parts: List<ChatMessagePart>) {
        coalescer.submitParts(replyId, parts)
    }

    // 流式期实时统计（req 数 / token 估算 / 活体耗时）：与内容共用同一合并窗口，各写各的槽。
    fun updateLiveStats(replyId: String, usage: TokenUsage, stats: GenerationStats) {
        coalescer.submitStats(replyId, usage, stats)
    }

    // 真正写 [_live]（合并窗口的唯一落点）。O(1) 一次 map 覆盖，**不重建消息列表**——叠加由派生流按需做。
    private fun commitParts(replyId: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) {
        _live.update { m ->
            m[replyId]?.let { m + (replyId to it.copy(parts = parts, usage = usage, stats = stats)) } ?: m
        }
    }

    // 摘掉在飞态（收尾终局；幂等——落库路径与宿主 `finally` 都会调）。先丢弃待补发，防「已摘除又补写」。
    fun remove(replyId: String) {
        coalescer.clear(replyId)
        _live.update { it - replyId }
    }

}
