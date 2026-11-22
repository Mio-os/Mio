package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// MorphPopup 同窗浮层生命周期测试：进入后台（路由切换）时立刻从页面级 MorphOverlayHost 卸载，不留残影。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MorphPopupTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `离开前台时立刻卸载浮层且不再停留收缩`() {
        var foreground by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        var dismissCount = 0

        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    MorphOverlayHost(Modifier.fillMaxSize()) {
                        MorphPopup(
                            expanded = expanded,
                            onDismiss = {
                                dismissCount += 1
                                expanded = false
                            },
                            anchor = { Box(Modifier.size(40.dp)) },
                        ) {
                            Text("自动化")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(
            "前台展开时菜单项应已挂到 MorphOverlayHost",
            compose.onAllNodesWithText("自动化").fetchSemanticsNodes().isNotEmpty(),
        )

        // 模拟点击「自动化」：同帧关闭菜单并切离前台（push 新路由）
        compose.runOnIdle {
            expanded = false
            foreground = false
        }
        compose.waitForIdle()
        assertTrue(
            "切离前台后浮层应立刻卸载，不得残留",
            compose.onAllNodesWithText("自动化").fetchSemanticsNodes().isEmpty(),
        )
        assertEquals(0, dismissCount)
    }

    @Test
    fun `弹窗展开态下页面切离前台会自动回调 onDismiss 并卸载`() {
        var foreground by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        var dismissCount = 0

        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(LocalNavForeground provides foreground) {
                    MorphOverlayHost(Modifier.fillMaxSize()) {
                        MorphPopup(
                            expanded = expanded,
                            onDismiss = {
                                dismissCount += 1
                                expanded = false
                            },
                            anchor = { Box(Modifier.size(40.dp)) },
                        ) {
                            Text("后台任务")
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("后台任务").fetchSemanticsNodes().isNotEmpty())

        compose.runOnIdle { foreground = false }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("后台任务").fetchSemanticsNodes().isEmpty())
        assertEquals(1, dismissCount)
    }
}
