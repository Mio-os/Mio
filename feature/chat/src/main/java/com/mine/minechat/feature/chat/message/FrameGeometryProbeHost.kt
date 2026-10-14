package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.mine.minechat.core.model.log.MineLog
import java.util.Locale

/**
 * 逐帧几何采集的 **composable 挂载层**（[FrameGeometryProbe] 的伴生；TODO(debug) 结案后随其整体移除）。
 * 2026-10-14 从 FrameGeometryProbe.kt 拆出（该文件加键盘窗后破 300 硬门）；
 * 同日键盘二轮：键盘窗子探针 [FrameGeometryImeProbe] 亦住本文件（主件只留发送轮双窗）。
 */

/**
 * 单个元素的几何持有者（每实例一份，自带单调序号）。TODO(debug) 结案后删。
 * 只在 [onGloballyPositioned] 里写 @Volatile 字段 —— **不触发重组**，零重组代价。
 */
internal class GeoNode(val label: String) {
    val seq: Int = FrameGeometryProbe.nextSeq()

    @Volatile
    var height: Int = -1

    @Volatile
    var top: Float = Float.NaN

    internal fun modifier(): Modifier =
        if (FrameGeometryProbe.GEO_ON) {
            Modifier.onGloballyPositioned { coords ->
                top = coords.positionInRoot().y
                height = coords.size.height
            }
        } else {
            Modifier
        }
}

/** 取（或建）本元素的几何节点，并纳入登记处。TODO(debug) 结案后删。 */
@Composable
internal fun rememberGeoNode(label: String): GeoNode {
    val node = remember(label) { GeoNode(label) }
    DisposableEffect(node) {
        FrameGeometryProbe.register(node)
        onDispose { FrameGeometryProbe.unregister(node) }
    }
    return node
}

/**
 * 键盘窗子探针（2026-10-14，随主探针 [FrameGeometryProbe] 结案整体移除）：与发送轮双窗独立——
 * 键盘随点随开，等不了 arm()。首个 inset 变化武装 64 帧窗口，落盘自灭（下次手势首个 delta 再武装）。
 * 状态被主探针 sample() 读取（imeH / VP 口径无关）；标记由 effects 收集器（noteImeInset/noteImeSend）
 * 与 ScrollDirector（noteImeDeltaExec/noteImeDrop）打——**send 与 exec 分离**，丢没丢一目了然。
 */
internal object FrameGeometryImeProbe {
    private const val TAG = "GeoProbe"

    /** 当前 IME 高度 px（effects 收集器逐 delta 报入）。 */
    @Volatile
    internal var heightPx = 0
        private set

    /** 最近一次 ImeDelta 入队（send）时刻（纳秒）。 */
    @Volatile
    private var lastSendNanos = 0L

    /** 最近一次 ImeDelta 挂起滚动执行完时刻（纳秒）。 */
    @Volatile
    private var lastDeltaNanos = 0L

    /** 键盘窗武装 id：闲时首个 inset 变化递增（作 [LaunchedEffect] 键）。⚠ 布尔键的坑（键盘六轮
     *  实测漏采）：窗口结束置假与下一动武装若落在同一帧间隙，重组观测不到假态、效应不重启——
     *  紧跟开窗结束的收起窗整段漏采。单调 id 必变键，效应必重启。 */
    internal var windowId by mutableStateOf(0)
        private set

    /** 采集循环占用中（仅武装门闩，非组合态——不触发重组）。 */
    @Volatile
    private var running = false

    /** IME inset 变化：更新当前高度；窗口闲时首个变化武装之（同一次开/收动画内的后续 delta 只更新高度）。 */
    internal fun noteImeInset(heightPx: Int) {
        if (!FrameGeometryProbe.GEO_ON) return
        this.heightPx = heightPx
        if (!running) {
            running = true
            windowId++
        }
    }

    /** ImeDelta 已入队（effects 收集器）——与执行标记分离。 */
    internal fun noteImeSend() {
        if (!FrameGeometryProbe.GEO_ON) return
        lastSendNanos = System.nanoTime()
    }

    /** ImeDelta 挂起滚动已执行完（`ScrollDirector`）。 */
    internal fun noteImeDeltaExec() {
        if (!FrameGeometryProbe.GEO_ON) return
        lastDeltaNanos = System.nanoTime()
    }

    /** ImeDelta 真丢弃（脱离阅读闸，`ScrollDirector`）——直接落一行。 */
    internal fun noteImeDrop() {
        if (!FrameGeometryProbe.GEO_ON) return
        MineLog.w(TAG, "GEO ImeDelta 丢弃（脱离阅读）")
    }

    /** send 距本帧毫秒；无记录 -1。 */
    internal fun sinceSendMs(frameNanos: Long): Long =
        if (lastSendNanos == 0L) -1L else (frameNanos - lastSendNanos) / 1_000_000

    /** 执行距本帧毫秒；无记录 -1。 */
    internal fun sinceDeltaMs(frameNanos: Long): Long =
        if (lastDeltaNanos == 0L) -1L else (frameNanos - lastDeltaNanos) / 1_000_000

    /** 键盘窗采集循环（自首个 inset 变化起 64 帧后落盘自灭；与发送轮双窗互不相干，可并行）。 */
    internal suspend fun run(
        listState: LazyListState,
        followState: FollowState,
        padding: State<Float>,
    ) {
        val ring = ArrayDeque<String>()
        var n = 0
        while (n < 64) {
            withFrameNanos { frameNanos ->
                n++
                ring.addLast(FrameGeometryProbe.sample(listState, followState, padding.value, frameNanos))
            }
        }
        if (ring.isNotEmpty()) {
            MineLog.w(TAG, "GEO 键盘窗开始 帧数=${ring.size} (自首个 inset 变化起)")
            ring.forEachIndexed { i, s ->
                MineLog.w(TAG, String.format(Locale.US, "GEO f=%+03d %s", i, s))
            }
            MineLog.w(TAG, "GEO 键盘窗结束")
        }
        running = false
    }
}

/**
 * 逐帧几何采集的挂载点（与 `ThinkingTimeline.send` 的开轮联动）。TODO(debug) 结案后删。
 *
 * [followState] / [bottomPaddingPx] 与 `MessageList` 内 FAB / 跟随观察器同源同式
 * （锚线 = 视口底 − 底部 contentPadding），保证「越线」与那两处判定口径一致。
 * 键盘窗（2026-10-14）：首个 IME inset 变化武装 → 64 帧 → 落盘自灭（与发送轮双窗独立可并行）。
 */
@Composable
internal fun FrameGeometryProbeHost(
    listState: LazyListState,
    followState: FollowState,
    bottomPaddingPx: Float,
) {
    // 活值 padding（键盘八轮）：采样帧帧读当前值——旧版按窗口起始冻参，越线带 ±872 固定假象
    val latestPad = rememberUpdatedState(bottomPaddingPx)
    // armed 作 key：置真即启动采集循环，落盘后置假自动取消
    LaunchedEffect(FrameGeometryProbe.armed) {
        if (FrameGeometryProbe.armed) FrameGeometryProbe.run(listState, followState, latestPad)
    }
    // windowId 作 key：武装即递增 = 键必变、效应必重启（布尔键同帧翻转重组观测不到，会漏采）；
    // 初始 id=0 的首组合跳过，武装后 id≥1 才起循环
    LaunchedEffect(FrameGeometryImeProbe.windowId) {
        if (FrameGeometryImeProbe.windowId > 0) FrameGeometryImeProbe.run(listState, followState, latestPad)
    }
}
