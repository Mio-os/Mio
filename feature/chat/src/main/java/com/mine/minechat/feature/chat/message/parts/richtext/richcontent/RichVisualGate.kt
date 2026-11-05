package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.os.SystemClock
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.delay

// 视觉稳定门 v3 = 分级渐进交付：L1 首张非纯色探针即截帧中间发射上卡（用户先看见内容）；
// L2 连续低差异探针且过观察下限才放行最终截帧；循环动画/漂移类永不发 L2，cap 超时截当前帧。
// cap 出口空帧拒收（加等后仍纯色 = 返回 true，调用方拒收不落盘，宁缺勿假）。
internal suspend fun awaitRichVisualGate(
    spec: RichRenderSpec,
    widthPx: Int,
    heightPx: Int,
    eval: suspend (String) -> String?,
    twoFrames: suspend () -> Unit,
    probe: (Int, Int, Int, Int) -> IntArray,
    captureEncode: suspend (Int, Int) -> Pair<ByteArray, Float>,
    onIntermediate: ((RichRenderSpec, RichSnapshotPayload) -> Unit)?,
): Boolean { // 返回 = 最终帧仍纯色（L1 都没等到）：调用方**拒收不落盘**（宁缺勿假，2026-10-11 真机毒化实证）
    val probeW = maxOf(1, widthPx / VISUAL_PROBE_SCALE)
    val probeH = maxOf(1, heightPx / VISUAL_PROBE_SCALE)
    val gateStart = SystemClock.elapsedRealtime()
    var prev: IntArray? = null
    var stable = 0
    var l1Ms = -1L
    val diffs = ArrayList<String>(8)
    while (SystemClock.elapsedRealtime() - gateStart < VISUAL_STABLE_CAP_MS) {
        delay(VISUAL_PROBE_INTERVAL_MS)
        twoFrames()
        eval("1+1") // 渲染器往返：促 detached 视图对当前状态出帧（同 awaitRerasterSettle）
        val p = probe(widthPx, heightPx, probeW, probeH)
        val uniform = p.min() == p.max()
        if (!uniform) {
            if (l1Ms < 0) { // L1：首张非纯色探针 = 有墨即发（中间发射只上卡不落盘）
                l1Ms = SystemClock.elapsedRealtime() - gateStart
                val (bytes, aspect) = captureEncode(widthPx, heightPx)
                onIntermediate?.invoke(
                    spec,
                    RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Raster, aspectRatio = aspect, raster = bytes),
                )
            }
            val q = prev
            if (q != null) {
                val (ratio, mean) = probeDiff(q, p)
                if (diffs.size < 8) diffs += "%.3f".format(ratio)
                if (ratio < TAU_STABLE) {
                    stable++
                    if (stable >= VISUAL_STABLE_FRAMES && SystemClock.elapsedRealtime() - gateStart >= L2_FLOOR_MS) {
                        logGate(gateStart, l1Ms, "L2", "静态稳定", diffs, mean)
                        return false
                    }
                } else {
                    stable = 0
                }
            }
        } else {
            stable = 0
            if (diffs.size < 8) diffs += "u"
        }
        prev = p
    }
    // cap 出口空帧拒收：纯色加等光栅轮；加等完仍纯色 = 返回 true 由调用方拒收（Failed 不落盘，宁缺勿假）。
    var extra = 0
    var uniform = prev?.let { it.min() == it.max() } ?: true
    while (uniform && extra < BLANK_GUARD_ROUNDS) {
        extra++
        delay(BLANK_GUARD_ROUND_MS)
        twoFrames()
        eval("1+1")
        val p = probe(widthPx, heightPx, probeW, probeH)
        uniform = p.min() == p.max()
    }
    logGate(gateStart, l1Ms, if (uniform) "blank拒收" else "cap", if (uniform) "加等${extra}轮仍纯色拒收" else "超时+加等${extra}轮", diffs, -1f)
    return uniform
}

// 门日志（gateStart 相对）。
private fun logGate(gateStart: Long, l1Ms: Long, tier: String, exit: String, diffs: List<String>, mean: Float) {
    MineLog.w(
        TAG,
        "B门: L1=${l1Ms}ms 最终=${SystemClock.elapsedRealtime() - gateStart}ms tier=$tier 退出=$exit" +
            " diff=[${diffs.joinToString(",")}]${if (mean >= 0) " meanΔ=%.4f".format(mean) else ""}",
    )
}

// 探针差异：通道绝对差和 > PIXEL_EPS 的像素占比 + 平均绝对差/255（诊断用；复量确认亦复用）。
internal fun probeDiff(a: IntArray, b: IntArray): Pair<Float, Float> {
    var changed = 0
    var sum = 0L
    for (i in a.indices) {
        val pa = a[i]
        val pb = b[i]
        val d = kotlin.math.abs((pa shr 16 and 0xFF) - (pb shr 16 and 0xFF)) +
            kotlin.math.abs((pa shr 8 and 0xFF) - (pb shr 8 and 0xFF)) +
            kotlin.math.abs((pa and 0xFF) - (pb and 0xFF))
        sum += d
        if (d > PIXEL_EPS) changed++
    }
    return changed.toFloat() / a.size to sum.toFloat() / (a.size * 255f)
}

internal const val TAU_STABLE = 0.02f // L2 差异阈值（实验初值，标定见 B门 日志）
internal const val L2_FLOOR_MS = 1_000L // L2 观察下限（≠ 资源加载完成保证）
internal const val PIXEL_EPS = 12 // 单像素通道绝对差和门限（> 计为变化像素）
internal const val VISUAL_PROBE_INTERVAL_MS = 250L // 探针间隔
internal const val VISUAL_STABLE_FRAMES = 2 // 连续低差异探针数 = L2
internal const val VISUAL_STABLE_CAP_MS = 4_500L // cap 兜底（循环动画页取晚期帧，宁晚勿黑）
internal const val VISUAL_PROBE_SCALE = 8 // 探针降采样倍率
internal const val BLANK_GUARD_ROUNDS = 2 // 超时出口空帧拒收的加等轮数
internal const val BLANK_GUARD_ROUND_MS = 600L // 空帧拒收加等轮间隔

private const val TAG = "RichRepro"
