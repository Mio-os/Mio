package com.mine.minechat.feature.chat.message

import android.view.Choreographer
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalView
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.Locale

/**
 * **滚动卡顿取证探针**（2026-10-12，TODO(debug)：结案后整体删除 = 删本文件 + 三处调用点）。
 *
 * 背景：用户真机反馈——往上滚、第一条消息（富内容快照卡）进入视口时「顿一下」。同轮埋三处：
 *  1. **快照位图主线程解码**：卡面 1024x4096、ARGB_8888 = **16 MB**，`BitmapFactory.decodeByteArray`
 *     跑在组合期；LazyColumn 回收离屏 item ⇒ `remember` 失效 ⇒ 滚回时**重新解码**（首要嫌疑）；
 *  2. **重组频次**：谁在滚回时重进组合、进了多少次；
 *  3. **帧间隔**：那一下顿在哪一帧、多久、其时邻近动作是什么（归因）。
 *
 * ⚠ **为什么自己攒缓冲、不逐次 `MineLog`**：`MineChatApp.sinkToFile` 每次调用都**同步 append 文件**
 * （`@Synchronized` + `appendText`）。在每秒几十次的重组路径上逐次打印 ⇒ **I/O 自身制造卡顿**，
 * 测量被污染（分不清是重组还是探针）。故本探针只往内存环形缓冲写一条（一次数组赋值，纳秒级），
 * **仅在滚动停止时 [flush] 汇总一次性落盘**。
 *
 * 线程纪律：入口仅主线程（组合期 / Choreographer 回调 / 滚动状态回调）；加锁纯属防御。
 */
internal object RichPerfProbe {

    private const val CAP = 1024
    private const val JANK_CAP = 64
    private const val KIND_MARK = 0
    private const val KIND_COST = 1
    private const val JANK_LINES = 6

    /** 卡顿帧归因窗口：取该帧前 200ms 内发生过的事件标签。 */
    private const val CTX_WINDOW_NS = 200_000_000L

    /** 帧预算兜底（60Hz）。真实值由 [setBudgetMs] 按屏幕刷新率设入。 */
    private const val DEFAULT_BUDGET_NS = 16_666_667L

    private val lock = Any()
    private val stamps = LongArray(CAP)
    private val labels = arrayOfNulls<String>(CAP)
    private val costs = LongArray(CAP)
    private val kinds = IntArray(CAP)
    private var count = 0
    private var dropped = 0

    private val jankDelta = LongArray(JANK_CAP)
    private val jankCtx = arrayOfNulls<String>(JANK_CAP)
    private var jankCount = 0
    private var jankDropped = 0
    private var prevFrame = 0L
    private var frameCount = 0

    @Volatile
    private var budgetNs = DEFAULT_BUDGET_NS

    /**
     * 首次帧回调时测到的「`System.nanoTime()` − `frameTimeNanos`」偏差。
     *
     * 归因窗口拿帧时刻去比事件时间戳，**前提是两者同一个时钟**（Android 文档：`frameTimeNanos`
     * 与 `System.nanoTime()` 同源）。若实际不同源，窗口比对会全部落空、邻近动作恒为 `-`——
     * 那会让「顿在哪一帧」的归因静默失效却看不出。故**实测一次偏差并随报告落盘**：
     * 正常应为毫秒级小数；若报出天文数字 ⇒ 该轮归因不可信（报告里会显式标注），但帧间隔本身仍有效。
     */
    @Volatile
    private var clockSkewNs = Long.MIN_VALUE

    /** 帧预算（按屏幕刷新率设入：120Hz 与 60Hz 的「顿」不是一回事）。 */
    fun setBudgetMs(ms: Float) {
        budgetNs = (ms * 1_000_000f).toLong().coerceAtLeast(1L)
    }

    /** 记一个点事件（如「进入组合」）。传**常量**标签，避免热路径上字符串拼接。闸 = 全局 [ProbeGate]。 */
    fun mark(label: String) {
        if (!ProbeGate.ON) return
        synchronized(lock) {
            if (count >= CAP) {
                dropped++
                return
            }
            stamps[count] = System.nanoTime()
            labels[count] = label
            costs[count] = 0L
            kinds[count] = KIND_MARK
            count++
        }
    }

    // ===== P1 正文构建取证：见 BodyBuildProbe（独立文件——本类已近 300 行硬门，且两者归属不同）=====

    /**
     * 记一个**常量标签**的耗时（组合期分段用；标签务必常量或桶化，勿拼明细）。
     * ⚠ **入参纳秒**：首轮调用点先 `/1_000_000` 再传 ⇒ 源头截断亚毫秒（1680 次全记 0）。
     */
    fun recordCostNs(label: String, nanos: Long) {
        if (!ProbeGate.ON) return
        synchronized(lock) {
            if (count >= CAP) {
                dropped++
                return
            }
            stamps[count] = System.nanoTime()
            labels[count] = label
            costs[count] = nanos
            kinds[count] = KIND_COST
            count++
        }
    }

