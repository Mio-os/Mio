package com.mine.mio.feature.chat.message

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.coroutines.isActive

// jank 阈值：稳态 60fps（帧 16.7ms）按 18ms 判丢帧；仅当活跃请求高刷且近 4 帧实测中位帧距 <= 10ms（确认硬件处于 120Hz 档）
// 才收紧至 11ms，既能捕获 120Hz 掉帧又绝不因 LTPO/ARR 回落 60Hz 产生误报洪流。
private const val JankFrameMs = 18L
private const val HighRefreshJankFrameMs = 11L
private const val HighRefreshMedianCeilingMs = 10L
private const val RollingFrameWindow = 4

internal fun resolveJankThresholdMs(
    highRefreshActive: Boolean,
    recentMedianFrameMs: Long,
): Long = if (highRefreshActive && recentMedianFrameMs in 1L..HighRefreshMedianCeilingMs) {
    HighRefreshJankFrameMs
} else {
    JankFrameMs
}

// 贴底首滑取证探针（标签 ChatScroll，随全局 ProbeGate 静默；MioApp 静默名单已有本标签）：
// 冷启动贴底 → 首次上滑「动一下→顿/跳→继续」的对拍时间线。事件行统一 t=<elapsedMillis>，
// 与 jank 帧（Choreographer 逐帧差分 Δ>24ms）按毫秒对齐。
// 发射走内存环形缓冲 + 后台线程批量落 MineLog（logcat + files/logs/mine.log）——主线程只入队、
// 零盘 IO（MineLog 文件汇点是调用线程同步写盘，逐帧直发会自己制造卡顿污染测量）。
internal object ChatScrollProbe {

    private const val TAG = "ChatScroll"

    // 环形缓冲行帽（丢最老；取证窗口足够）
    private const val BufferCap = 4000

    // 批量发射延迟：入队后由后台线程合并发射
    private const val DrainDelayMs = 250L

    private val lock = Any()
    private val buffer = ArrayDeque<String>()
    private var drainPending = false
    private var lastPadPx = -1f

    // 槽位号：每个 MessageList 组合实例一个（AnimatedContent 双槽/泄漏槽从此可分辨——「来源标清楚」）
    private val slotSeq = java.util.concurrent.atomic.AtomicInteger()
    fun nextSlot(): Int = slotSeq.incrementAndGet()

    // 节点号：每个气泡组合节点一个（同 id 气泡若存在两个节点，n= 分辨）
    private val nodeSeq = java.util.concurrent.atomic.AtomicInteger()
    fun nextNode(): Int = nodeSeq.incrementAndGet()

    // 后台发射线程：首条事件才生，闸关零开销
    private val drainHandler: Handler by lazy {
        Handler(HandlerThread("ChatScrollProbe").apply { start() }.looper)
    }

    // 记一个点事件（slot = 来源槽位号，0 = 无槽位语义的行）
    inline fun ev(event: String, slot: Int = 0, detail: () -> String = { "" }) {
        if (ProbeGate.scrollTraceOn) recordEvent(event, slot, detail())
    }

    private fun recordEvent(event: String, slot: Int, text: String) {
        val prefix = if (slot > 0) "s$slot " else ""
        append(
            if (text.isEmpty()) "t=${SystemClock.elapsedRealtime()} $prefix$event"
            else "t=${SystemClock.elapsedRealtime()} $prefix$event $text",
        )
    }

    // 滚动链每布局帧一行（对拍主时间线）：idx/off = 首可见项，fo = 测量自述的首项落位（viewport 坐标，
    // 与逐气泡节点真实落位对拍——两者背离 = 测量与落位各说各话，跳变定谳的关键读数），
    // ov = 末可见项探出锚线，vis = 可见项数，sum = 可见项高度合计
    fun pass(
        slot: Int,
        idx: Int,
        off: Int,
        fo: Int,
        ov: Float,
        touch: Boolean,
        prog: Boolean,
        following: Boolean,
        vis: Int,
        sum: Int,
        req: Boolean = false,
        can: Boolean = false,
        userScr: Boolean = false,
        tot: Int = 0,
    ) {
        if (!ProbeGate.scrollTraceOn) return
        append(
            "t=${SystemClock.elapsedRealtime()} s$slot pass idx=$idx off=$off fo=$fo ov=${ov.toInt()} " +
                "touch=$touch prog=$prog uScr=$userScr mode=${if (following) "F" else "D"} " +
                "req=$req can=$can vis=$vis tot=$tot sum=$sum",
        )
    }

    // jank 帧（Choreographer 差分；slot = 心跳宿主槽位）
    fun jank(slot: Int, deltaMs: Long) {
        if (!ProbeGate.scrollTraceOn) return
        append("t=${SystemClock.elapsedRealtime()} s$slot jank Δ=${deltaMs}ms")
    }

    // 底锚线 padding 变化（输入栏高度晚定 → 锚线挪动 → 钉底补滚的经典现场）
    fun padding(px: Float) {
        if (!ProbeGate.scrollTraceOn || px == lastPadPx) return
        lastPadPx = px
        ev("锚线padding") { "px=${px.toInt()}" }
    }

    // 主线程只入队；已排发射则不再重复排
    private fun append(line: String) {
        val handler = synchronized(lock) {
            if (buffer.size >= BufferCap) buffer.removeFirst()
            buffer.addLast(line)
            if (drainPending) null
            else {
                drainPending = true
                drainHandler
            }
        } ?: return
        handler.postDelayed(::drain, DrainDelayMs)
    }

