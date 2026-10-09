package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 换行账本·**真渲染器**验收（台账 #33 问题三·二轮，2026-10-10）：JVM 测试数空行用的是
 * 「渲染等价流」模型——甲一轮正是**模型与真渲染器分叉**（br 独立成块：模型 1 行、
 * `Paragraph("\n")` 实占 2 个行盒）才漏检。本测试把 [MarkdownText] 放进真 Compose 布局，
 * 直接量各段节点的**行盒倍数**与相邻段顶差——链路 = 线上路径
 * （parseToArtifactCached → HtmlDisplaySanitizer → redistributeBreaks 吸附式重分配）。
 *
 * 判定口径：节点高度 ÷ 单行节点高度。2 行 = 文本 + 1 空行（源 `\n\n`）；块间顶差 ≈ 前块自身高度
 * （Column 零间距、hr 已无 padding——空行全由源换行符供给）。倍数断言容差 ±0.4 行：
 * 1 行 / 3 行都会出界，判定无歧义。
 */
@RunWith(AndroidJUnit4::class)
class MarkdownGapLedgerRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private fun heightOf(fragment: String): Int =
        compose.onNodeWithText(fragment, substring = true).fetchSemanticsNode().size.height

    private fun topOf(fragment: String): Int =
        compose.onNodeWithText(fragment, substring = true).fetchSemanticsNode().positionInRoot.y.toInt()

    @Test
    fun 病灶段_分隔线上下各一空行() {
        // 真机素材「门后」段原文形态：story 住 game 内，--- 成 hr，源 \n\n ⇒ 每处恰 1 空行
        val content = "<game>\n鼻尖甚至能嗅到淡淡的烤鱼香与晒干的青草味。\n\n---\n\n" +
            "门后的景象骤然开阔。\n\n放眼望去，层叠的白色云海。\n</game>"
        compose.setContent { MineChatTheme { MarkdownText(content = content, htmlEnabled = true) } }
        compose.waitForIdle()
        val line = heightOf("放眼望去").toFloat()
        assertEquals("青草味段应 = 文本 + 1 空行（源 \\n\\n）", 2.0, (heightOf("青草味") / line).toDouble(), 0.4)
        // 门后段两头各寄生 1 个 br：`\\n门后…\\n` = 3 行盒 = 块后 1 空 + 文本 + 块前 1 空
        assertEquals("门后段应 = 1 空行 + 文本 + 1 空行", 3.0, (heightOf("门后的景象") / line).toDouble(), 0.4)
        // 块间零间距：门后(3 行) 之下紧跟放眼(1 行)，顶差 ≈ 门后自身高
        assertEquals(
            "门后 → 放眼之间多出了块级空隙",
            heightOf("门后的景象").toDouble(),
            (topOf("放眼望去") - topOf("门后的景象")).toDouble(),
            line * 0.5,
        )
    }

    @Test
    fun ST域多空行逐字_源四换行三空行() {
        val content = "<game>\n第一段。\n\n\n\n第二段。\n</game>"
        compose.setContent { MineChatTheme { MarkdownText(content = content, htmlEnabled = true) } }
        compose.waitForIdle()
        val line = heightOf("第二段。").toFloat()
        assertEquals("ST 域 4 个 \\n 应逐字保留 3 空行", 4.0, (heightOf("第一段。") / line).toDouble(), 0.5)
    }

    @Test
    fun markdown单空行_两段恰一空行() {
        val content = "第一段。\n\n第二段。"
        compose.setContent { MineChatTheme { MarkdownText(content = content, htmlEnabled = true) } }
        compose.waitForIdle()
        val line = heightOf("第二段。").toFloat()
        assertEquals("markdown 单空行应恰 1 空行", 2.0, (heightOf("第一段。") / line).toDouble(), 0.4)
    }
}