    /** 量一段同步耗时（如位图解码）并记录；返回原值，调用点零改动。闸 = 全局 [ProbeGate]（关 = 直跑不计时）。 */
    fun <T> cost(label: String, detail: String, block: () -> T): T {
        if (!ProbeGate.ON) return block()
        val start = System.nanoTime()
        val result = block()
        val used = System.nanoTime() - start
        synchronized(lock) {
            if (count >= CAP) {
                dropped++
            } else {
                stamps[count] = start
                labels[count] = if (detail.isEmpty()) label else "$label $detail"
                costs[count] = used
                kinds[count] = KIND_COST
                count++
            }
        }
        return result
    }

    /** Choreographer 帧回调：只留间隔，超预算即记一帧并抓邻近动作做归因。 */
    fun onFrame(frameNanos: Long) {
        synchronized(lock) {
            frameCount++
            if (clockSkewNs == Long.MIN_VALUE) clockSkewNs = System.nanoTime() - frameNanos
            val prev = prevFrame
            prevFrame = frameNanos
            if (prev == 0L) return
            val delta = frameNanos - prev
            // 阈值以整数算（budget * 1.5）：Float 尾数 24 位，2^24≈16.7M，直接乘会丢精度
            if (delta <= budgetNs + budgetNs / 2) return
            if (jankCount >= JANK_CAP) {
                jankDropped++
                return
            }
            jankDelta[jankCount] = delta
            jankCtx[jankCount] = contextBefore(frameNanos)
            jankCount++
        }
    }

    /** 该帧前 [CTX_WINDOW_NS] 内出现过的标签（去重、最多 3 个）——把「顿」挂到具体动作上。 */
    private fun contextBefore(frameNanos: Long): String {
        val found = ArrayList<String>(3)
        // 帧时刻 → System.nanoTime 基准（同源时偏差为毫秒级小数，加不加都行；不同源时这一步决定成败）
        val atNanos = if (clockSkewNs == Long.MIN_VALUE) frameNanos else frameNanos + clockSkewNs
        var i = count - 1
        while (i >= 0 && found.size < 3) {
            if (atNanos - stamps[i] in 0..CTX_WINDOW_NS) {
                val label = labels[i]
                if (label != null && !found.contains(label)) found.add(label)
            }
            i--
        }
        // 反向扫描 = 由近及远加入，展示时翻回时间序
        return if (found.isEmpty()) "-" else found.asReversed().joinToString("|")
    }

    /**
     * 汇总落盘（**滚动停止时一次性调用**）。汇总后清空缓冲，下个滚动窗口从头计。
     * 无任何数据时直接返回（避免启动/静止期的空报告噪声）。
     */
    fun flush(reason: String) {
        val lines = ArrayList<String>(16)
        synchronized(lock) {
            if (count == 0 && frameCount == 0) return
            val markCounts = LinkedHashMap<String, Int>()
            val costCount = LinkedHashMap<String, Int>()
            val costTotal = LinkedHashMap<String, Long>()
            val costMax = LinkedHashMap<String, Long>()
            for (i in 0 until count) {
                val label = labels[i] ?: continue
                if (kinds[i] == KIND_MARK) {
                    markCounts[label] = (markCounts[label] ?: 0) + 1
                } else {
                    costCount[label] = (costCount[label] ?: 0) + 1
                    costTotal[label] = (costTotal[label] ?: 0L) + costs[i]
                    if (costs[i] > (costMax[label] ?: 0L)) costMax[label] = costs[i]
                }
            }
            lines += "=== 汇总 原因=$reason 事件=$count(丢$dropped) 帧=$frameCount 帧间隔异常=$jankCount(丢$jankDropped) " +
                "预算=${ms(budgetNs)}ms ==="
            // 段耗时：按合计降序（谁最贵排最前）
            costTotal.entries.sortedByDescending { it.value }.take(8).forEach { (label, total) ->
                val n = costCount[label] ?: 0
                lines += "段耗时 $label: 次数=$n 合计=${ms(total)}ms 最大=${ms(costMax[label] ?: 0L)}ms 均=${ms(total / n.coerceAtLeast(1))}ms"
            }
            // 计数：按次数降序（谁最频繁排最前）
            markCounts.entries.sortedByDescending { it.value }.take(8).forEach { (label, n) ->
                lines += "计数 $label: $n 次"
            }
            // T17 位图缓存账面（真机验收：命中回源比 / 账面占用 / 逐出 / 拒收）——**账面 ≠ 进程实际内存**
            lines += com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichBitmapCache.statsLine()
            // P1 正文构建账面（三数 + 形状；见 BodyBuildProbe）
            lines += BodyBuildProbe.summaryLines()
            var maxDelta = 0L
            for (i in 0 until jankCount) if (jankDelta[i] > maxDelta) maxDelta = jankDelta[i]
            if (jankCount > 0) {
                lines += "帧间隔: 异常阈值=${ms(budgetNs + budgetNs / 2)}ms 最大异常=${ms(maxDelta)}ms" +
                    "（⚠ 非 jank 判据，见类注释；jank 请看 FrameJankProbe）"
            }
            // 时钟偏差自检：>1s 即认定两时钟不同源 ⇒ 本轮「邻近=」归因不可信（帧间隔仍有效）
            val skew = clockSkewNs
            lines += if (skew == Long.MIN_VALUE) {
                "时钟自检: 未采到帧（无滚动）"
            } else if (kotlin.math.abs(skew) > 1_000_000_000L) {
                "时钟自检: ⚠ frameTimeNanos 与 nanoTime 不同源（偏差=${ms(skew)}ms）⇒ 邻近归因不可信，仅看帧间隔"
            } else {
                "时钟自检: 同源 ✓（偏差=${ms(skew)}ms）"
            }
            for (i in 0 until minOf(jankCount, JANK_LINES)) {
                lines += "帧间隔异常 #${i + 1} Δ=${ms(jankDelta[i])}ms 邻近=[${jankCtx[i]}]"
            }
            count = 0
            dropped = 0
            jankCount = 0
            jankDropped = 0
            frameCount = 0
            prevFrame = 0L
        }
        lines.forEach { MineLog.w(TAG, "RichPerf: $it") }
    }

