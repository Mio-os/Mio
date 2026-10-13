package com.mine.minechat.feature.chat.message

import java.util.Locale

/**
 * **P1 正文构建取证**（2026-10-13，TODO(debug)：**只测量不改行为**，裁决前不加缓存；结案后整体删除）。
 *
 * ## 为什么单独一个文件
 * 与 [RichPerfProbe]（帧/事件总账）分开：本类是**正文渲染层**的专项账面，两者生命周期与归属不同
 * ——`RichPerfProbe` 是富内容性能基础设施（T17 后留用），本类只服务 P1 这一项。另 `RichPerfProbe`
 * 撞了 300 行硬门，拆分同时守规。
 *
 * ## 背景（实测修正的归因）
 * 原假设「Markdown 解析在重组热路径反复发生」**已被实测否证**：290 秒日志内主线程解析仅 **3 次**
 * （13.2 / 3.3 / 2.3 ms），且**无一次落在卡顿帧窗口**；解析缓存命中遍布日志（取产物「命中」15 次
 * **合计 0.1ms**）。而 `MarkdownInline` 的 `buildAnnotatedString` **无 remember** ⇒ 每次重组无条件
 * 重建整个 `AnnotatedString`（一窗 473 次重组 = 473 次重建）。故第一调查对象改为**本层**。
 *
 * ## 采集三数 + 形状（外部评审要求）
 * 「次数 / 合计 / 最大」= GPT 点名的三数；**另记形状**——一次 100 节点与一次 5 节点不是同一成本，
 * 只报平均耗时会掩盖它，故分记 `节点 / span / 行内公式` 的累计与最大。
 *
 * 线程纪律：调用点全在主线程（组合期）；加锁纯属防御（与 [RichPerfProbe] 同）。
 */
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

    /**
     * 记一次 `buildAnnotatedString` 构建。`spans` 由调用点从成品上读（`spanStyles + paragraphStyles`），
     * 故是**真实产物形状**而非输入推测。
     *
     * ⚠ **入参是纳秒，不是毫秒**：首轮曾传 `ms = (nanoTime 差) / 1_000_000`，**在源头就把亚毫秒截成 0**——
     * 1680 次构建全部记 0，等于把「每次 0.4ms × 1680 次 = 672ms」抹平。**精度必须在调用点之前保住**。
     */
    fun record(nanos: Long, nodes: Int, spans: Int, inlineFormulas: Int) {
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

    /** 节点数桶：聚合标签用（避免明细碎片化，同时保留「越多越贵」相关性）。 */
    fun nodeBucket(n: Int): String = when {
        n <= 3 -> "1-3"
        n <= 10 -> "4-10"
        n <= 40 -> "11-40"
        else -> "40+"
    }

    /** 汇总行（本窗有数据才产出，产出即归零——与 [RichPerfProbe.flush] 同拍）。 */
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

    /**
     * 纳秒 → 毫秒文本，**保留三位小数**。
     * ⚠ 首轮用「纳秒/1_000_000 取整」⇒ 亚毫秒全变 0.0，1680 次构建的量级被完全抹平。此处不再截断。
     */
    private fun fmt(ns: Long): String = String.format(Locale.US, "%.3f", ns / 1_000_000.0)
}
