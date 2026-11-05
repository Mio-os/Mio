package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 时间线重组的边界/坏数据用例：根检测三级回退、代表解析回退与平局规则、
// 脏数据成环时出口去重前后的行为（重复 id = LazyColumn key 冲突崩溃）
class TimelineEdgeCaseTest {

    private fun ids(rows: List<MessageEntity>) = flattenTimeline(rows).map { it.id }

    @Test
    fun `同组两版本共父_选中其一各自下游互不干扰`() {
        // 两个版本共父 u（byGroup 与 byParent 正交），选中带下游的 v0 ⇒ 其下游必须被拼上
        val rows = listOf(
            testMsg("u", createdAt = 1),
            testMsg("a", group = "a", version = 0, selected = true, parent = "u", createdAt = 2),
            testMsg("a_r1", group = "a", version = 1, selected = false, parent = "u", createdAt = 3),
            testMsg("u2", parent = "a", createdAt = 4),
        )
        assertEquals(listOf("u", "a", "u2"), ids(rows))
    }

    @Test
    fun `组内两条isSelected_取行序首条`() {
        // 脏数据：同组两条都置位。代表解析取 rows 顺序首条
        val rows = listOf(
            testMsg("u", group = "u", version = 0, selected = true, createdAt = 1),
            testMsg("u2", group = "u", version = 1, selected = true, createdAt = 2),
            testMsg("a1", parent = "u", createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }

    @Test
    fun `无选中且版本下标平局_取行序首条`() {
        // 代表解析第二级回退：下标平局时必须取首个
        val rows = listOf(
            testMsg("u", group = "u", version = 0, selected = false, createdAt = 1),
            testMsg("u2", group = "u", version = 0, selected = false, createdAt = 2),
            testMsg("a1", parent = "u", createdAt = 3),
        )
        assertEquals(listOf("u", "a1"), ids(rows))
    }

    @Test
    fun `孤儿父回退_父不在表中的行当根`() {
        // 根检测第二级：全表无 parentId==null ⇒ 取「父不在本表」的那条当根
        val rows = listOf(
            testMsg("x", parent = "ghost", createdAt = 1),
            testMsg("y", parent = "x", createdAt = 2),
        )
        assertEquals(listOf("x", "y"), ids(rows))
    }

    @Test
    fun `无根无孤儿_第三级兜底返回全部行按时间序`() {
        // 根检测第三级：纯环 ⇒ 返回全部行按 createdAt 升序（坏数据也不吞消息的兜底）
        val rows = listOf(
            testMsg("a", parent = "b", createdAt = 5),
            testMsg("b", parent = "a", createdAt = 1),
        )
        assertEquals(listOf("b", "a"), ids(rows))
        assertEquals(rows.size, ids(rows).size)
    }

    @Test
    fun `环状坏数据_出口去重前有重复行`() {
        // 坏数据成环：visited 只记 current.id ⇒ 重复行确实会产出，靠出口 distinctBy 兜住
        val rows = listOf(
            testMsg("r", createdAt = 1),
            testMsg("c1", parent = "r", createdAt = 2),
            testMsg("r_x", parent = "c1", group = "r", version = 1, selected = false, createdAt = 3),
        )
        assertEquals(listOf("r", "c1", "r"), ids(rows))
    }

    @Test
    fun `环状坏数据_出口去重后时间线唯一`() {
        // 与上例同一份坏数据：出口 distinctBy 抹平重复 id（重复 id 会让 LazyColumn key 冲突崩溃）
        val rows = listOf(
            testMsg("r", createdAt = 1),
            testMsg("c1", parent = "r", createdAt = 2),
            testMsg("r_x", parent = "c1", group = "r", version = 1, selected = false, createdAt = 3),
        )
        val deduped = flattenTimeline(rows).distinctBy { it.id }
        assertEquals(listOf("r", "c1"), deduped.map { it.id })
        assertEquals(deduped.size, deduped.map { it.id }.toSet().size)
    }

    @Test
    fun `版本图_每个id映射全组且按下标升序`() {
        // 键是组内每个 id（消费方会拿任意版本 id 查）
        val rows = listOf(
            testMsg("a", group = "g", version = 2, createdAt = 1),
            testMsg("b", group = "g", version = 0, createdAt = 2),
            testMsg("c", group = "g", version = 1, createdAt = 3),
            testMsg("z", createdAt = 4),
        )
        val expected = listOf("b", "c", "a")
        assertEquals(
            mapOf("b" to expected, "c" to expected, "a" to expected, "z" to listOf("z")),
            buildVersions(rows),
        )
    }

    @Test
    fun `版本图_下标平局保持行序`() {
        // sortedBy 是稳定排序 ⇒ versionIndex 平局时保持 rows 顺序
        val rows = listOf(
            testMsg("p", group = "g", version = 0, createdAt = 1),
            testMsg("q", group = "g", version = 0, createdAt = 2),
        )
        val expected = listOf("p", "q")
        assertEquals(mapOf("p" to expected, "q" to expected), buildVersions(rows))
    }

    @Test
    fun `版本图_空表返回空图`() {
        assertTrue(buildVersions(emptyList()).isEmpty())
    }
}