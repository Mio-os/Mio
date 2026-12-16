package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 线性槽位随机对拍：200 组随机槽位（含多版本、槽序平局、行序打乱）验证 flattenTimeline 与 buildVersions 的不变量。
class TimelineOracleTest {

    private fun referenceFlatten(rows: List<MessageEntity>): List<MessageEntity> =
        rows.groupBy { it.slotId }
            .entries
            .map { (slotId, group) ->
                val rep = group.firstOrNull { it.isSelected } ?: group.minByOrNull { it.versionIndex } ?: group.first()
                Triple(group.minOf { it.slotOrder }, rep.createdAt, slotId) to rep
            }
            .sortedWith(compareBy({ it.first.first }, { it.first.second }, { it.first.third }))
            .map { it.second }

    private fun referenceVersions(rows: List<MessageEntity>): Map<String, List<String>> {
        val locked = rows.any { it.role.equals("User", ignoreCase = true) }
        return rows.groupBy { it.slotId }
            .entries
            .flatMap { (_, group) ->
                if (locked) {
                    val rep = group.firstOrNull { it.isSelected } ?: group.minByOrNull { it.versionIndex } ?: group.first()
                    val single = listOf(rep.id)
                    group.map { it.id to single }
                } else {
                    val ids = group.sortedBy { it.versionIndex }.map { it.id }
                    ids.map { it to ids }
                }
            }
            .toMap()
    }

    private fun randomRows(rnd: Random, maxNodes: Int = 14): List<MessageEntity> {
        val n = rnd.nextInt(1, maxNodes + 1)
        val allIds = (0 until n).map { "n$it" }
        val slotOf = HashMap<String, String>()
        val orderOf = HashMap<String, Long>()
        val membersOf = HashMap<String, MutableList<String>>()
        for (id in allIds) {
            val existing = slotOf.values.distinct()
            val slot = if (existing.isNotEmpty() && rnd.nextInt(100) < 35) existing[rnd.nextInt(existing.size)] else id
            slotOf[id] = slot
            orderOf.putIfAbsent(slot, rnd.nextLong(1, 8) * SLOT_STEP)
            membersOf.getOrPut(slot) { ArrayList() }.add(id)
        }
        val selectedOf = HashMap<String, List<String>>()
        for ((slot, members) in membersOf) {
            val roll = rnd.nextInt(100)
            selectedOf[slot] = when {
                roll < 15 -> emptyList()
                roll < 25 -> members.take(2)
                else -> listOf(members[rnd.nextInt(members.size)])
            }
        }
        val hasUser = rnd.nextBoolean()
        return allIds.mapIndexed { idx, id ->
            val slot = slotOf.getValue(id)
            testMsg(
                id = id,
                slotId = slot,
                slotOrder = orderOf.getValue(slot),
                version = membersOf.getValue(slot).indexOf(id),
                selected = id in selectedOf.getValue(slot),
                createdAt = rnd.nextLong(0, 6),
                role = if (hasUser && idx == 0) "User" else "Assistant",
            )
        }.shuffled(rnd)
    }

    @Test
    fun `随机槽位_flatten逐项相等且无重复id`() {
        val rnd = Random(20261202)
        var multiSlot = 0
        repeat(200) { round ->
            val rows = randomRows(rnd)
            val expected = referenceFlatten(rows).map { it.id }
            val actual = flattenTimeline(rows).map { it.id }
            assertEquals(expected, actual, "第 $round 轮 flatten 不一致")
            assertEquals(actual.size, actual.toSet().size, "线性槽位时间线绝不应出现重复 id")
            if (actual.size > 1) multiSlot++
        }
        assertTrue(multiSlot >= 100)
    }

    @Test
    fun `随机槽位_versions逐项相等`() {
        val rnd = Random(20261203)
        var multiVersion = 0
        var lockedRounds = 0
        repeat(200) { round ->
            val rows = randomRows(rnd)
            val expected = referenceVersions(rows)
            val actual = buildVersions(rows)
            assertEquals(expected, actual, "第 $round 轮 versions 不一致")
            if (expected.values.any { it.size > 1 }) multiVersion++
            if (rows.any { it.role == "User" }) {
                lockedRounds++
                assertTrue(actual.values.all { it.size == 1 }, "第 $round 轮含用户消息却暴露多版本")
            }
        }
        assertTrue(multiVersion >= 30)
        assertTrue(lockedRounds >= 50)
    }
}
