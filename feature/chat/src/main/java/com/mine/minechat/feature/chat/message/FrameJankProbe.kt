package com.mine.minechat.feature.chat.message

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalView
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * **帧时间轴观测（平台口径）**——回答「**用户有没有掉帧**」（2026-10-13，TODO(debug) 结案后删）。
 *
 * ## 与 [RichPerfProbe] 的分工（外部评审要求：**不得混用**）
 * - [RichPerfProbe] / [BodyBuildProbe] = **App 内部观测** ⇒ 「我的代码做了多少工作」
 * - **本类** = **帧时间轴观测** ⇒ 「用户有没有掉帧」
 *
 * 两者结论**必须分开陈述**：App 内某段贵 **≠** 用户掉帧；用户掉帧 **≠** 某段 Kotlin 代码慢。
 *
 * ## 判据（**已真机实证，勿改**）
 * ```
 * 掉帧 ⟺ INTENDED_VSYNC_TIMESTAMP + TOTAL_DURATION 超过该帧 DEADLINE
 *        ⟺ TOTAL_DURATION > DEADLINE          （等价形式，见下）
 * ```
 * **`DEADLINE` 是「相对时长」而非「绝对时间戳」**——2026-10-13 真机原始值实证：
 * `intended=441619048479015`（≈5.1 天的绝对时间戳）而 `deadline=21967389`（=21.97ms 的时长）。
 * 故**不得**写成 `intended + total > deadline`（把时长当时间戳加 `intended` ⇒ 恒真 ⇒ 误报 100%，
 * 此错误已实际发生一次）。两个等价形式的差只在于是否显式加 `intended`，本类用减法式。
 *
 * 与平台 `dumpsys gfxinfo` 的 `FrameCompleted > FrameDeadline` **同源同义**，已交叉对账通过
 * （本探针 10 帧 vs 平台 19 帧，同轮同量级）。
 *
 * ## ⚠ 关于「旧判据高估倍数」的更正（勿再引用错误结论）
 * 旧 `RichPerfProbe` 用 **帧回调间隔**当 jank 代理。曾据「0.75% vs 0.10%」断言其**高估 7 倍**——
 * **该断言是错的**：那两数分母不同（旧探针用**滚动帧**数、平台用**全部帧**数），
 * 同轮重测显示两者**绝对帧数同量级**（旧 23 / 新 10 / 平台 19）。
 * 旧判据真正的问题是**定义不成立**（帧回调间隔 ≠ 帧耗时；120Hz 下「本 vsync 无新内容提交」
 * 会让间隔变 2×/3× 周期）与**命名误导**，**而非**计数放大若干倍。
 *
 * 线程纪律：监听器回调在**独立 HandlerThread**（平台要求非主线程）；结果入内存缓冲，
 * 停止滚动时由主线程 [summaryLines] 一次性取走落盘。
 */
internal object FrameJankProbe {

    /** 掉帧明细最多留这么多条（防病态轮次撑爆报告）。 */
    private const val DETAIL_CAP = 6

    private val lock = Any()

    @Volatile
    private var recording = false

    private var frames = 0
    private var janky = 0
    private var sumTotal = 0L
    private var maxTotal = 0L
    private var maxUi = 0L
    private var maxGpu = 0L
    private var maxIssue = 0L
    // 2026-10-16 巨帧定罪补相位：69K 字符消息滚回现 442~477ms 单巨帧而 UI 相（LAYOUT_MEASURE+DRAW）
    // 仅 30ms——440ms 大头不在已测相位。补三相：ANIMATION（Choreographer 动画段 = **Compose 组合
    // 的执行段**）、SYNC（RenderThread 等 GPU fence）、迟到（VSYNC−INTENDED_VSYNC = 帧晚了多久才
    // 被处理 ⇒ 主线程被超长工作占死、中间帧全部蒸发的直接量）。
    private var maxAnim = 0L
    private var maxSync = 0L
    private var maxLate = 0L

    /** 掉帧帧的分相累计（归因「慢在哪一相」）。 */
    private var jankUiSum = 0L
    private var jankGpuSum = 0L
    private var jankIssueSum = 0L

    private val details = ArrayList<String>(DETAIL_CAP)

    /** 统计窗口开关：仅滚动期记录，避免静止期噪声混入滚动数据。 */
    fun setRecording(on: Boolean) {
        recording = on
    }

    /**
     * 记一帧。由 [FrameMetrics] 监听器在后台线程调用；**必须立即取值**——
     * 平台复用同一个 [FrameMetrics] 实例，持有引用会读到后续帧的数据。
     */
    fun onFrame(
        totalNs: Long,
        uiNs: Long,
        gpuNs: Long,
        issueNs: Long,
        deadlineNs: Long,
        animNs: Long,
        syncNs: Long,
        lateNs: Long,
    ) {
        if (!recording) return
        // 判据：帧总时长超过该帧 deadline ⇒ 掉帧（与 gfxinfo 同源同义）
        val jankyFrame = deadlineNs > 0 && totalNs > deadlineNs
        synchronized(lock) {
            frames++
            sumTotal += totalNs
            if (totalNs > maxTotal) maxTotal = totalNs
            if (uiNs > maxUi) maxUi = uiNs
            if (gpuNs > maxGpu) maxGpu = gpuNs
            if (issueNs > maxIssue) maxIssue = issueNs
            if (animNs > maxAnim) maxAnim = animNs
            if (syncNs > maxSync) maxSync = syncNs
            if (lateNs > maxLate) maxLate = lateNs
            if (jankyFrame) {
                janky++
                jankUiSum += uiNs
                jankGpuSum += gpuNs
                jankIssueSum += issueNs
                if (details.size < DETAIL_CAP) {
                    details += "UI=${ms(uiNs)} GPU=${ms(gpuNs)} 提交=${ms(issueNs)} " +
                        "动画=${ms(animNs)} 同步=${ms(syncNs)} 迟到=${ms(lateNs)} " +
                        "总=${ms(totalNs)} 预算=${ms(deadlineNs)}"
                }
            }
        }
    }

