package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage

// 流式增量落屏合并窗口：窗口内多次增量只保留最后一次，到期补发一次，把落屏频率钉在合理帧率上。
// 1) 正文输出维持 16ms（60Hz）供打字机顺滑排空；活跃思考过程自动降频至 50ms（~20Hz），大幅降低长思考重组与重排开销；
// 2) 用户主动拖动/惯性滑动期间（scrollPaused=true）仅在后台合并最新快照、暂停往列表提交高度变更，
//    停手瞬间立刻同步刷出最新一帧；flushNow（收尾/停止）始终穿透，绝不丢尾字。
internal class StreamFrameCoalescer(
    // 按窗口时长排一次尾随补发（生产实现：宿主 scope 上 launch { delay(delayMs); block() }）
    private val scheduleFlushDelayed: (delayMs: Long, block: () -> Unit) -> Unit,
    // 真正落屏（写 _uiState）：每个窗口每个键至多一次
    private val onFlush: (key: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) -> Unit,
) {
    // 兼容旧单参排期构造（供单测与既有调用点复用）
    constructor(
        scheduleFlush: (block: () -> Unit) -> Unit,
        onFlush: (key: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) -> Unit,
    ) : this(scheduleFlushDelayed = { _, block -> scheduleFlush(block) }, onFlush = onFlush)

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

    // 滑动期暂缓落屏的键（停手瞬间立刻同步刷出）
    private val deferred = LinkedHashSet<String>()

    private var scrollPaused: Boolean = false

    // 提交一次内容快照：写 parts 槽，本窗口尚未排期则排一次
    fun submitParts(key: String, parts: List<ChatMessagePart>) = submit(key) { it.parts = parts; it.hasParts = true }

    fun snapshotParts(key: String): List<ChatMessagePart>? = pending[key]?.takeIf { it.hasParts }?.parts

    // 提交一次实时统计：只写统计槽（parts 槽保持帧内已知值，不得清空）
    fun submitStats(key: String, usage: TokenUsage, stats: GenerationStats) = submit(key) {
        it.usage = usage
        it.stats = stats
    }

    // 用户手指拖动 / 惯性滑动期间退让：暂缓往 UI 提交流式高度变化；停手瞬间立刻补齐全部积压键。
    fun setScrollPaused(paused: Boolean) {
        if (scrollPaused == paused) return
        scrollPaused = paused
        if (!paused && deferred.isNotEmpty()) {
            val keys = deferred.toList()
            deferred.clear()
            for (key in keys) {
                scheduled.remove(key)
                pending[key]?.let { onFlush(key, it.parts, it.usage, it.stats) }
            }
        }
    }

    private fun submit(key: String, mutate: (Frame) -> Unit) {
        val frame = pending.getOrPut(key) { Frame() }
        mutate(frame)
        if (scrollPaused) {
            deferred.add(key)
            return
        }
        if (!scheduled.add(key)) return
        scheduleFlushDelayed(delayFor(frame)) { flush(key) }
    }

    // 补发后帧留在 pending（不摘）：只来统计没来内容的窗口，帧要带着最后已知 parts 落屏——
    // 摘掉会让统计帧变空 parts，把流式气泡内容闪没。真正的清理在 [clear]（收尾统一入口）。
    private fun flush(key: String) {
        scheduled.remove(key)
        if (scrollPaused) {
            if (key in pending) deferred.add(key)
            return
        }
        pending[key]?.let { onFlush(key, it.parts, it.usage, it.stats) }
    }

    // 收尾前强制把窗口内未落屏的最后帧刷入（穿透滑动暂停），避免交接丢尾字与打断终态零重编复用（A12）。
    fun flushNow(key: String) {
        val hadScheduled = scheduled.remove(key)
        val hadDeferred = deferred.remove(key)
        if (hadScheduled || hadDeferred) {
            pending[key]?.let { onFlush(key, it.parts, it.usage, it.stats) }
        }
    }

    // 收尾：丢弃待补发（生成结束 / 停止 / 失败统一入口）
    fun clear(key: String) {
        pending.remove(key)
        scheduled.remove(key)
        deferred.remove(key)
    }

    // 切节点全量清场：丢弃旧节点的全部待补发帧
    fun clearAll() {
        pending.clear()
        scheduled.clear()
        deferred.clear()
    }

    private fun delayFor(frame: Frame): Long {
        val tail = frame.parts.lastOrNull()
        return if (tail is ChatMessagePart.Thinking && tail.finishedAt == null) {
            THINKING_STREAM_COALESCE_MS
        } else {
            STREAM_COALESCE_MS
        }
    }
}

// 正文合并窗口宽度（约一帧 @60Hz）
internal const val STREAM_COALESCE_MS = 16L

// 思考过程合并窗口宽度（~20Hz，长思考大幅降载同时保持顺滑可读）
internal const val THINKING_STREAM_COALESCE_MS = 50L
