package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * flattenTimeline 单测（ChatGPT 式分叉树语义）：
 * 孩子挂「当前选中版本行」的 id（不是组代表），左右切换版本 = 切换整棵下游子树；
 * is_selected 即落库分支指针；同一版本多孩子（罕见 fork）取最早一支；visited 防环。
 */
class TimelineFlattenTest {

    private fun msg(
        id: String,
        parent: String? = null,
        group: String? = id,
        version: Int = 0,
        selected: Boolean = true,
        createdAt: Long = 0L,
    ) = MessageEntity(
        id = id,
        sessionId = "s1",
        role = "User",
        parentId = parent,
        swipeGroupId = group,
        versionIndex = version,
        isSelected = selected,
        content = id,
        modelId = null,
        createdAt = createdAt,
    )

    private fun ids(rows: List<MessageEntity>) = flattenTimeline(rows).map { it.id }

    @Test
    fun `空表返回空时间线`() {
        assertEquals(emptyList<String>(), ids(emptyList()))
    }

    @Test
    fun `线性链完整可见`() {
        val rows = listOf(
            msg("g", createdAt = 1),
            msg("u1", parent = "g", createdAt = 2),
            msg("a1", parent = "u1", createdAt = 3),
            msg("u2", parent = "a1", createdAt = 4),
        )
        assertEquals(listOf("g", "u1", "a1", "u2"), ids(rows))
    }

    @Test
    fun `插话链_回复挂在最后一个插话下_即便回复先开跑`() {
        // 2026-11-02 根因锁定（生成中插话）：回复 createdAt = 轮起时刻（早于插话领取时刻）。
        // 旧写法（回复挂 U）= 兄弟 ⇒ 取最早孩子时回复把插话挤出主链「写进去了却看不见」；
        // 正确形状 = U → S1 → S2 → A（A 挂 S2），flatten 不看 createdAt 也能保序走完整链。
        val rows = listOf(
            msg("u1", createdAt = 1),
            msg("s1", parent = "u1", createdAt = 5),
            msg("s2", parent = "s1", createdAt = 6),
            msg("a1", parent = "s2", createdAt = 2),
        )
        assertEquals(listOf("u1", "s1", "s2", "a1"), ids(rows))
    }

    @Test
    fun `反例_兄弟挂法_取最早孩子时插话被挤出主链`() {
        // 锚定罪证：a1 挂 u1（与 s1 同父）且 createdAt 更早 ⇒ s1 不在选中路径上。
        // 本例固定「不得这样挂」的形状：任何「回复锚 ≠ 链尾」的改法都会被此测试打回原形。
        val rows = listOf(
            msg("u1", createdAt = 1),
            msg("a1", parent = "u1", createdAt = 2),
            msg("s1", parent = "u1", createdAt = 5),
        )
        assertEquals(listOf("u1", "a1"), ids(rows))
    }

    @Test
    fun `编辑开新分支_新版本无孩子_旧下游隐藏`() {
        // 用户消息编辑后：v0 失选、v1（u_edit）选中；旧回复 a1 仍挂 v0 行下
        val rows = listOf(
            msg("u", group = "u", version = 0, selected = false, createdAt = 1),
            msg("u_edit", group = "u", version = 1, selected = true, createdAt = 2),
            msg("a1", parent = "u", createdAt = 3),
        )
        assertEquals(listOf("u_edit"), ids(rows))
    }

