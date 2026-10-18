package com.mine.minechat.feature.chat.message.parts

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import java.util.Locale
import kotlin.math.abs

/**
 * **盒子弹窗全链路取证**（TODO(debug) 结案后整体移除；2026-10-18 十一拍：用户令「整个盒子全部打探针」）。
 *
 * ## 问题
 * 弹窗内手风琴展开「一帧帧的卡」，且五拍自适应高度后被放大。四路候选：
 *  - **A 点开帧懒组合**：点开项才组合整条思考链（首个 spike 帧）
 *  - **B 全列重测**：弹窗滚动列是普通 Column（非 lazy）——一项高度插值 ⇒ 每帧重测全部项
 *  - **C 窗口级 resize**：弹窗自适应高度 ⇒ 动画期每帧弹窗根高度变化（窗口重排+模糊重绘）
 *  - **D RevealBox 自身**：满尺寸测一次是否真命中缓存
 *
 * ## 手段（全部内存缓冲，主线程单线程纪律无锁；关弹窗一次性落盘——避免逐帧文件 IO 污染测量）
 *  - **帧时间轴**：OnPreDrawListener（被动、不产帧，静止期零记录）逐帧间隔 + 本帧内各路测量耗时
 *  - **B 路**：弹窗滚动列 Modifier.layout 计时（children 全量重测的每帧成本）
 *  - **D 路**：RevealBox Modifier.layout 计时（缓存命中应 <0.5ms）
 *  - **C 路**：弹窗根 onGloballyPositioned 高度差（每帧 Δh>0 即 resize）
 *  - **A 路**：手风琴点击 → 内容首布局的延迟（tap 帧组合 spike 的整帧代价）
 *
 * 平台口径帧相位（vsync/deadline/分相耗时）由 adb gfxinfo framestats 外部补齐，与本探针对拍。
 */
internal object BoxProbe {
    private const val TAG = "BoxProbe"
    private const val FRAME_CAP = 1200
    private const val WORST_N = 12
    private const val JANK_MS = 17.5

    /** 一帧记录：帧间隔 + 本帧内各路测量归因（predraw 开帧、下一次 predraw 收帧）。 */
    private class FrameRec {
        var dtMs = 0.0
        var rootMs = 0.0
        var rootCount = 0
        var revealMs = 0.0
        var revealCount = 0
        var revealH = 0
        var dialogH = 0
        var dialogHPrev = 0
        var scroll = -1
        var note = ""
    }

    private var open = false
    private var itemCount = 0
    private var truncated = false
    private var scrollState: ScrollState? = null
    private val frames = ArrayList<FrameRec>(FRAME_CAP)
    private var current: FrameRec? = null
    private var lastPreDrawNs = 0L
    private var lastDialogH = 0

    // A 路：tap → 内容首布局
    private var tapNanos = 0L
    private var tapItem = ""
    private val tapResults = ArrayList<String>()

    fun onOpen(items: Int, scroll: ScrollState?) {
        if (!ProbeGate.ON) return
        open = true
        itemCount = items
        truncated = false
        scrollState = scroll
        frames.clear()
        current = null
        lastPreDrawNs = 0L
        lastDialogH = 0
        tapResults.clear()
        MineLog.w(TAG, "弹窗开 items=$items 探针armed")
    }

    fun onClose() {
        if (!open) return
        open = false
        current?.let { finalize(it) } // 尾帧也收进来
        dump()
        frames.clear()
        current = null
        scrollState = null
        MineLog.w(TAG, "弹窗关：以上为本次全量取证")
    }

    /** 帧开关（OnPreDrawListener，主线程）：收上一帧、开新帧。 */
    fun onPreDraw(nowNs: Long) {
        if (!open) return
        current?.let {
            it.dtMs = (nowNs - lastPreDrawNs) / 1_000_000.0
            it.scroll = scrollState?.value ?: -1
            finalize(it)
        }
        if (frames.size >= FRAME_CAP) {
            if (!truncated) {
                truncated = true
                MineLog.w(TAG, "帧缓冲满 $FRAME_CAP，其后帧只汇总不入明细")
            }
            current = null
            lastPreDrawNs = nowNs
            return
        }
        current = FrameRec()
        lastPreDrawNs = nowNs
    }

