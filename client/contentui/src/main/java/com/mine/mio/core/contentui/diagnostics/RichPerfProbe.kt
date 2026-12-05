package com.mine.mio.core.contentui.diagnostics

import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import java.util.Locale

// P1 正文构建 / 富内容位图缓存测量仪表：段耗时 recordCostNs/cost，
// 消费方 = MarkdownParseCache、MarkdownText；只写内存环形缓冲、汇总一次性落盘
object RichPerfProbe {

    private const val CAP = 1024
    private const val KIND_COST = 1

    private val lock = Any()
    private val stamps = LongArray(CAP)
    private val labels = arrayOfNulls<String>(CAP)
    private val costs = LongArray(CAP)
    private val kinds = IntArray(CAP)
    private var count = 0
    private var dropped = 0

    // P1 正文构建取证见 BodyBuildProbe（独立文件，归属不同）

    // 记一个常量标签的耗时段（入参纳秒；标签勿拼明细）
    fun recordCostNs(label: String, nanos: Long) {
        if (!ProbeGate.uiPerfOn) return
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

    // 量一段同步耗时（如位图解码）并记录；返回原值，调用点零改动。闸 = 全局 ProbeGate（关 = 直跑不计时）
    fun <T> cost(label: String, detail: String, block: () -> T): T {
        if (!ProbeGate.uiPerfOn) return block()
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

    // 汇总落盘（有明确停止时机时一次性调用，如滚动停止）；无数据直接返回
    fun flush(reason: String) {
        val lines = ArrayList<String>(16)
        synchronized(lock) {
            val bodyLines = BodyBuildProbe.summaryLines()
            if (count == 0 && bodyLines.isEmpty()) return
            val costCount = LinkedHashMap<String, Int>()
            val costTotal = LinkedHashMap<String, Long>()
            val costMax = LinkedHashMap<String, Long>()
            for (i in 0 until count) {
                val label = labels[i] ?: continue
                costCount[label] = (costCount[label] ?: 0) + 1
                costTotal[label] = (costTotal[label] ?: 0L) + costs[i]
                if (costs[i] > (costMax[label] ?: 0L)) costMax[label] = costs[i]
            }
            if (count > 0) {
                lines += "=== 汇总 原因=$reason 事件=$count(丢$dropped) ==="
                costTotal.entries.sortedByDescending { it.value }.take(8).forEach { (label, total) ->
                    val n = costCount[label] ?: 0
                    lines += "段耗时 $label: 次数=$n 合计=${ms(total)}ms 最大=${ms(costMax[label] ?: 0L)}ms 均=${ms(total / n.coerceAtLeast(1))}ms"
                }
            }
            lines += bodyLines
            count = 0
            dropped = 0
        }
        lines.forEach { MineLog.w(TAG, "RichPerf: $it") }
    }

    // 纳秒 → 毫秒文本，三位小数
    private fun ms(ns: Long): String = String.format(Locale.US, "%.3f", ns / 1_000_000.0)

    private const val TAG = "RichPerf"
}