    @Test
    fun `切回旧版本_旧子树恢复可见`() {
        val rows = listOf(
            msg("u", group = "u", version = 0, selected = true, createdAt = 1),
            msg("u_edit", group = "u", version = 1, selected = false, createdAt = 2),
            msg("a1", parent = "u", createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }

    @Test
    fun `左右切换拼接_两版本各挂各的下游`() {
        // 用户消息 2 版本：v0「你好」→ a_old；v1「我不好」→ a_new（编辑后重生成的新分支）
        val base = listOf(
            msg("u", group = "u", version = 0, selected = false, createdAt = 1),
            msg("u_e", group = "u", version = 1, selected = true, createdAt = 2),
            msg("a_old", parent = "u", createdAt = 3),
            msg("a_new", parent = "u_e", createdAt = 4),
        )
        // 选中 v1 → 拼 v1 的下游
        assertEquals(listOf("u_e", "a_new"), ids(base))
        // 切回 v0 → 拼 v0 的下游
        val v0Selected = base.map {
            when (it.id) {
                "u" -> it.copy(isSelected = true)
                "u_e" -> it.copy(isSelected = false)
                else -> it
            }
        }
        assertEquals(listOf("u", "a_old"), ids(v0Selected))
    }

    @Test
    fun `下游延续跨版本_选中版本决定后续整条链`() {
        // v1 分支下继续聊了两轮；切回 v0 只见 v0 的一轮
        val rows = listOf(
            msg("u", group = "u", version = 0, selected = true, createdAt = 1),
            msg("u_e", group = "u", version = 1, selected = false, createdAt = 2),
            msg("a_old", parent = "u", createdAt = 3),
            msg("a_new", parent = "u_e", createdAt = 4),
            msg("u2", parent = "a_new", createdAt = 5),
            msg("a2", parent = "u2", createdAt = 6),
        )
        assertEquals(listOf("u", "a_old"), ids(rows))
        val v1Selected = rows.map {
            when (it.id) {
                "u" -> it.copy(isSelected = false)
                "u_e" -> it.copy(isSelected = true)
                else -> it
            }
        }
        assertEquals(listOf("u_e", "a_new", "u2", "a2"), ids(v1Selected))
    }

    @Test
    fun `助手重生成切到新版本_下游随分支隐藏`() {
        // 助手组 2 版本共父 u；对话曾在 v0 下延续（u2），切到 v1 → v1 下游为空
        val rows = listOf(
            msg("u", createdAt = 1),
            msg("a", group = "a", version = 0, selected = false, parent = "u", createdAt = 2),
            msg("a_r1", group = "a", version = 1, selected = true, parent = "u", createdAt = 3),
            msg("u2", parent = "a", createdAt = 4),
        )
        assertEquals(listOf("u", "a_r1"), ids(rows))
    }

    @Test
    fun `根组选中非v0_遍历从选中版本起`() {
        // 开场白组（parent 全 null）v1 选中；首条用户消息挂 v1 行下
        val rows = listOf(
            msg("g", group = "g", version = 0, selected = false, createdAt = 1),
            msg("g_v1", group = "g", version = 1, selected = true, createdAt = 2),
            msg("u1", parent = "g_v1", createdAt = 3),
        )
        assertEquals(listOf("g_v1", "u1"), ids(rows))
    }

    @Test
    fun `同版本多孩子取最早一支`() {
        val rows = listOf(
            msg("u", createdAt = 1),
            msg("a_late", parent = "u", createdAt = 3),
            msg("a_early", parent = "u", createdAt = 2),
        )
        assertEquals(listOf("u", "a_early"), ids(rows))
    }

    @Test
    fun `组内无选中行_回退最小版本下标`() {
        val rows = listOf(
            msg("u", group = "u", version = 0, selected = false, createdAt = 1),
            msg("u_e", group = "u", version = 1, selected = false, createdAt = 2),
            msg("a1", parent = "u", createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }

    @Test
    fun `环状坏数据_visited兜底终止不无限循环`() {
        // 人为坏数据成环：c1 的孩子 r_x 属根组 r（组代表解析回 r）→ r → c1 → r…
        // visited 兜底必须让遍历终止，输出规模不超行数
        val rows = listOf(
            msg("r", createdAt = 1),
            msg("c1", parent = "r", createdAt = 2),
            msg("r_x", parent = "c1", group = "r", version = 1, selected = false, createdAt = 3),
        )
        val result = ids(rows)
        assertTrue(result.size <= rows.size)
        assertEquals("r", result.first())
    }
}
