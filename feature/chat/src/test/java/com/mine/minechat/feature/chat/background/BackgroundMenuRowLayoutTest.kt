package com.mine.minechat.feature.chat.background

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 后台中心菜单行冒烟（Robolectric / JVM）：标题 + 运行状态双列渲染、整行可点。
// 说明：后台中心入口本体依赖 Koin 注入的 ViewModel，不做 JVM 单测（由真机验收覆盖）；
// 这里钉的是菜单行原语——三行菜单共用它，标题/状态掉一个就是功能可见性故障。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackgroundMenuRowLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `分区行渲染标题与状态并响应点击`() {
        var clicked = false
        compose.setContent {
            MineChatTheme {
                MenuRow(
                    title = "子代理",
                    status = "运行中 2",
                    onClick = { clicked = true },
                )
            }
        }
        compose.onNodeWithText("子代理").assertExists()
        compose.onNodeWithText("运行中 2").assertExists()
        compose.onNodeWithText("子代理").performClick()
        assertTrue("菜单行未响应点击", clicked)
    }
}