package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity

// 会话消息树重组纯函数（ChatGPT 式分叉树）：孩子 parent_id 指向具体版本行，
// 每轮取组内 is_selected 版本当代表、沿代表自身 id 找孩子；切版本 = 切整棵下游子树
internal fun flattenTimeline(rows: List<MessageEntity>): List<MessageEntity> {
    if (rows.isEmpty()) return emptyList()

    // 根检测三级回退：parentId==null → 孤儿父 → 无根则全量按时间序
    val ids = HashSet<String>(rows.size)
    for (r in rows) ids.add(r.id)
    var root: MessageEntity? = null
    for (r in rows) {
        if (r.parentId == null) {
            root = r
            break
        }
    }
    if (root == null) {
        for (r in rows) {
            val p = r.parentId
            if (p != null && p !in ids) {
                root = r
                break
            }
        }
    }
    if (root == null) return rows.sortedBy { it.createdAt }

    // 两张索引表：按组解析代表、按父找最早孩子
    val byGroup = HashMap<String, MutableList<MessageEntity>>()
    val firstChildOf = HashMap<String, MessageEntity>()
    for (r in rows) {
        byGroup.getOrPut(r.swipeGroupId ?: r.id) { ArrayList(1) }.add(r)
        val p = r.parentId
        if (p != null) {
            val c = firstChildOf[p]
            // 严格 `<`：平局保留先遇到的那条（行序不保证 createdAt 有序）
            if (c == null || r.createdAt < c.createdAt) firstChildOf[p] = r
        }
    }

    val result = ArrayList<MessageEntity>(rows.size)
    val visited = HashSet<String>()
    var current: MessageEntity? = root
    while (current != null && visited.add(current.id)) {
        val group = byGroup[current.swipeGroupId ?: current.id]
        val rep = resolveRepresentative(group, current)
        result.add(rep)
        // 孩子挂当前选中版本行上；byParent 与 byGroup 正交（多孩子取最早）
        current = firstChildOf[rep.id]
    }
    return result
}

// 同组代表解析：is_selected 优先（平局取首个），无则 versionIndex 最小者，再否则回落 fallback；
// 供遍历与 insertSummary 门卫共用同一判据
internal fun resolveRepresentative(group: List<MessageEntity>?, fallback: MessageEntity): MessageEntity =
    group?.firstOrNull { it.isSelected } ?: group?.minByOrNull { it.versionIndex } ?: fallback

// 版本图：每个消息 id → 其同轮全部版本 id（按 versionIndex 升序）；键覆盖组内每个 id，消费方拿任意版本 id 都能查到
internal fun buildVersions(rows: List<MessageEntity>): Map<String, List<String>> {
    if (rows.isEmpty()) return emptyMap()
    val byGroup = HashMap<String, MutableList<MessageEntity>>()
    for (r in rows) byGroup.getOrPut(r.swipeGroupId ?: r.id) { ArrayList(1) }.add(r)
    val out = HashMap<String, List<String>>(byGroup.size * 2)
    for (group in byGroup.values) {
        val groupIds = group.sortedBy { it.versionIndex }.map { it.id }
        for (id in groupIds) out[id] = groupIds
    }
    return out
}