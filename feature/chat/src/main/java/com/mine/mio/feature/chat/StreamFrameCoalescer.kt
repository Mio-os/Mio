package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage

// 流式增量落屏合并窗口：窗口内多次增量只保留最后一次，到期补发一次，把落屏频率钉在帧率上。
// 帧含双槽：parts（内容快照）与实时统计（usage/stats）——两类事件各写各的槽、共一个窗口，
// 统计跳动与内容渲染天然同节奏，不多付一次重组。
// 只在主线程使用（HashMap 不加锁）；[clear] 丢弃待补发，收尾由 DB reload 归一化兜底。
internal class StreamFrameCoalescer(
    // 排一次尾随补发（生产实现：宿主 scope 上 launch { delay(STREAM_COALESCE_MS) }）
    private val scheduleFlush: (block: () -> Unit) -> Unit,
    // 真正落屏（写 _live）：每个窗口每个键至多一次
    private val onFlush: (key: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) -> Unit,
) {
    // 待补发帧：parts 与统计各自可空（只收到统计没收到内容 = 首请求已发出还没首 token）
    private class Frame(
        var parts: List<ChatMessagePart> = emptyList(),
        var hasParts: Boolean = false,
        var usage: TokenUsage? = null,
        var stats: GenerationStats? = null,
    )

    // 待补发帧（键 = 在飞生成的 replyId）
    private val pending = HashMap<String, Frame>()

    // 已排期的键（窗口内不重复排期，即「合并」本身）
    private val scheduled = HashSet<String>()

    // 提交一次内容快照：写 parts 槽，本窗口尚未排期则排一次
    fun submitParts(key: String, parts: List<ChatMessagePart>) = submit(key) { it.parts = parts; it.hasParts = true }

    fun snapshotParts(key: String): List<ChatMessagePart>? = pending[key]?.takeIf { it.hasParts }?.parts

    // 提交一次实时统计：只写统计槽（parts 槽保持帧内已知值，不得清空）
    fun submitStats(key: String, usage: TokenUsage, stats: GenerationStats) = submit(key) {
        it.usage = usage
        it.stats = stats
    }

    private fun submit(key: String, mutate: (Frame) -> Unit) {
        mutate(pending.getOrPut(key) { Frame() })
        if (!scheduled.add(key)) return
        scheduleFlush { flush(key) }
    }

    // 补发后帧留在 pending（不摘）：只来统计没来内容的窗口，帧要带着最后已知 parts 落屏——
    // 摘掉会让统计帧变空 parts，把流式气泡内容闪没。真正的清理在 [clear]（收尾统一入口）。
    private fun flush(key: String) {
        scheduled.remove(key)
        pending[key]?.let { onFlush(key, it.parts, it.usage, it.stats) }
    }

    // 收尾前强制把窗口内未落屏的最后 ≤16ms 帧刷入 _live，避免交接丢尾字与打断终态零重编复用（A12）。
    fun flushNow(key: String) {
        if (scheduled.remove(key)) {
            pending[key]?.let { onFlush(key, it.parts, it.usage, it.stats) }
        }
    }

    // 收尾：丢弃待补发（生成结束 / 停止 / 失败统一入口）
    fun clear(key: String) {
        pending.remove(key)
        scheduled.remove(key)
    }

    // 切节点全量清场：丢弃旧节点的全部待补发帧
    fun clearAll() {
        pending.clear()
        scheduled.clear()
    }
}

// 合并窗口宽度（约一帧 @60Hz）
internal const val STREAM_COALESCE_MS = 16L