    /** 纳秒 → 毫秒文本，**三位小数**（首轮一位小数把 <0.05ms 显示成 0.0，掩盖真实量级）。 */
    private fun ms(ns: Long): String = String.format(Locale.US, "%.3f", ns / 1_000_000.0)

    private const val TAG = "RichPerf"
}

/**
 * 帧**间隔**探针装配（挂在 LazyColumn 所在列表壳上）：按屏幕刷新率设帧预算、**仅滚动期**逐帧采间隔、
 * 滚动停止后汇总落盘。
 *
 * ## ⚠ 判据已废弃（2026-10-13，**不得再作为 jank 依据**）
 * 本探针用 `Choreographer` 帧回调间隔 > 1.5×预算 记「帧间隔异常」。该指标**定义不成立**：
 * **帧回调间隔 ≠ 帧渲染耗时**——120Hz 下 vsync 快于渲染，「本 vsync 无新内容提交」会让下一帧间隔
 * 变成 2×/3× 周期（16.6/24.9ms），**而那些帧完全健康**。故：
 * - **用户有没有掉帧** ⇒ 只看 [FrameJankProbe]（`FrameMetrics`/deadline 平台口径），**不看本探针**
 * - 本探针保留的真实价值 = **帧间隔形态**（提交节奏）与**滚动期事件时间轴**（邻近动作归因）
 *
 * ⚠ **勿再引用「旧判据高估 7 倍」——它是错的**：曾据「0.75% vs 平台 0.10%」下断言，但两数**分母不同**
 * （本探针 = 滚动期帧数，平台 = 全部帧数）。同轮重测**绝对帧数同量级**（本 23 / 平台判据 10 / gfxinfo 19），
 * **不得**把本探针比率与 `gfxinfo` 比率直接相除。
 *
 * ⚠ **帧回调只在滚动期挂**：`postFrameCallback` 自续 = 强制持续出帧（耗电且焐热管线污染测量）——滚动开始才挂、停止即摘。
 * ⚠ **停止后补一次延迟汇总**：位图解码发生在「滚到位」那一帧附近，可能晚于 `isScrollInProgress`
 * 翻 false 的瞬间落地；只 flush 一次会把这条关键证据漏掉。
 */
@Composable
internal fun RichPerfScrollProbe(listState: LazyListState) {
    if (!ProbeGate.ON) return // 全局闸：不设预算、不挂 Choreographer 自续回调、不注册 flush
    val view = LocalView.current
    DisposableEffect(view) {
        RichPerfProbe.setBudgetMs(1000f / (view.display?.refreshRate ?: 60f))
        onDispose { }
    }
    LaunchedEffect(listState) {
        val choreographer = Choreographer.getInstance()
        var callback: Choreographer.FrameCallback? = null
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) {
                    if (callback == null) {
                        val cb = object : Choreographer.FrameCallback {
                            override fun doFrame(frameTimeNanos: Long) {
                                RichPerfProbe.onFrame(frameTimeNanos)
                                choreographer.postFrameCallback(this)
                            }
                        }
                        callback = cb
                        choreographer.postFrameCallback(cb)
                    }
                } else {
                    callback?.let { choreographer.removeFrameCallback(it) }
                    callback = null
                    RichPerfProbe.flush("滚动停止")
                    // 落位/解码可能晚于停止瞬间：稍后补一次（有数据才打，见 flush 空守卫）
                    delay(1200L)
                    RichPerfProbe.flush("停止后补")
                }
            }
    }
}
