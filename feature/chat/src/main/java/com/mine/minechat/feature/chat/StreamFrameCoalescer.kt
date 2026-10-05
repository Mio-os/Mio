package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessagePart

/**
 * 流式增量**落屏合并窗口**（性能债务 #10，2026-09-25）。
 *
 * 症状：provider 每吐一个字就是一次 `onDelta` ⇒ 一次 `_live` 写入 ⇒ 一次 `uiState` 派生
 * （`withLive` O(n)）⇒ 一次气泡重组（换肤对整条消息全量变换）⇒ 一次整段 Markdown 全量重解析。
 * 这一串**每 delta 付一遍**，与「屏幕能不能显示」无关——显示刷新率上限是一帧一次。
 * 合并窗口把它钉在帧率上（≤ [STREAM_COALESCE_MS] 一次），快模型（几百 delta/s）下省掉的是绝大部分。
 *
 * 语义（**尾随合并**，不是丢弃）：
 *  - 窗口内到达的多次增量只保留**最后一次**的 parts，窗口到期补发 ⇒ 显示的内容永远不会少一块；
 *  - 补发始终带着「最新那份 parts」，而 parts 是**全量快照**（非增量拼接）⇒ 合并无累积误差；
 *  - 收尾（[clear]）丢弃待补发：落库与屏上收尾走 `persistXxx → reload(sessionId)` 的 DB 归一化路径，
 *    **不依赖**这份待补发的 parts ⇒ 不存在「最后几个字被吞」的窗口（见 [ChatTimelineWriter] 收尾三步契约）。
 *
 * ⚠ 只在**主线程**使用（`HashMap` 不加锁）：调用方是宿主的 `Main.immediate` 生成流，同 [LruMap] 契约。
 * ⚠ [scheduleFlush] 必须真的执行传进去的 block（生产 = 宿主 scope 上 `launch { delay(…) }`）；
 * 若 scope 被取消则这一批不落屏——此时要么进程将死、要么收尾 reload 已兜底，两者都不需要它。
 */
internal class StreamFrameCoalescer(
    /** 排一次尾随补发（生产实现：`{ block -> scope.launch { delay(STREAM_COALESCE_MS); block() } }`）。 */
    private val scheduleFlush: (block: () -> Unit) -> Unit,
    /** 真正落屏（写 `_live`）：每个窗口每个键至多一次。 */
    private val onFlush: (key: String, parts: List<ChatMessagePart>) -> Unit,
) {
    /** 待补发的最新 parts（键 = 在飞生成的 replyId）。 */
    private val pending = HashMap<String, List<ChatMessagePart>>()

    /** 已排期的键（去重：窗口内不重复排期，这就是「合并」本身）。 */
    private val scheduled = HashSet<String>()

    /** 提交一次流式增量：写入待发，若本窗口尚未排期则排一次。 */
    fun submit(key: String, parts: List<ChatMessagePart>) {
        pending[key] = parts
        if (!scheduled.add(key)) return
        scheduleFlush { flush(key) }
    }

    private fun flush(key: String) {
        scheduled.remove(key)
        pending.remove(key)?.let { onFlush(key, it) }
    }

    /** 收尾：丢弃待补发（生成结束 / 停止 / 失败都走这里，避免「已摘除在飞态又补写」的幽灵）。 */
    fun clear(key: String) {
        pending.remove(key)
        scheduled.remove(key)
    }
}

/** 合并窗口宽度（约一帧 @60Hz）：既保住「一帧至多一次」，又把尾部延迟压到肉眼不可见。 */
internal const val STREAM_COALESCE_MS = 16L