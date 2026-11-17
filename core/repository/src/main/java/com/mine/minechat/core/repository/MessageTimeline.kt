package com.mine.minechat.core.repository

import com.mine.minechat.core.database.dao.MessagePathRow
import com.mine.minechat.core.database.entity.MessageEntity

// 会话消息树重组纯函数（ChatGPT 式分叉树）：孩子 parent_id 指向具体版本行，
// 每轮取组内 is_selected 版本当代表、沿代表自身 id 找孩子；切版本 = 切整棵下游子树
internal fun MessageEntity.pathRow() =
    MessagePathRow(id, parentId, swipeGroupId, versionIndex, isSelected, createdAt)

internal fun flattenTimeline(rows: List<MessageEntity>): List<MessageEntity> = selectedPath(
    rows, MessageEntity::id, MessageEntity::parentId, MessageEntity::swipeGroupId,
    MessageEntity::versionIndex, MessageEntity::isSelected, MessageEntity::createdAt,
)

internal data class SelectedMessagePath(
    val path: List<MessagePathRow>,
    val versionGroups: Map<String, List<MessagePathRow>>,
)

internal fun selectedPath(rows: List<MessagePathRow>): SelectedMessagePath {
    val groups = HashMap<String, MutableList<MessagePathRow>>()
    val path = selectedPath(
        rows, MessagePathRow::id, MessagePathRow::parentId, MessagePathRow::swipeGroupId,
        MessagePathRow::versionIndex, MessagePathRow::isSelected, MessagePathRow::createdAt, groups,
    )
    return SelectedMessagePath(path, groups)
}

private fun <Row : Any> selectedPath(
    rows: List<Row>,
    id: (Row) -> String,
    parentId: (Row) -> String?,
    groupId: (Row) -> String?,
    version: (Row) -> Int,
    selected: (Row) -> Boolean,
    createdAt: (Row) -> Long,
    versionGroups: MutableMap<String, MutableList<Row>>? = null,
): List<Row> {
    if (rows.isEmpty()) return emptyList()
    val ids = rows.mapTo(HashSet(rows.size), id)
    val root = rows.firstOrNull { parentId(it) == null }
        ?: rows.firstOrNull { parentId(it) !in ids }
    if (root == null) {
        versionGroups?.let { rows.groupByTo(it) { row -> groupId(row) ?: id(row) } }
        return rows.sortedBy(createdAt)
    }
    val byGroup = versionGroups ?: HashMap<String, MutableList<Row>>()
    val firstChildOf = HashMap<String, Row>()
    for (row in rows) {
        byGroup.getOrPut(groupId(row) ?: id(row)) { ArrayList(1) }.add(row)
        val parent = parentId(row) ?: continue
        val child = firstChildOf[parent]
        if (child == null || createdAt(row) < createdAt(child)) firstChildOf[parent] = row
    }
    val result = ArrayList<Row>(rows.size)
    val visited = HashSet<String>()
    var current: Row? = root
    while (current != null && visited.add(id(current))) {
        val group = byGroup[groupId(current) ?: id(current)]
        val rep = group?.firstOrNull(selected) ?: group?.minByOrNull(version) ?: current
        result.add(rep)
        current = firstChildOf[id(rep)]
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
