package com.mine.minechat.feature.chat.message.parts

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import java.util.Locale

/**
 * **流式思考卡展开卡顿取证**（TODO(debug) 结案后整体移除；2026-10-18 十四拍：用户令给问题 1 装探针）。
 *
 * ## 问题
 * 流式生成中点开思考卡（隐藏步骤段展开）「卡一下」，生成完全结束后不卡（用户真机判别）。
 *
 * ## 三路归因
 *  - **A 点开帧组合 spike**：RevealBox 收到底卸载内容 ⇒ 每次点开都整段重组（盒子探针实测 31~37ms/次
 *    = 两帧预算，气泡应为同源主嫌疑）
 *  - **B 整卡重测**：流式文本增长 + 展开动画 ⇒ 思考卡整卡每帧测量成本
 *  - **C 在飞工具呼吸动画**：alpha 在**组合态**读 ⇒ rememberInfiniteTransition 每 vsync 重组工具行
 *    （重组计数/帧 = 呼吸的真实成本形态，绘制侧由 gfxinfo 对拍）
 *
 * ## 手段（沿 BoxProbe 骨架：内存缓冲主线程无锁、OnPreDraw 被动不产帧、静息间隔不计、一次性落盘）
 * 武装 = 该卡流式中（有未完 Thinking 或 running Tool）；解除（流式结束/卡离组合）落盘。
 * 平台口径帧相位由 adb gfxinfo framestats 外部对拍。
 */
internal object StreamProbe {
    private const val TAG = "StreamProbe"
    private const val FRAME_CAP = 1200
    private const val WORST_N = 12
    private const val JANK_MS = 17.5

    /** 一帧记录：帧间隔 + 本帧内 B/C 路测量归因 + 事件注记。 */
    private class FrameRec {
        var dtMs = 0.0
        var cardMs = 0.0
        var cardCount = 0
        var toolRecomposes = 0
        var note = ""
    }

    private var armed = false
    private var truncated = false
    private val frames = ArrayList<FrameRec>(FRAME_CAP)
    private var current: FrameRec? = null
    private var lastPreDrawNs = 0L

    // A 路：tap → 内容首布局
    private var tapNanos = 0L
    private val tapResults = ArrayList<String>()

    fun arm() {
        if (!ProbeGate.ON || armed) return
        armed = true
        truncated = false
        frames.clear()
        current = null
        lastPreDrawNs = 0L
        tapResults.clear()
        MineLog.w(TAG, "流式卡武装（OnPreDraw 帧时间轴）")
    }

    fun disarm() {
        if (!armed) return
        armed = false
        current?.let { finalize(it) }
        dump()
        frames.clear()
        current = null
        MineLog.w(TAG, "流式卡解除：以上为本次全量取证")
    }

    /** 帧开关（OnPreDrawListener，主线程）：收上一帧、开新帧。 */
    fun onPreDraw(nowNs: Long) {
        if (!armed) return
        current?.let {
            it.dtMs = (nowNs - lastPreDrawNs) / 1_000_000.0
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

    /** B 路：思考卡整卡测量耗时（流式增长 + 展开动画的每帧整卡成本）。 */
    fun onCardMeasure(costNs: Long) {
        if (!armed) return
        val rec = current ?: return
        rec.cardMs += costNs / 1_000_000.0
        rec.cardCount++
    }

    /** C 路：工具行重组计数（呼吸 alpha 组合态读 ⇒ 每 vsync 一次；一次即证，次数即放大率）。 */
    fun onToolRecompose() {
        if (!armed) return
        val rec = current ?: return
        rec.toolRecomposes++
    }

    /** A 路起点：展开控制点击（状态变更前记，归因到点击帧）。 */
    fun onExpandTap() {
        if (!armed) return
        tapNanos = System.nanoTime()
        current?.let { it.note = it.note + "tap " }
    }

    /** A 路终点：隐藏步骤内容首次布局（tap → 首布局 = 点开帧组合 spike 的整帧代价）。 */
    fun onContentFirstLayout() {
        if (!armed || tapNanos == 0L) return
        val latencyMs = (System.nanoTime() - tapNanos) / 1_000_000.0
        tapNanos = 0L
        current?.let { it.note = it.note + "首布局=+${f1(latencyMs)}ms " }
        tapResults += "点开 →隐藏步骤首布局 +${f1(latencyMs)}ms"
    }

    private fun finalize(rec: FrameRec) {
        frames += rec
    }

    private fun dump() {
        if (frames.isEmpty()) {
            MineLog.w(TAG, "解除：无帧记录（全程未重绘）")
            return
        }
        // 静息间隔（>250ms 无重绘 = 生成间隙/停手，不是掉帧）：不进 jank/worst（BoxProbe 首轮教训）
        val active = frames.filter { it.dtMs < 250.0 }
        if (active.isEmpty()) {
            MineLog.w(TAG, "解除：${frames.size} 帧全部为静息间隔（无动画记录）")
            return
        }
        val dts = active.map { it.dtMs }.sorted()
        val janky = active.count { it.dtMs > JANK_MS }
        val cardMax = active.maxOf { it.cardMs }
        val toolMax = active.maxOf { it.toolRecomposes }
        MineLog.w(
            TAG,
            "总结: 活跃帧=${active.size}(静息${frames.size - active.size}不计) 超预算=$janky " +
                "中位=${f1(dts[dts.size / 2])}ms 最大=${f1(dts.last())}ms | 整卡测量max=${f1(cardMax)}ms " +
                "工具行重组max=${toolMax}次/帧",
        )
        active.sortedByDescending { it.dtMs }.take(WORST_N).forEach {
            MineLog.w(
                TAG,
                "worst dt=${f1(it.dtMs)}ms 卡测量=${f1(it.cardMs)}ms(${it.cardCount}次) " +
                    "工具行重组=${it.toolRecomposes}次 ${it.note}",
            )
        }
        tapResults.forEach { MineLog.w(TAG, "A路 $it") }
    }

    private fun f1(v: Double): String = String.format(Locale.US, "%.1f", v)
}

/** 装配（ThinkingBlock 用）：流式期武装 + 主窗 OnPreDraw 帧时间轴 + 解除落盘。被动观测不产帧。 */
@Composable
internal fun StreamProbeHost(view: View, armed: Boolean) {
    if (!ProbeGate.ON) return
    DisposableEffect(view, armed) {
        if (!armed) {
            onDispose { }
        } else {
            val observer = view.viewTreeObserver
            val listener = ViewTreeObserver.OnPreDrawListener {
                StreamProbe.onPreDraw(System.nanoTime())
                true
            }
            StreamProbe.arm()
            runCatching { observer.addOnPreDrawListener(listener) }
            onDispose {
                runCatching { view.viewTreeObserver.removeOnPreDrawListener(listener) }
                StreamProbe.disarm()
            }
        }
    }
}

/** B 路挂点：思考卡整卡测量计时（调用处闸控：`if (ProbeGate.ON) … else this`）。 */
internal fun Modifier.streamCardMeasureProbe(): Modifier = layout { measurable, constraints ->
    val t0 = System.nanoTime()
    val placeable = measurable.measure(constraints)
    StreamProbe.onCardMeasure(System.nanoTime() - t0)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
