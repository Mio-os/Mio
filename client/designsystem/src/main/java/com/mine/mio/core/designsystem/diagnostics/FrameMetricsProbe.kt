package com.mine.mio.core.designsystem.diagnostics

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import java.util.Locale

internal data class FrameMetricsSummary(
    val frames: Int,
    val jankFrames: Int,
    val p50Ms: Double,
    val p90Ms: Double,
    val p95Ms: Double,
    val p99Ms: Double,
    val gpuP95Ms: Double?,
    val targetBudgetMs: Double = JankThresholdNs / 1_000_000.0,
) {
    fun formatLine(): String {
        val pct = if (frames > 0) jankFrames * 100.0 / frames else 0.0
        val gpuPart = gpuP95Ms?.let { String.format(Locale.US, " GPU_P95=%.1fms", it) }.orEmpty()
        return String.format(
            Locale.US,
            "FrameMetrics 帧=%d 掉帧(>%.1fms)=%d(%.2f%%) P50=%.1fms P90=%.1fms P95=%.1fms P99=%.1fms%s",
            frames, targetBudgetMs, jankFrames, pct, p50Ms, p90Ms, p95Ms, p99Ms, gpuPart,
        )
    }
}

private const val JankThresholdNs = 16_670_000L
private const val SevereFrameNs = 32_000_000L
private const val WindowCapacity = 600
private const val FlushPeriodMs = 5_000L
private const val MinFramesToReport = 10

internal fun summarizeFrameMetrics(
    totalsNs: LongArray,
    gpuNs: LongArray,
    count: Int,
    hasGpu: Boolean,
    deadlinesNs: LongArray? = null,
): FrameMetricsSummary? {
    if (count <= 0) return null
    val sortedTotal = totalsNs.copyOf(count).also { it.sort() }
    var jank = 0
    var validDeadlineCount = 0
    for (i in 0 until count) {
        val frameDeadline = if (deadlinesNs != null && i < deadlinesNs.size && deadlinesNs[i] > 0L) {
            validDeadlineCount++
            deadlinesNs[i]
        } else {
            JankThresholdNs
        }
        if (totalsNs[i] > frameDeadline) jank++
    }
    val targetBudgetMs = if (deadlinesNs != null && validDeadlineCount > 0) {
        val validDeadlines = LongArray(validDeadlineCount)
        var w = 0
        for (i in 0 until count) {
            if (i < deadlinesNs.size && deadlinesNs[i] > 0L) {
                validDeadlines[w++] = deadlinesNs[i]
            }
        }
        validDeadlines.sort()
        percentileMs(validDeadlines, 0.50)
    } else {
        JankThresholdNs / 1_000_000.0
    }
    val gpuP95 = if (hasGpu) {
        val sortedGpu = gpuNs.copyOf(count).also { it.sort() }
        percentileMs(sortedGpu, 0.95)
    } else null
    return FrameMetricsSummary(
        frames = count,
        jankFrames = jank,
        p50Ms = percentileMs(sortedTotal, 0.50),
        p90Ms = percentileMs(sortedTotal, 0.90),
        p95Ms = percentileMs(sortedTotal, 0.95),
        p99Ms = percentileMs(sortedTotal, 0.99),
        gpuP95Ms = gpuP95,
        targetBudgetMs = targetBudgetMs,
    )
}

private fun percentileMs(sortedNs: LongArray, p: Double): Double {
    if (sortedNs.isEmpty()) return 0.0
    val idx = ((sortedNs.size - 1) * p).toInt().coerceIn(0, sortedNs.lastIndex)
    return sortedNs[idx] / 1_000_000.0
}

/**
 * Android 原生 `Window.OnFrameMetricsAvailableListener` 硬件帧率采集器：
 * - 仅在 `ProbeGate.uiPerfOn == true` 时挂载到 Window，关闭立即摘除（零后台线程、零回调）；
 * - 每 5 秒输出一条 `P50/P90/P95/P99 + GPU_P95` 摘要到 `RichPerf`（进 Logcat 与旁路文件），
 *   单帧 ≥32ms 额外吐出 `layout / draw / issue / gpu` 拆分，免插线即可获得等价 `dumpsys gfxinfo` 数据。
 */