    // 立即冲刷已入队缓冲（供导出日志或测试确定性取证使用）
    fun flush() = drain()

    // 后台批量发射（logcat + mine.log 均在后台线程）
    private fun drain() {
        val lines = synchronized(lock) {
            drainPending = false
            val out = ArrayList(buffer)
            buffer.clear()
            out
        }
        lines.forEach { MineLog.w(TAG, it) }
    }
}

// 每气泡每布局帧根坐标（顶 y / 高 h / 底 bottom），来源 = 槽位号 + 气泡 id + 节点号 n（同 id 双节点可分辨）：
// 顿/跳帧对拍「谁的位置跳了、跳多少」——列表级探针（idx/off/sum）只看得见聚合，逐气泡坐标才能点名。
// 坐标走 localToRoot（不取 boundsInRoot：后者按父级裁剪会误报，ListAnchor 同口径）；闸关不挂节点零开销。
// composed 仅为节点号记忆（探针专用，闸关整链不挂）。
internal fun Modifier.traceBubbleBounds(slot: Int, id: String): Modifier =
    if (ProbeGate.scrollTraceOn) composed {
        val node = remember { ChatScrollProbe.nextNode() }
        onGloballyPositioned { coords ->
            val y = coords.localToRoot(Offset.Zero).y
            ChatScrollProbe.ev("bubble", slot = slot) {
                "id=${id.takeLast(6)} n=$node y=${y.toInt()} h=${coords.size.height} bottom=${(y + coords.size.height).toInt()}"
            }
        }
    } else this

// jank 帧心跳：按 Compose MonotonicFrameClock（真机即 Android Choreographer VSync）逐帧差分，
// 结合近 4 帧实测帧距中位数动态匹配 60Hz/120Hz 门限，Δ>阈值记一行；随组合生命周期起停（每槽一个，sN 标源）。
internal class ChatScrollJankTicker(
    private val slot: Int,
    private val isHighRefreshActive: () -> Boolean = { false },
) {
    private var lastNanos = 0L
    private var lastDeltaMs = 0L
    private val recentDeltasMs = LongArray(RollingFrameWindow)
    private val scratchSorted = LongArray(RollingFrameWindow)
    private var recentCount = 0
    private var recentWriteIdx = 0

    fun reset() {
        lastNanos = 0L
        lastDeltaMs = 0L
        recentCount = 0
        recentWriteIdx = 0
    }

    fun onFrame(frameTimeNanos: Long) {
        if (lastNanos != 0L) {
            val ms = (frameTimeNanos - lastNanos) / 1_000_000L
            // 需完成完整窗口预热且前一帧仍在高刷区间，防止首帧误激活及 120Hz→60Hz 降档期多帧连续误报。
            val effectiveMedianMs = if (recentCount >= RollingFrameWindow && lastDeltaMs in 1L..HighRefreshMedianCeilingMs) {
                recentMedianMs()
            } else {
                JankFrameMs
            }
            val threshold = resolveJankThresholdMs(isHighRefreshActive(), effectiveMedianMs)
            if (ms > threshold) ChatScrollProbe.jank(slot, ms)
            if (ms > 0L) {
                lastDeltaMs = ms
                recentDeltasMs[recentWriteIdx] = ms
                recentWriteIdx = (recentWriteIdx + 1) % RollingFrameWindow
                if (recentCount < RollingFrameWindow) recentCount++
            }
        }
        lastNanos = frameTimeNanos
    }

    private fun recentMedianMs(): Long {
        if (recentCount == 0) return JankFrameMs
        for (i in 0 until recentCount) {
            scratchSorted[i] = recentDeltasMs[i]
        }
        scratchSorted.sort(0, recentCount)
        return scratchSorted[recentCount / 2]
    }
}

// 仅在设置页手动翻转「滚动逐帧追踪」开关时变化（滑行期间零重组），供 MessageList 挂载/摘除探针槽与气泡坐标。
@Composable
internal fun rememberScrollTraceProbeEnabled(): State<Boolean> {
    val state = remember { mutableStateOf(ProbeGate.scrollTraceOn) }
    DisposableEffect(Unit) {
        state.value = ProbeGate.scrollTraceOn
        val unlisten = ProbeGate.addListener { state.value = ProbeGate.scrollTraceOn }
        onDispose { unlisten() }
    }
    return state
}

// 组合期内挂 jank 心跳：支持运行期动态开关，关闭时立即撤除 VSync 监听（零每帧开销），
// 并在 ON_STOP / ON_START 复位帧基准时间戳，防止退后台再返回产生巨型伪卡帧。
@Composable
internal fun ChatScrollJankTickerHost(
    slot: Int,
    isHighRefreshActive: () -> Boolean = { false },
) {
    val enabled = rememberScrollTraceProbeEnabled().value
    if (!enabled) return
    val latestHighRefresh = rememberUpdatedState(isHighRefreshActive)
    val ticker = remember(slot) { ChatScrollJankTicker(slot) { latestHighRefresh.value() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ticker.reset() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { ticker.reset() }
    LaunchedEffect(ticker) {
        ticker.reset()
        while (isActive) {
            withFrameNanos { frameTimeNanos ->
                ticker.onFrame(frameTimeNanos)
            }
        }
    }
}