    /** B 路：弹窗滚动列整树测量耗时（非 lazy 列每帧全量重测的直接量）。 */
    fun onRootMeasure(costNs: Long) {
        if (!open) return
        val rec = current ?: return
        rec.rootMs += costNs / 1_000_000.0
        rec.rootCount++
    }

    /** D 路：RevealBox 测量耗时（缓存命中应 <0.5ms；>1ms = 内容在重测）。 */
    fun onRevealMeasure(costNs: Long, hPx: Int) {
        if (!open) return
        val rec = current ?: return
        rec.revealMs += costNs / 1_000_000.0
        rec.revealCount++
        rec.revealH = hPx
    }

    /** C 路：弹窗根高度（Δh>0 的帧数 = 窗口级 resize 帧数）。 */
    fun onDialogSize(h: Int) {
        if (!open) return
        current?.let { it.dialogH = h }
        lastDialogH = h
    }

    /** A 路起点：手风琴点击（状态变更前记，归因到点击帧）。 */
    fun onAccordionTap(itemKey: String) {
        if (!open) return
        tapNanos = System.nanoTime()
        tapItem = itemKey
        current?.let { it.note = it.note + "tap:$itemKey " }
    }

    /** A 路终点：内容首次布局（tap → 首布局 = 点开帧组合 spike 的整帧代价）。 */
    fun onItemContentFirstLayout() {
        if (!open || tapNanos == 0L) return
        val latencyMs = (System.nanoTime() - tapNanos) / 1_000_000.0
        val key = tapItem
        tapNanos = 0L
        tapItem = ""
        current?.let { it.note = it.note + "首布局=+${f1(latencyMs)}ms " }
        tapResults += "点开[$key] →内容首布局 +${f1(latencyMs)}ms"
    }

    private fun finalize(rec: FrameRec) {
        rec.dialogHPrev = lastDialogH
        if (rec.dialogH == 0) rec.dialogH = lastDialogH
        frames += rec
    }

    private fun dump() {
        if (frames.isEmpty()) {
            MineLog.w(TAG, "弹窗关：无帧记录（全程未重绘）")
            return
        }
        val dts = frames.map { it.dtMs }.sorted()
        val janky = frames.count { it.dtMs > JANK_MS }
        val big = frames.count { it.dtMs > 33.0 }
        val resizeFrames = frames.count { abs(it.dialogH - it.dialogHPrev) > 0 }
        val rootMax = frames.maxOf { it.rootMs }
        val revealMax = frames.maxOf { it.revealMs }
        MineLog.w(
            TAG,
            "总结: 帧=${frames.size}${if (truncated) "(封顶截断)" else ""} 超17.5ms=$janky 超33ms=$big " +
                "中位=${f1(dts[dts.size / 2])}ms 最大=${f1(dts.last())}ms | root测量max=${f1(rootMax)}ms " +
                "reveal测量max=${f1(revealMax)}ms 弹窗resize帧=$resizeFrames/${frames.size}",
        )
        frames.sortedByDescending { it.dtMs }.take(WORST_N).forEach {
            MineLog.w(
                TAG,
                "worst dt=${f1(it.dtMs)}ms root=${f1(it.rootMs)}ms(${it.rootCount}次) " +
                    "reveal=${f1(it.revealMs)}ms(${it.revealCount}次,h=${it.revealH}) " +
                    "dialogH=${it.dialogHPrev}→${it.dialogH} scroll=${it.scroll} ${it.note}",
            )
        }
        tapResults.forEach { MineLog.w(TAG, "A路 $it") }
    }

    private fun f1(v: Double): String = String.format(Locale.US, "%.1f", v)
}

/**
 * 装配（FoldBoxDialog 用）：开弹窗 armed + OnPreDrawListener 帧时间轴 + 关弹窗落盘。
 * OnPreDrawListener 被动观测不产帧（与 Choreographer 自续回调不同，静止期零开销零记录）。
 */
@Composable
internal fun BoxProbeHost(view: View, items: Int, scroll: ScrollState?) {
    if (!ProbeGate.ON) return
    DisposableEffect(view, items) {
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnPreDrawListener {
            BoxProbe.onPreDraw(System.nanoTime())
            true
        }
        BoxProbe.onOpen(items, scroll)
        runCatching { observer.addOnPreDrawListener(listener) }
        onDispose {
            runCatching { view.viewTreeObserver.removeOnPreDrawListener(listener) }
            BoxProbe.onClose()
        }
    }
}

