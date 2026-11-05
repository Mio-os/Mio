package com.mine.minechat.feature.chat.message

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import com.mine.minechat.core.model.log.ProbeGate
import java.util.Locale

// P1 正文构建取证探针：测量正文渲染层 buildAnnotatedString 的次数/合计/最大耗时与节点形状，供性能裁决。
internal object BodyBuildProbe {

    private val lock = Any()

    private var count = 0
    private var totalNs = 0L
    private var maxNs = 0L
    private var nodesSum = 0L
    private var spansSum = 0L
    private var inlineSum = 0L
    private var maxNodes = 0
    private var maxSpans = 0

    // 记一次正文构建；入参为纳秒（调用点不得提前截断精度）。
    fun record(nanos: Long, nodes: Int, spans: Int, inlineFormulas: Int) {
        if (!ProbeGate.ON) return
        synchronized(lock) {
            count++
            totalNs += nanos
            if (nanos > maxNs) maxNs = nanos
            nodesSum += nodes.toLong()
            spansSum += spans.toLong()
            inlineSum += inlineFormulas.toLong()
            if (nodes > maxNodes) maxNodes = nodes
            if (spans > maxSpans) maxSpans = spans
        }
    }

    // 节点数分桶，聚合标签用。
    fun nodeBucket(n: Int): String = when {
        n <= 3 -> "1-3"
        n <= 10 -> "4-10"
        n <= 40 -> "11-40"
        else -> "40+"
    }

    // 汇总行：本窗有数据才产出，产出即归零。
    fun summaryLines(): List<String> = synchronized(lock) {
        if (count == 0) return emptyList()
        val lines = listOf(
            "正文构建: 次数=$count 合计=${fmt(totalNs)}ms 最大=${fmt(maxNs)}ms " +
                "均=${fmt(totalNs / count)}ms │ 节点累计=$nodesSum 最大=$maxNodes " +
                "span累计=$spansSum 最大=$maxSpans 行内公式累计=$inlineSum",
        )
        count = 0
        totalNs = 0L
        maxNs = 0L
        nodesSum = 0L
        spansSum = 0L
        inlineSum = 0L
        maxNodes = 0
        maxSpans = 0
        lines
    }

    // 纳秒转毫秒文本，保留三位小数。
    private fun fmt(ns: Long): String = String.format(Locale.US, "%.3f", ns / 1_000_000.0)
}

// 大段 Text 测量计时：透传 layout 节点（行为零变），量 measure 全时长记入 RichPerfProbe；仅大段挂载。
internal fun Modifier.traceLargeTextMeasure(): Modifier =
    if (ProbeGate.ON) then( // 全局闸关 = 不挂测量节点（零开销零噪声）
        Modifier.layout { measurable, constraints ->
            val start = System.nanoTime()
            val placeable = measurable.measure(constraints)
            RichPerfProbe.recordCostNs("巨文本测量", System.nanoTime() - start)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
    ) else this
