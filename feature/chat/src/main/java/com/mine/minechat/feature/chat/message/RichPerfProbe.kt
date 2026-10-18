package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import java.util.Locale

/**
 * **P1 正文构建 / 富内容位图缓存测量仪表**（internal object，2026-10-12 诞生于滚动卡顿取证；
 * 2026-10-18 十八拍 UI 帧滚动取证族拆除后**跨项留用**——滚动期 Choreographer 帧间隔装配已随族拆除，
 * 现役能力 = 点事件计数 [mark] / 段耗时 [recordCostNs] / [cost]，消费方 = MarkdownParseCache、
 * MarkdownText（P1 正文构建）与 RichBitmapCache（T17 位图缓存账面））。
 *
 * ⚠ **为什么自己攒缓冲、不逐次 `MineLog`**：`MineChatApp.sinkToFile` 每次调用都**同步 append 文件**
 * （`@Synchronized` + `appendText`）。在每秒几十次的组合路径上逐次打印 ⇒ **I/O 自身制造卡顿**，
 * 测量被污染（分不清是重组还是探针）。故只往内存环形缓冲写一条（一次数组赋值，纳秒级），
 * **汇总一次性落盘**。
 *
 * 线程纪律：入口仅主线程（组合期）；加锁纯属防御。
 */
internal object RichPerfProbe {

    private const val CAP = 1024
    private const val KIND_MARK = 0
    private const val KIND_COST = 1

    private val lock = Any()
    private val stamps = LongArray(CAP)
    private val labels = arrayOfNulls<String>(CAP)
    private val costs = LongArray(CAP)
    private val kinds = IntArray(CAP)
    private var count = 0
    private var dropped = 0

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

    // ===== P1 正文构建取证：见 BodyBuildProbe（独立文件——两者归属不同）=====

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

    /**
     * 汇总落盘（**有明确停止时机时一次性调用**，如滚动停止）。汇总后清空缓冲。
     * 无任何数据时直接返回（避免静止期的空报告噪声）。
     */
    fun flush(reason: String) {
        val lines = ArrayList<String>(16)
        synchronized(lock) {
            if (count == 0) return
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
            lines += "=== 汇总 原因=$reason 事件=$count(丢$dropped) ==="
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
            count = 0
            dropped = 0
        }
        lines.forEach { MineLog.w(TAG, "RichPerf: $it") }
    }

    /** 纳秒 → 毫秒文本，**三位小数**（首轮一位小数把 <0.05ms 显示成 0.0，掩盖真实量级）。 */
    private fun ms(ns: Long): String = String.format(Locale.US, "%.3f", ns / 1_000_000.0)

    private const val TAG = "RichPerf"
}
