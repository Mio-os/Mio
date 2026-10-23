package com.mine.minechat.feature.netcapture.component

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [pageEnd] / [visibleEnd] 6 例（分页口径照抄消息分页：50 项 / 10 万渲染字符取先到、节点不拆页）：
 * 条数先到 / 字符预算先到 / 超预算节点自成一批 / 多页累加无重叠全覆盖 / 行内截断计入预算 /
 * 页数超总量不过界。
 */
class JsonPagingTest {

    private fun small(count: Int): List<Pair<String, JsonElement>> =
        (0 until count).map { "k$it" to JsonPrimitive(1) }

    private fun bigString(chars: Int): Pair<String, JsonElement> = "content" to JsonPrimitive("x".repeat(chars))

    @Test
    fun `条数先到_一页正好 50 项`() {
        val children = small(120)
        assertEquals(JsonPageMaxItems, pageEnd(children, 0))
        assertEquals(JsonPageMaxItems, visibleEnd(children, 1))
    }

    @Test
    fun `字符预算先到_一页装不满 50 项`() {
        // 长键撑满预算（值被行内截断到 200 字符，真实场景几乎不会触发预算 ⇒ 它是保险丝）
        val children = (0 until 40).map { "k".repeat(3_000) + it to JsonPrimitive(1) }
        val end = pageEnd(children, 0)
        assertTrue(end < JsonPageMaxItems, "预算应先到: $end")
        assertEquals(33, end)
        assertTrue(children.subList(0, end).sumOf { it.second.renderChars(it.first) } <= JsonPageCharBudget)
    }

    @Test
    fun `单节点超预算_自成一批不拆页`() {
        // 键不截断 ⇒ 用超长键造「单节点 > 10 万字符」：它必须独占一批，且后继不得挤进同一批
        val children = listOf("k".repeat(JsonPageCharBudget + 1) to JsonPrimitive(1)) + small(3)
        assertEquals(1, pageEnd(children, 0), "超预算节点单独成页，绝不与后继合并")
        assertEquals(1, visibleEnd(children, 1))
        assertEquals(4, visibleEnd(children, 2))
    }

    @Test
    fun `多页累加_无重叠且覆盖全部`() {
        val children = small(120)
        val end1 = visibleEnd(children, 1)
        val end2 = visibleEnd(children, 2)
        assertEquals(100, end2)
        assertTrue(end1 < end2)
        assertEquals(end1, pageEnd(children, end1) - JsonPageMaxItems, "第二批恰从第一批末位起（无重叠）")
    }

    @Test
    fun `行内截断计入预算_超长字符串不再按原长计价`() {
        // 91 条各 3 万字符的消息体：截断后每项只按 200 字符计 ⇒ 仍能一批装完 50 项
        val children = (0 until 91).map { bigString(30_000) }
        assertEquals(JsonPageMaxItems, pageEnd(children, 0))
        assertTrue(bigString(30_000).second.renderChars("content") < 300)
    }

    @Test
    fun `页数超总量_夹到末尾不越界`() {
        val children = small(7)
        assertEquals(7, visibleEnd(children, 9))
        assertEquals(7, pageEnd(children, 7))
    }
}
