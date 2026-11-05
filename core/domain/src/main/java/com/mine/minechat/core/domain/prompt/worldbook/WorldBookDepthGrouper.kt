package com.mine.minechat.core.domain.prompt.worldbook

// (depth, role) 分组结果；content = 组内条目 '\n' join。
data class DepthGroup(
    val depth: Int,
    val role: Int,
    val entries: List<WorldInfoEntry>,
    val content: String,
)

// AT_DEPTH 条目按 (depth, role) 分组，供 assembler 按 depth 注入聊天历史。
// 组内 order 升序、同 order 为激活序逆序；组间 depth 降序（两次排序均须稳定）。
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
