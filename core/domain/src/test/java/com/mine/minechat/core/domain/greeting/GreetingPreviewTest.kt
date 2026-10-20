package com.mine.minechat.core.domain.greeting

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [GreetingPreview] 值对象契约：版本切换边界钳制 / 编辑只动当前位 / 空实例原样。 */
class GreetingPreviewTest {

    @Test
    fun `切换钳在版本边界内`() {
        val p = GreetingPreview(texts = listOf("主", "备一", "备二"), selectedIndex = 0)
        assertEquals(0, p.swiped(-5).selectedIndex, "越下界钳回 0")
        assertEquals(2, p.swiped(5).selectedIndex, "越上界钳到末位")
        assertEquals(1, p.swiped(1).selectedIndex)
        assertEquals(0, p.swiped(1).swiped(-1).selectedIndex, "往返回到原位")
    }

    @Test
    fun `编辑只改当前位其余版本不动`() {
        val p = GreetingPreview(texts = listOf("主", "备一", "备二"), selectedIndex = 1)
        val edited = p.edited("改过的备用")
        assertEquals("改过的备用", edited.texts[1])
        assertEquals("主", edited.texts[0])
        assertEquals("备二", edited.texts[2])
        assertEquals(1, edited.selectedIndex, "编辑不动版本位")
        assertEquals("改过的备用", edited.current)
    }

    @Test
    fun `空实例切换编辑原样`() {
        val empty = GreetingPreview()
        assertTrue(empty.isEmpty)
        assertEquals("", empty.current)
        assertEquals(empty, empty.swiped(3), "空实例切换返回等值实例")
        assertEquals(empty, empty.edited("任意"), "空实例编辑返回等值实例")
    }

    @Test
    fun `current 读当前位并防御越界`() {
        val p = GreetingPreview(texts = listOf("a", "b"), selectedIndex = 1)
        assertEquals("b", p.current)
        assertFalse(p.isEmpty)
        // 手工构造的越界下标防御性回落空串（落库方另有钳界，这里只保不炸）
        assertEquals("", GreetingPreview(texts = listOf("a"), selectedIndex = 7).current)
    }
}