class WindowFrameMetricsProbe(private val window: Window) {

    private val lock = Any()
    private val totalsNs = LongArray(WindowCapacity)
    private val gpuNs = LongArray(WindowCapacity)
    private val deadlinesNs = LongArray(WindowCapacity)
    private var sampleCount = 0
    private var hasGpuMetric = false
    private var lastFlushMs = 0L

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var registered = false
    private var unlisten: (() -> Unit)? = null

    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (total <= 0L) return@OnFrameMetricsAvailableListener
        val gpu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            metrics.getMetric(FrameMetrics.GPU_DURATION).coerceAtLeast(0L)
        } else {
            -1L
        }
        val deadline = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            metrics.getMetric(FrameMetrics.DEADLINE).coerceAtLeast(0L)
        } else {
            0L
        }
        var summaryToEmit: FrameMetricsSummary? = null
        val nowMs = android.os.SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (sampleCount < WindowCapacity) {
                totalsNs[sampleCount] = total
                deadlinesNs[sampleCount] = deadline
                if (gpu >= 0L) {
                    gpuNs[sampleCount] = gpu
                    hasGpuMetric = true
                }
                sampleCount++
            }
            if (lastFlushMs == 0L) lastFlushMs = nowMs
            if (sampleCount >= WindowCapacity || (nowMs - lastFlushMs >= FlushPeriodMs && sampleCount >= MinFramesToReport)) {
                summaryToEmit = summarizeFrameMetrics(totalsNs, gpuNs, sampleCount, hasGpuMetric, deadlinesNs)
                sampleCount = 0
                hasGpuMetric = false
                lastFlushMs = nowMs
            }
        }
        if (total >= SevereFrameNs) {
            val layoutMs = metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1e6
            val drawMs = metrics.getMetric(FrameMetrics.DRAW_DURATION) / 1e6
            val issueMs = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) / 1e6
            val gpuText = if (gpu >= 0L) String.format(Locale.US, " gpu=%.1fms", gpu / 1e6) else ""
            MineLog.w(
                "RichPerf",
                String.format(
                    Locale.US,
                    "慢帧 total=%.1fms layout=%.1fms draw=%.1fms issue=%.1fms%s",
                    total / 1e6, layoutMs, drawMs, issueMs, gpuText,
                ),
            )
        }
        summaryToEmit?.let { MineLog.w("RichPerf", it.formatLine()) }
    }

    fun attach() {
        sync()
        unlisten = ProbeGate.addListener { sync() }
    }

    fun detach() {
        unlisten?.invoke()
        unlisten = null
        stopLocked()
    }

    private fun sync() {
        val active = ProbeGate.uiPerfOn
        if (active) startLocked() else stopLocked()
    }

    private fun startLocked() {
        synchronized(lock) {
            if (registered) return
            val ht = HandlerThread("MioFrameMetrics").apply { start() }
            val h = Handler(ht.looper)
            thread = ht
            handler = h
            sampleCount = 0
            hasGpuMetric = false
            lastFlushMs = 0L
            runCatching { window.addOnFrameMetricsAvailableListener(listener, h) }
                .onSuccess { registered = true }
                .onFailure {
                    ht.quitSafely()
                    thread = null
                    handler = null
                }
        }
    }

    private fun stopLocked() {
        var finalSummary: FrameMetricsSummary? = null
        synchronized(lock) {
            if (!registered) return
            registered = false
            runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            if (sampleCount >= 3) {
                finalSummary = summarizeFrameMetrics(totalsNs, gpuNs, sampleCount, hasGpuMetric, deadlinesNs)
            }
            sampleCount = 0
            hasGpuMetric = false
            lastFlushMs = 0L
            thread?.quitSafely()
            thread = null
            handler = null
        }
        finalSummary?.let { MineLog.w("RichPerf", it.formatLine()) }
    }
}
