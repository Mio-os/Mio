package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// flattenTimeline 单测（自由组合式线性槽位语义）：
// 按 slot_id 分槽，槽间按 slot_order 升序排布，每槽独立切换版本，互不影响下游槽位。
class TimelineFlattenTest {

    private fun msg(
        id: String,
        slotId: String = id,
        slotOrder: Long? = null,
        version: Int = 0,
        selected: Boolean = true,
        createdAt: Long = 1L,
    ) = testMsg(id, slotId = slotId, slotOrder = slotOrder, version = version, selected = selected, createdAt = createdAt)

    private fun ids(rows: List<MessageEntity>) = flattenTimeline(rows).map { it.id }

    @Test
    fun `空表返回空时间线`() {
        assertEquals(emptyList<String>(), ids(emptyList()))
    }

    @Test
    fun `线性槽位按 slotOrder 完整可见`() {
        val rows = listOf(
            msg("u2", slotOrder = 40_000L, createdAt = 4),
            msg("g", slotOrder = 10_000L, createdAt = 1),
            msg("a1", slotOrder = 30_000L, createdAt = 3),
            msg("u1", slotOrder = 20_000L, createdAt = 2),
        )
        assertEquals(listOf("g", "u1", "a1", "u2"), ids(rows))
    }

    @Test
    fun `自由组合_切换上游槽位版本不影响下游任何槽位`() {
        val base = listOf(
            msg("u1", slotId = "s_u1", slotOrder = 10_000L, version = 0, selected = true, createdAt = 1),
            msg("a1_v0", slotId = "s_a1", slotOrder = 20_000L, version = 0, selected = true, createdAt = 2),
            msg("a1_v1", slotId = "s_a1", slotOrder = 20_000L, version = 1, selected = false, createdAt = 3),
            msg("u2", slotId = "s_u2", slotOrder = 30_000L, version = 0, selected = true, createdAt = 4),
            msg("a2_v0", slotId = "s_a2", slotOrder = 40_000L, version = 0, selected = false, createdAt = 5),
            msg("a2_v1", slotId = "s_a2", slotOrder = 40_000L, version = 1, selected = true, createdAt = 6),
        )
        assertEquals(listOf("u1", "a1_v0", "u2", "a2_v1"), ids(base))

        // 切换槽位 s_a1 到 v1：下游 u2 / a2_v1 原封不动保留
        val switched = base.map {
            when (it.id) {
                "a1_v0" -> it.copy(isSelected = false)
                "a1_v1" -> it.copy(isSelected = true)
                else -> it
            }
        }
        assertEquals(listOf("u1", "a1_v1", "u2", "a2_v1"), ids(switched))
    }

    @Test
    fun `编辑用户消息新增版本_下游槽位保持可见`() {
        val rows = listOf(
            msg("u", slotId = "u", slotOrder = 10_000L, version = 0, selected = false, createdAt = 1),
            msg("u_edit", slotId = "u", slotOrder = 10_000L, version = 1, selected = true, createdAt = 2),
            msg("a1", slotId = "a1", slotOrder = 20_000L, createdAt = 3),
        )
        assertEquals(listOf("u_edit", "a1"), ids(rows))
    }

    @Test
    fun `首槽选中非v0_时间线从选中版本起`() {
        val rows = listOf(
            msg("g", slotId = "g", slotOrder = 10_000L, version = 0, selected = false, createdAt = 1),
            msg("g_v1", slotId = "g", slotOrder = 10_000L, version = 1, selected = true, createdAt = 2),
            msg("u1", slotId = "u1", slotOrder = 20_000L, createdAt = 3),
        )
        assertEquals(listOf("g_v1", "u1"), ids(rows))
    }

    @Test
    fun `槽内无选中行_回退最小版本下标`() {
        val rows = listOf(
            msg("u", slotId = "u", slotOrder = 10_000L, version = 0, selected = false, createdAt = 1),
            msg("u_e", slotId = "u", slotOrder = 10_000L, version = 1, selected = false, createdAt = 2),
            msg("a1", slotId = "a1", slotOrder = 20_000L, createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }
}
