package com.mine.minechat.core.mobile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// MobileUiTree 序列化/裁剪单测（纯 JVM；D9 口径）。
class MobileUiTreeTest {

    // 精简模式：不可交互且无文本的节点被跳过，其可交互后代上提保留
    @Test
    fun `精简模式跳过空节点只留可交互或带文本节点`() {
        val tree = MobileNode(children = listOf(
            MobileNode(),
            MobileNode(text = "登录", clickable = true),
        ))
        val xml = MobileUiTree.serialize(tree)
        assertTrue(xml.contains("""text="登录"""))
        assertEquals(1, Regex("<node").findAll(xml).count(), "空根节点与空子节点都应被跳过")
    }

    // full 模式：全部保留
    @Test
    fun `full模式保留全部节点`() {
        val tree = MobileNode(children = listOf(
            MobileNode(),
            MobileNode(text = "登录", clickable = true),
        ))
        val xml = MobileUiTree.serialize(tree, MobileTreeOptions(full = true))
        assertEquals(3, Regex("<node").findAll(xml).count(), "根 + 两子全保留")
    }

    // 深度帽：超深的可交互节点被截断并附标记
    @Test
    fun `深度帽截断附标记`() {
        val deep = generateSequence(MobileNode(text = "底层", clickable = true)) { prev ->
            MobileNode(children = listOf(prev), scrollable = true)
        }.take(5).last()
        val xml = MobileUiTree.serialize(
            MobileNode(children = listOf(deep)),
            MobileTreeOptions(maxDepth = 2),
        )
        assertFalse(xml.contains("text=\"底层\""), "超深节点不应出现")
        assertTrue(xml.contains("已截断"), "必须附截断标记")
    }

    // 单节点文本帽
    @Test
    fun `单节点文本超长截断`() {
        val xml = MobileUiTree.serialize(
            MobileNode(text = "a".repeat(100)),
            MobileTreeOptions(maxTextLength = 5),
        )
        assertTrue(xml.contains("""text="aaaaa…""""))
    }

    // 总产出帽：超预算截断并附标记
    @Test
    fun `输出超预算截断附标记`() {
        val tree = MobileNode(
            children = (1..50).map { MobileNode(text = "条目$it", clickable = true) },
        )
        val xml = MobileUiTree.serialize(tree, MobileTreeOptions(maxOutputChars = 300))
        assertTrue(xml.contains("超过输出预算"), "必须附预算截断标记")
        assertTrue(xml.length < 2000, "产物应明显小于全量")
    }

    // XML 转义
    @Test
    fun `特殊字符被转义`() {
        val xml = MobileUiTree.serialize(MobileNode(text = "a<b>&\"c\""))
        assertTrue(xml.contains("a&lt;b&gt;&amp;&quot;c&quot;"))
    }

    // bounds 格式与交互标志
    @Test
    fun `bounds与交互标志格式`() {
        val xml = MobileUiTree.serialize(
            MobileNode(text = "按钮", clickable = true, scrollable = true, bounds = listOf(10, 20, 110, 120)),
        )
        assertTrue(xml.contains("""bounds="[10,20][110,120]"""))
        assertTrue(xml.contains("""click="1""""))
        assertTrue(xml.contains("""scroll="1""""))
        assertFalse(xml.contains("""longclick="""))
    }
}
