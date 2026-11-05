package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessagePart

// 流式增量落屏合并窗口：窗口内多次增量只保留最后一次 parts，到期补发一次，把落屏频率钉在帧率上。
// 只在主线程使用（HashMap 不加锁）；[clear] 丢弃待补发，收尾由 DB reload 归一化兜底。
internal class StreamFrameCoalescer(
    // 排一次尾随补发（生产实现：宿主 scope 上 launch { delay(STREAM_COALESCE_MS) }）
    private val scheduleFlush: (block: () -> Unit) -> Unit,
    // 真正落屏（写 _live）：每个窗口每个键至多一次
    private val onFlush: (key: String, parts: List<ChatMessagePart>) -> Unit,
) {
    // 待补发的最新 parts（键 = 在飞生成的 replyId）
    private val pending = HashMap<String, List<ChatMessagePart>>()

    // 已排期的键（窗口内不重复排期，即「合并」本身）
    private val scheduled = HashSet<String>()

    // 提交一次流式增量：写入待发，本窗口尚未排期则排一次
    fun submit(key: String, parts: List<ChatMessagePart>) {
        pending[key] = parts
        if (!scheduled.add(key)) return
        scheduleFlush { flush(key) }
    }

    private fun flush(key: String) {
        scheduled.remove(key)
        pending.remove(key)?.let { onFlush(key, it) }
    }

    // 收尾：丢弃待补发（生成结束 / 停止 / 失败统一入口）
    fun clear(key: String) {
        pending.remove(key)
        scheduled.remove(key)
    }
}

// 合并窗口宽度（约一帧 @60Hz）
internal const val STREAM_COALESCE_MS = 16L