    /**
     * 汇总并归零（主线程调用）。无帧时返回空 —— 避免静止期空报告噪声。
     *
     * ⚠ 报出的比率**分母是「滚动期帧数」**（本探针只在滚动期记录），
     * **不可**直接与 `gfxinfo` 的「全部帧」比率对比（此坑已踩过一次，见类注释）。
     */
    fun summaryLines(): List<String> = synchronized(lock) {
        if (frames == 0) return emptyList()
        val out = ArrayList<String>(DETAIL_CAP + 4)
        val rate = String.format(Locale.US, "%.2f", 100.0 * janky / frames)
        out += "掉帧(平台口径 total>deadline): 帧=$frames 掉帧=$janky ($rate%) " +
            "均总=${ms(sumTotal / frames)}ms 最大总=${ms(maxTotal)}ms"
        out += "分相最大: UI=${ms(maxUi)}ms GPU=${ms(maxGpu)}ms 提交=${ms(maxIssue)}ms " +
            "动画(组合)=${ms(maxAnim)}ms 同步=${ms(maxSync)}ms 迟到=${ms(maxLate)}ms"
        if (janky > 0) {
            out += "掉帧分相均: UI=${ms(jankUiSum / janky)}ms GPU=${ms(jankGpuSum / janky)}ms " +
                "提交=${ms(jankIssueSum / janky)}ms"
            details.forEach { out += "  掉帧明细 $it" }
        }
        details.clear()
        frames = 0
        janky = 0
        sumTotal = 0L
        maxTotal = 0L
        maxUi = 0L
        maxGpu = 0L
        maxIssue = 0L
        maxAnim = 0L
        maxSync = 0L
        maxLate = 0L
        jankUiSum = 0L
        jankGpuSum = 0L
        jankIssueSum = 0L
        out
    }

    private fun ms(ns: Long): String = String.format(Locale.US, "%.2f", ns / 1_000_000.0)
}

/**
 * 装配：把 [FrameMetrics] 监听器挂到宿主 Window，**仅滚动期记录**（`recording` 门）。
 *
 * ⚠ 与 Choreographer 自续回调不同，**本监听器不产生帧**（纯被动观测已发生的帧），
 * 故可全程挂着；用 `recording` 门限定统计窗口，避免静止期噪声混入滚动数据。
 */
@Composable
internal fun FrameMetricsProbe(listState: LazyListState) {
    if (!ProbeGate.ON) return // 全局闸：不起 HandlerThread、不挂 FrameMetrics 监听、不注册汇总落盘
    val view = LocalView.current
    DisposableEffect(view) {
        val window: Window? = view.context.findActivity()?.window
        val thread = HandlerThread("FrameJankProbe").apply { start() }
        val handler = Handler(thread.looper)
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val deadline = metrics.getMetric(FrameMetrics.DEADLINE)
            val ui = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                metrics.getMetric(FrameMetrics.DRAW_DURATION)
            val gpu = metrics.getMetric(FrameMetrics.GPU_DURATION)
            val issue = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
                metrics.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
            // 补相位（2026-10-16 巨帧定罪，见 FrameJankProbe.onFrame 注释）：动画段（Compose 组合执行段）、
            // GPU fence 等待、帧迟到量（实际 vsync − 应到 vsync）。
            val anim = metrics.getMetric(FrameMetrics.ANIMATION_DURATION)
            val sync = metrics.getMetric(FrameMetrics.SYNC_DURATION)
            val late = metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP) -
                metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
            FrameJankProbe.onFrame(total, ui, gpu, issue, deadline, anim, sync, late)
        }
        window?.addOnFrameMetricsAvailableListener(listener, handler)
        onDispose {
            window?.removeOnFrameMetricsAvailableListener(listener)
            thread.quitSafely()
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling ->
                FrameJankProbe.setRecording(scrolling)
                if (!scrolling) {
                    FrameJankProbe.summaryLines().forEach { MineLog.w(TAG, "FrameJank: $it") }
                    // 落位/解码可能晚于停止瞬间：稍后补一次（无数据时 summaryLines 返回空，不产生噪声）
                    delay(1200L)
                    FrameJankProbe.summaryLines().forEach { MineLog.w(TAG, "FrameJank: $it") }
                }
            }
    }
}

/** 从任意 Context 向上找 Activity（Compose 侧取宿主 Window 的标准姿势）。 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val TAG = "FrameJank"