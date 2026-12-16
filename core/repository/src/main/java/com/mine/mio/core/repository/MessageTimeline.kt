package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.MessagePathRow
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatRole

// 稀疏槽序步长：支持中间插摘要行（取中点），连续插满再整会话重排。
internal const val SLOT_STEP = 10_000L

// 自由组合式线性槽位重组：按 slot_id 分槽，槽间按 slot_order 升序排布，
// 每槽独立取 is_selected 版本当代表；切换任一槽位版本不影响下游任何槽位。
internal fun flattenTimeline(rows: List<MessageEntity>): List<MessageEntity> = selectedPath(
    rows,
    MessageEntity::slotId,
    MessageEntity::slotOrder,
    MessageEntity::versionIndex,
    MessageEntity::isSelected,
    MessageEntity::createdAt,
)

internal data class SelectedMessagePath(
    val path: List<MessagePathRow>,
    val versionGroups: Map<String, List<MessagePathRow>>,
)

internal fun selectedPath(rows: List<MessagePathRow>): SelectedMessagePath {
    val groups = HashMap<String, MutableList<MessagePathRow>>()
    val path = selectedPath(
        rows,
        MessagePathRow::slotId,
        MessagePathRow::slotOrder,
        MessagePathRow::versionIndex,
        MessagePathRow::isSelected,
        MessagePathRow::createdAt,
        groups,
    )
    return SelectedMessagePath(path, groups)
}

private fun <Row : Any> selectedPath(
    rows: List<Row>,
    slotId: (Row) -> String,
    slotOrder: (Row) -> Long,
    version: (Row) -> Int,
    selected: (Row) -> Boolean,
    createdAt: (Row) -> Long,
    versionGroups: MutableMap<String, MutableList<Row>>? = null,
): List<Row> {
    if (rows.isEmpty()) return emptyList()
    val bySlot = versionGroups ?: HashMap<String, MutableList<Row>>()
    for (row in rows) {
        bySlot.getOrPut(slotId(row)) { ArrayList(1) }.add(row)
    }
    return bySlot.entries
        .map { (sid, group) ->
            val rep = group.firstOrNull(selected) ?: group.minByOrNull(version) ?: group.first()
            val order = group.minOf(slotOrder)
            Triple(order, createdAt(rep), sid) to rep
        }
        .sortedWith(
            compareBy<Pair<Triple<Long, Long, String>, Row>>(
                { it.first.first },
                { it.first.second },
                { it.first.third },
            ),
        )
        .map { it.second }
}

// 同槽代表解析：is_selected 优先（平局取首个），无则 versionIndex 最小者，再否则回落 fallback；
// 供遍历与 insertSummary 门卫共用同一判据
internal fun resolveRepresentative(group: List<MessageEntity>?, fallback: MessageEntity): MessageEntity =
    group?.firstOrNull { it.isSelected } ?: group?.minByOrNull { it.versionIndex } ?: fallback

// 版本图：发出首条用户消息后锁死单轨，每个槽位仅暴露当前选中单元素 `[rep.id]`（所有端自动隐藏非开场白切换器）；
// 首条用户消息前（纯开场白会话）保留全部开场白版本 id（按 versionIndex 升序）供左右切换。
internal fun buildVersions(rows: List<MessageEntity>): Map<String, List<String>> {
    if (rows.isEmpty()) return emptyMap()
    val locked = rows.any { it.role.equals(ChatRole.User.name, ignoreCase = true) }
    val bySlot = HashMap<String, MutableList<MessageEntity>>()
    for (r in rows) bySlot.getOrPut(r.slotId) { ArrayList(1) }.add(r)
    val out = HashMap<String, List<String>>(bySlot.size * 2)
    for (group in bySlot.values) {
        if (locked) {
            val rep = resolveRepresentative(group, group.first())
            val single = listOf(rep.id)
            for (r in group) out[r.id] = single
        } else {
            val groupIds = group.sortedBy { it.versionIndex }.map { it.id }
            for (id in groupIds) out[id] = groupIds
        }
    }
    return out
}
