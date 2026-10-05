package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 新旧实现**逐项对拍**：O(n) 重写的语义保真证据（2026-09-25 性能整改）。
 *
 * [legacyFlatten] / [legacyVersions] 是整改前 `MessageRepositoryImpl` 内的旧算法**逐字副本**，
 * 只作 oracle 只读使用、**永不修改**（要改先问：是不是新实现错了？）。
 * 旧的 O(n²) 写法虽然慢，但它是被线上数据验证过的语义基准 —— 200 组随机构造树逐项相等，
 * 比任何手写用例都更能证明「只提速、不改语义」。
 *
 * 随机树刻意注入：多版本组（swipe / 编辑）、组内零条或两条 isSelected、孤儿父、成环、
 * createdAt 小范围重复（高平局率）、行序打乱（**调用方不保证 SQL 顺序**）。
 */
class TimelineOracleTest {

    /** 旧实现副本（整改前版本，O(n²)：每轮两次 `rows.filter{}` 全表扫）。 */
    private fun legacyFlatten(rows: List<MessageEntity>): List<MessageEntity> {
        if (rows.isEmpty()) return emptyList()
        val byId = rows.associateBy { it.id }
        val root = rows.firstOrNull { it.parentId == null }
            ?: rows.firstOrNull { it.parentId != null && byId[it.parentId] == null }
            ?: return rows.sortedBy { it.createdAt }

        val result = mutableListOf<MessageEntity>()
        val visited = mutableSetOf<String>()
        var current: MessageEntity? = root
        while (current != null && visited.add(current.id)) {
            val groupId = current.swipeGroupId ?: current.id
            val group = rows.filter { (it.swipeGroupId ?: it.id) == groupId }
            val rep = group.firstOrNull { it.isSelected } ?: group.minByOrNull { it.versionIndex } ?: current
            result.add(rep)
            // 孩子挂在「当前选中版本行」上（ChatGPT 式分叉）；swipe 多版本由上面 group 解析，多孩子取最早
            current = rows.filter { it.parentId == rep.id }.minByOrNull { it.createdAt }
        }
        return result
    }

    /** 旧实现副本：版本图（每 id → 全组有序 id）。 */
    private fun legacyVersions(rows: List<MessageEntity>): Map<String, List<String>> =
        rows.groupBy { it.swipeGroupId ?: it.id }
            .mapValues { (_, group) -> group.sortedBy { it.versionIndex }.map { it.id } }
            .entries
            .flatMap { (_, ids) -> ids.map { it to ids } }
            .toMap()

    /** 随机构造一棵（多半是坏的）消息树：行序打乱、时间戳小范围重复、含孤儿父与环。 */
    private fun randomRows(rnd: Random, maxNodes: Int = 12): List<MessageEntity> {
        val n = rnd.nextInt(1, maxNodes + 1)
        val allIds = (0 until n).map { "n$it" }

        // ① 切版本组：每个节点先自成一组，再按概率并入某个已存在的组（模拟 swipe / 编辑多版本）
        val groupOf = HashMap<String, String>()
        val membersOf = HashMap<String, MutableList<String>>()
        for (id in allIds) {
            val existing = groupOf.values.toSet().toList()
            val g = if (existing.isNotEmpty() && rnd.nextInt(100) < 30) existing[rnd.nextInt(existing.size)] else id
            groupOf[id] = g
            membersOf.getOrPut(g) { ArrayList() }.add(id)
        }
        // ② 每组的 isSelected：多数恰好一条，少数零条（压回退）/ 两条（压平局）
        val selectedOf = HashMap<String, List<String>>()
        for ((g, members) in membersOf) {
            val roll = rnd.nextInt(100)
            selectedOf[g] = when {
                roll < 15 -> emptyList()
                roll < 25 -> members.take(2)
                else -> listOf(members[rnd.nextInt(members.size)])
            }
        }
        // ③ parent / createdAt 全随机，最后打乱行序（调用方不保证 SQL 顺序，new 实现必须靠严格 < 单行 reduce）
        val rows = allIds.mapIndexed { i, id ->
            val parent = when {
                i == 0 -> if (rnd.nextInt(100) < 60) null else "ghost0"
                rnd.nextInt(100) < 15 -> null // 另起一根（同组多版本 parentId 全 null，真实数据常态）
                rnd.nextInt(100) < 8 -> "ghost${rnd.nextInt(3)}" // 孤儿父
                rnd.nextInt(100) < 8 -> allIds[rnd.nextInt(allIds.size)] // 任意父 → 可能成环
                else -> allIds[rnd.nextInt(i)] // 向前挂 → 正常链（多数）
            }
            val g = groupOf.getValue(id)
            testMsg(
                id = id,
                parent = parent,
                group = g,
                version = membersOf.getValue(g).indexOf(id),
                selected = id in selectedOf.getValue(g),
                createdAt = rnd.nextLong(0, 6), // 小范围 ⇒ 平局频繁
            )
        }
        return rows.shuffled(rnd)
    }

    @Test
    fun `随机构造树_新旧flatten逐项相等`() {
        val rnd = Random(20260925)
        var multiNode = 0
        var dupRows = 0
        var deepChain = 0
        repeat(200) { round ->
            val rows = randomRows(rnd)
            val expected = legacyFlatten(rows).map { it.id }
            val actual = flattenTimeline(rows).map { it.id }
            val brief = rows.joinToString { "${it.id}<-${it.parentId}@${it.swipeGroupId}#${it.versionIndex}${if (it.isSelected) "*" else ""}" }
            assertEquals(expected, actual, "第 $round 轮 flatten 不一致：$brief")
            if (expected.size > 1) multiNode++
            if (expected.size != expected.toSet().size) dupRows++ // visited 语义下允许重复行
            if (expected.size >= 4) deepChain++
        }
        // 防止生成器退化（全落第三级兜底/空表）让对拍变成同义反复
        assertTrue(multiNode >= 60, "随机样本退化：多节点时间线仅 $multiNode/200")
        assertTrue(deepChain >= 10, "随机样本退化：4 节点以上深链仅 $deepChain/200")
        assertTrue(dupRows >= 1, "随机样本未覆盖环状重复行路径（distinctBy 的防护前提）")
    }

    @Test
    fun `随机构造树_新旧versions逐项相等`() {
        val rnd = Random(20260926)
        var multiVersion = 0
        repeat(200) { round ->
            val rows = randomRows(rnd)
            val expected = legacyVersions(rows)
            val actual = buildVersions(rows)
            assertEquals(expected, actual, "第 $round 轮 versions 不一致：rows=${rows.map { it.id }}")
            assertTrue(actual.keys.none { id -> rows.none { it.id == id } }, "版本图出现了表外的键")
            if (expected.values.any { it.size > 1 }) multiVersion++
        }
        assertTrue(multiVersion >= 40, "随机样本退化：多版本组仅 $multiVersion/200")
    }
}