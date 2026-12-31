package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// 换行账本·真渲染器验收：把 MarkdownText 放进真 Compose 布局，量各段节点的行盒倍数与相邻段顶差。
// 判定口径：节点高度 ÷ 单行节点高度，倍数断言容差 ±0.4 行。
@RunWith(AndroidJUnit4::class)
class MarkdownGapLedgerRenderTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun ensureStyleBootstrap() {
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
        )
    }

    private fun heightOf(fragment: String): Int =
        compose.onNodeWithText(fragment, substring = true).fetchSemanticsNode().size.height

    private fun topOf(fragment: String): Int =
        compose.onNodeWithText(fragment, substring = true).fetchSemanticsNode().positionInRoot.y.toInt()

    @Test
    fun 病灶段_分隔线上下各一空行() {
        // story 住 game 内，--- 成 hr，源 \n\n ⇒ 每处恰 1 空行
        val content = "<game>\n鼻尖甚至能嗅到淡淡的烤鱼香与晒干的青草味。\n\n---\n\n" +
            "门后的景象骤然开阔。\n\n放眼望去，层叠的白色云海。\n</game>"
        compose.setContent { MioTheme { MarkdownText(content = content, htmlEnabled = true) } }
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
        compose.setContent { MioTheme { MarkdownText(content = content, htmlEnabled = true) } }
        compose.waitForIdle()
        val line = heightOf("第二段。").toFloat()
        assertEquals("ST 域 4 个 \\n 应逐字保留 3 空行", 4.0, (heightOf("第一段。") / line).toDouble(), 0.5)
    }

    @Test
    fun markdown单空行_两段恰一空行() {
        val content = "第一段。\n\n第二段。"
        compose.setContent { MioTheme { MarkdownText(content = content, htmlEnabled = true) } }
        compose.waitForIdle()
        val line = heightOf("第二段。").toFloat()
        assertEquals("markdown 单空行应恰 1 空行", 2.0, (heightOf("第一段。") / line).toDouble(), 0.4)
    }
}
