package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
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
            MioTheme {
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
            MioTheme {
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

    @Test
    fun `禁用 intrinsicWidth 且开启尺寸动画时可在同一浮层内切到含 LazyColumn 的宽面板`() {
        var page by mutableStateOf("main")

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalNavForeground provides true) {
                    MorphOverlayHost(Modifier.fillMaxSize()) {
                        MorphPopup(
                            expanded = true,
                            onDismiss = {},
                            maxWidth = 344.dp,
                            intrinsicWidth = false,
                            animateSizeChanges = true,
                            anchor = { Box(Modifier.size(40.dp)) },
                        ) {
                            if (page == "main") {
                                Box(Modifier.width(220.dp)) { Text("工作目录") }
                            } else {
                                LazyColumn(Modifier.width(328.dp).height(180.dp)) {
                                    items(listOf("demo-app", "notes")) { name -> Text(name) }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("工作目录").fetchSemanticsNodes().isNotEmpty())

        compose.runOnIdle { page = "directory" }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("demo-app").fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText("notes").fetchSemanticsNodes().isNotEmpty())
    }
}
