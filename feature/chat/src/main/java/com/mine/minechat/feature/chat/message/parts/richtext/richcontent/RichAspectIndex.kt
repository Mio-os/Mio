package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

// 快照宽高比内存索引（language|sourceHash → 宽/高）：冷启动首帧占位高的唯一真值来源。
// 磁盘仓（RichContentSnapshotStore）在索引载入/写入/清空后把全表推进来；组合期只做无锁内存读、零 IO。
// 键 = 仓反查同构（不看宽桶/主题戳：占位只要真高，同键多条目取时间戳最新 ⇒ 与 latestKeyFor 同裁决）。
//
// 为什么键里不含宽桶：宽高比按构造就近似宽度无关——超一屏的文档截高 = 一屏高，比值 = 1/屏幕比；
// 不足一屏的文档高度随宽度重排同比缩放，比值≈常数。故同一份源码跨宽度用同一比值占位，误差在一帧之内。
internal object RichAspectIndex {

    @Volatile
    private var aspects: Map<String, Float> = emptyMap()

    // 整表发布（仓在载入/写入/清空后调用）：同键多条目按时间戳升序覆写 ⇒ 留最新。
    fun publish(entries: Collection<RichContentSnapshotStore.Entry>) {
        val map = HashMap<String, Float>(entries.size * 2)
        entries.sortedBy { it.timestampMs }.forEach { map[keyOf(it.language, it.sourceHash)] = it.aspectRatio }
        aspects = map
    }

    // 组合期同步查（纯内存，帧内可调）：null = 该源码从未渲染过（首现，只能走中性占位）。
    fun aspectFor(language: String, sourceHash: String): Float? =
        aspects[keyOf(language, sourceHash)]?.takeIf { it > 0f }

    private fun keyOf(language: String, sourceHash: String) = "$language|$sourceHash"
}

