package com.mine.mio.feature.chat.background

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 后台中心菜单行冒烟（Robolectric / JVM）：
// ① 行首图标 + 标题渲染、整行可点；
// ② 状态贴右：各行的状态文案**右边缘对齐成一条**（宽度动态撑开时靠 IntrinsicSize.Max 取最宽行 + fillMaxWidth 实现）。
// 说明：入口本体依赖 Koin 注入的 ViewModel，不做 JVM 单测（由真机验收覆盖）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackgroundMenuRowLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `分区行渲染图标标题状态并响应点击`() {
        var clicked = false
        compose.setContent {
            MioTheme {
                val iconPack = LocalMioIconPack.current
                Column(Modifier.width(IntrinsicSize.Max)) {
                    MenuRow(
                        icon = iconPack.resolve(MioIconKey.AiAgent),
                        title = "子代理",
                        status = "暂无",
                        onClick = { clicked = true },
                    )
                    MenuRow(
                        icon = iconPack.resolve(MioIconKey.ChatTask),
                        title = "后台任务",
                        status = "运行中 1/3",
                        onClick = {},
                    )
                }
            }
        }
        compose.onNodeWithText("子代理").assertExists()
        compose.onNodeWithText("运行中 1/3").assertExists()
        compose.onNodeWithText("子代理").performClick()
        assertTrue("菜单行未响应点击", clicked)
    }

    @Test
    fun `状态为空时不渲染状态列`() {
        compose.setContent {
            MioTheme {
                val iconPack = LocalMioIconPack.current
                Column(Modifier.width(IntrinsicSize.Max)) {
                    MenuRow(icon = iconPack.resolve(MioIconKey.ChatTask), title = "后台任务", status = "", onClick = {})
                }
            }
        }
        compose.onNodeWithText("后台任务").assertExists()
        assertEquals(0, compose.onAllNodesWithText("暂无", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `不同长度的状态文案右边缘对齐成一条`() {
        compose.setContent {
            MioTheme {
                val iconPack = LocalMioIconPack.current
                Column(Modifier.width(IntrinsicSize.Max)) {
                    MenuRow(icon = iconPack.resolve(MioIconKey.AiAgent), title = "子代理", status = "暂无", onClick = {})
                    MenuRow(icon = iconPack.resolve(MioIconKey.ChatTask), title = "后台任务", status = "运行中 1/3", onClick = {})
                }
            }
        }
        // 未合并语义树 = 拿到 Text 自身边界（合并后会退化成整行边界，测不出对齐）
        fun statusRight(text: String): Float =
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .first()
                .boundsInRoot
                .right

        val shortRight = statusRight("暂无")
        val longRight = statusRight("运行中 1/3")
        assertEquals("状态列没对齐：暂无=$shortRight, 运行中 1-3=$longRight", shortRight, longRight, 0.5f)
    }
}