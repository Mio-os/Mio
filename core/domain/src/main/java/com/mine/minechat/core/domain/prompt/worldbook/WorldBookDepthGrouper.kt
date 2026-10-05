package com.mine.minechat.core.domain.prompt.worldbook

/** (depth, role) 分组结果；[content] = 组内条目 '\n' join（对照 Python g['content']）。 */
data class DepthGroup(
    val depth: Int,
    val role: Int,
    val entries: List<WorldInfoEntry>,
    val content: String,
)

/**
 * AT_DEPTH 条目分组（对照 worldinfo.py group_depth，方案.md 坑点 2）。
 *
 * 源码机制：`sorted(key=-order)` 降序后逐条 unshift 进 (depth,role) 组 →
 * 组内净效果 = order 升序、**同 order 组内 = 激活顺序的逆序**（unshift 再翻一次）；
 * 组间按 -depth 稳定排序（depth 大的先注入，同 depth 保持首见序）。
 * 空白 content 条目直接滤掉（不建组）。
 *
 * 两次排序都必须稳定（Python sorted / Kotlin sortedByDescending 均稳定，语义对齐）。
 */
object WorldBookDepthGrouper {

    fun group(entries: List<WorldInfoEntry>): List<DepthGroup> {
        val usable = entries.filter { it.content.isNotBlank() }
        val keys = mutableListOf<Pair<Int, Int>>()
        val groups = mutableListOf<MutableList<WorldInfoEntry>>()
        for (e in usable.sortedByDescending { it.order }) {
            val key = e.depth to e.role
            var gi = keys.indexOf(key)
            if (gi < 0) {
                keys += key
                groups.add(mutableListOf())
                gi = keys.size - 1
            }
            groups[gi].add(0, e) // unshift
        }
        return groups.indices
            .map { i ->
                DepthGroup(
                    depth = keys[i].first,
                    role = keys[i].second,
                    entries = groups[i].toList(),
                    content = groups[i].joinToString("\n") { it.content },
                )
            }
            .sortedByDescending { it.depth } // 稳定：同 depth 保持首见序
    }
}
