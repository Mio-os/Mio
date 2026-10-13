package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.os.SystemClock
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.delay

/**
 * **视觉稳定门 v3 = 分级渐进交付**（2026-10-11 施工，自 [RichHtmlDirectEngine] 拆出守 300 硬门；
 * v2 = 逐像素一致×2 / 超时二态）。把「用户看见内容」与「截图严格稳定」解绑：
 *  - **gateStart** = 本函数首行（调用方 [RichHtmlDirectEngine.awaitRerasterSettle] 返回后）唯一固定
 *    计时点，日志全相对它；
 *  - **L1 可显示帧**：前置链过后的**首张非纯色探针**即截帧编码经 [onIntermediate] 中间发射上卡
 *    （≈0.3–0.8s）；非纯色 ≠ 完整性证明（知情边界），纯色拒收 = 空帧保护原样不降级；
 *  - **L2 稳定帧**（仅静态/时钟类）：连续 [VISUAL_STABLE_FRAMES] 探针 `changedRatio < τ` **且**
 *    距 gateStart ≥ [L2_FLOOR_MS] ⇒ 放行最终截帧。τ = [TAU_STABLE] **实验初值未验收**（失败安全
 *    方向 = 窄侧：窄 = 推迟退化 cap，宽 = 瞬态定格成最终帧）；L2_FLOOR = **观察下限不是资源加载
 *    完成保证**——L2 后才到的字体/图片首轮不承诺捕获（明确接受边界，实测后再裁资源信号）；
 *  - **循环动画/漂移类永不发 L2**（有界变化 ≠ 稳定：缓慢漂移页反例）⇒ 最终 = cap 帧带 tier 标记；
 *  - **cap 兜底** [VISUAL_STABLE_CAP_MS] 超时截当前帧 + 超时出口**空帧拒收**加等
 *    [BLANK_GUARD_ROUNDS]×[BLANK_GUARD_ROUND_MS]；**加等完仍纯色 = 返回 true 拒收**（2026-10-11
 *    真机改判：照截分支三连发纯色毒帧——「旧文档/空文档」病，见调用方 error；单色合法页代价 =
 *    降级源码卡，宁缺勿假）；
 *  - 探针差异 = 通道绝对差和 > [PIXEL_EPS] 的像素占比 changedRatio + meanDelta（**只诊断不进
 *    判据**）；差异序列截 8 值落日志供 τ 标定。
 *
 * 双发射通道语义（真 StateFlow 对账 + RichDualEmissionTest T1–T5 钉）：conflation 只吞被超越的
 * 中间值、永不吞最新值 ⇒ 最终必达；raster 是 ByteArray、data class equals = 引用相等 ⇒ equals 合并
 * 不触发、双发射恒可观察；L1→L2 时距 ≥ floor−首探针 ≫ collector 挂起窗；顺序 = 同 worker 线程严格
 * 有序；代次校验中间/最终同权。
 */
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
    // cap 出口空帧拒收：纯色加等光栅轮（防空白帧落盘毒化缓存之 race）。**2026-10-11 真机改判**：
    // 加等完仍纯色 = 返回 true 由调用方拒收（Failed 不落盘，宁缺勿假）——「照截」分支三次连发
    // 纯色毒帧（jsHeight=面板钉高 765 = 旧文档/空文档实证），单色合法页代价 = 降级源码卡可接受。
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

/** 门日志（gateStart 相对；TODO(debug) 标定轮后裁剪）。 */
private fun logGate(gateStart: Long, l1Ms: Long, tier: String, exit: String, diffs: List<String>, mean: Float) {
    MineLog.w(
        TAG,
        "B门: L1=${l1Ms}ms 最终=${SystemClock.elapsedRealtime() - gateStart}ms tier=$tier 退出=$exit" +
            " diff=[${diffs.joinToString(",")}]${if (mean >= 0) " meanΔ=%.4f".format(mean) else ""}",
    ) // TODO(debug) 复现诊断，结案后移除
}

/** 探针差异：通道绝对差和 > [PIXEL_EPS] 的像素占比 + 平均绝对差/255（诊断用；复量确认亦复用）。 */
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

internal const val TAU_STABLE = 0.02f // L2 差异阈值**实验初值未验收**（窄侧失败安全；标定见 B门 日志）
internal const val L2_FLOOR_MS = 1_000L // L2 观察下限（≠ 资源加载完成保证，见类 KDoc）
internal const val PIXEL_EPS = 12 // 单像素通道绝对差和门限（> 计为变化像素）
internal const val VISUAL_PROBE_INTERVAL_MS = 250L // 探针间隔
internal const val VISUAL_STABLE_FRAMES = 2 // 连续低差异探针数 = L2
internal const val VISUAL_STABLE_CAP_MS = 4_500L // cap 兜底（循环动画页取晚期帧，宁晚勿黑）
internal const val VISUAL_PROBE_SCALE = 8 // 探针降采样倍率
internal const val BLANK_GUARD_ROUNDS = 2 // 超时出口空帧拒收的加等轮数
internal const val BLANK_GUARD_ROUND_MS = 600L // 空帧拒收加等轮间隔

private const val TAG = "RichRepro" // TODO(debug) 复现诊断，结案后移除
