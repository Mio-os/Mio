package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 线性槽位重组的边界用例：代表解析回退与平局规则、slotOrder 平局按 createdAt/slotId 确定性排序、版本图构建。
class TimelineEdgeCaseTest {

    private fun ids(rows: List<MessageEntity>) = flattenTimeline(rows).map { it.id }

    @Test
    fun `槽内两条isSelected_取行序首条`() {
        val rows = listOf(
            testMsg("u", slotId = "u", slotOrder = 10_000L, version = 0, selected = true, createdAt = 1),
            testMsg("u2", slotId = "u", slotOrder = 10_000L, version = 1, selected = true, createdAt = 2),
            testMsg("a1", slotId = "a1", slotOrder = 20_000L, createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }

    @Test
    fun `无选中且版本下标平局_取行序首条`() {
        val rows = listOf(
            testMsg("u", slotId = "u", slotOrder = 10_000L, version = 0, selected = false, createdAt = 1),
            testMsg("u2", slotId = "u", slotOrder = 10_000L, version = 0, selected = false, createdAt = 2),
            testMsg("a1", slotId = "a1", slotOrder = 20_000L, createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }

    @Test
    fun `slotOrder 平局时按 createdAt 再按 slotId 稳定排序`() {
        val rows = listOf(
            testMsg("b", slotId = "slot_b", slotOrder = 10_000L, createdAt = 5),
            testMsg("a", slotId = "slot_a", slotOrder = 10_000L, createdAt = 5),
            testMsg("early", slotId = "slot_z", slotOrder = 10_000L, createdAt = 1),
        )
        assertEquals(listOf("early", "a", "b"), ids(rows))
    }

    @Test
    fun `中间插摘要槽位按 slotOrder 准确落位而非 createdAt`() {
        val rows = listOf(
            testMsg("u1", slotOrder = 10_000L, createdAt = 1),
            testMsg("a1", slotOrder = 20_000L, createdAt = 2),
            testMsg("u2", slotOrder = 30_000L, createdAt = 3),
            testMsg("summary", slotOrder = 25_000L, createdAt = 999),
        )
        assertEquals(listOf("u1", "a1", "summary", "u2"), ids(rows))
    }

    @Test
    fun `版本图_开场白未发用户消息前每个id映射全槽且按下标升序`() {
        val rows = listOf(
            testMsg("a", slotId = "g", slotOrder = 10_000L, version = 2, createdAt = 1, role = "Assistant"),
            testMsg("b", slotId = "g", slotOrder = 10_000L, version = 0, createdAt = 2, role = "Assistant"),
            testMsg("c", slotId = "g", slotOrder = 10_000L, version = 1, createdAt = 3, role = "Assistant"),
            testMsg("z", slotId = "z", slotOrder = 20_000L, createdAt = 4, role = "Assistant"),
        )
        val expected = listOf("b", "c", "a")
        assertEquals(
            mapOf("b" to expected, "c" to expected, "a" to expected, "z" to listOf("z")),
            buildVersions(rows),
        )
    }

    @Test
    fun `版本图_开场白下标平局保持行序且出现用户消息后全槽锁死单元素`() {
        val greetingRows = listOf(
            testMsg("p", slotId = "g", slotOrder = 10_000L, version = 0, createdAt = 1, role = "Assistant"),
            testMsg("q", slotId = "g", slotOrder = 10_000L, version = 0, createdAt = 2, role = "Assistant"),
        )
        val expected = listOf("p", "q")
        assertEquals(mapOf("p" to expected, "q" to expected), buildVersions(greetingRows))

        // 反例：一旦存在 User 消息，旧多版本槽位也强制收口为单元素 [rep.id]
        val lockedRows = greetingRows + testMsg("u1", slotId = "u1", slotOrder = 20_000L, createdAt = 3, role = "User")
        assertEquals(
            mapOf("p" to listOf("p"), "q" to listOf("p"), "u1" to listOf("u1")),
            buildVersions(lockedRows),
        )
    }

    @Test
    fun `版本图_空表返回空图`() {
        assertTrue(buildVersions(emptyList()).isEmpty())
    }
}
