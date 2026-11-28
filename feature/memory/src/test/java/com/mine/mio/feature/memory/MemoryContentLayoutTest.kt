package com.mine.mio.feature.memory

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalPageLayoutMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.PageLayoutMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 记忆页 Compose 布局与滚动回归（Robolectric / JVM）：
// 覆盖空态/有数据布局测量，以及进阶悬浮顶栏下空态与少条目列表全屏区域推收大标题。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MemoryContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(
        shown: Map<MemoryCategory, List<MemoryFile>>,
        layoutMode: PageLayoutMode = PageLayoutMode.Simple,
    ) {
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalPageLayoutMode provides layoutMode) {
                    AssistantMemoryContent(
                        title = "角色记忆",
                        shown = shown,
                        tab = 0,
                        onTabSelect = {},
                        onBack = {},
                        onFileClick = { },
                        onAddFile = {},
                        onMove = { _, _ -> },
                        onDragFinished = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    // 空态：两栏都空
    @Test
    fun `记忆页空态能完成布局`() {
        content(emptyMap())
    }

    // 有数据：卡片列表（自带滚动）
    @Test
    fun `记忆页有数据能完成布局`() {
        content(
            mapOf(
                MemoryCategory.PROFILE to listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "memory",
                        content = "内容",
                        updatedAt = 0L,
                    ),
                ),
            ),
        )
    }

    // 进阶模式空态：走 EmptyStateHint 定高嵌套滚动，上滑推收大标题、下拉还原
    @Test
    fun `进阶模式记忆页空态可上滑推收大标题并下拉还原`() {
        content(emptyMap(), layoutMode = PageLayoutMode.Advanced)
        val initialTitleTop = compose.onAllNodesWithText("角色记忆")[0].getUnclippedBoundsInRoot().top
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        val collapsedTitleTop = compose.onAllNodesWithText("角色记忆")[0].getUnclippedBoundsInRoot().top
        assertTrue(
            "空态上滑后标题应切换至顶栏胶囊（initial=$initialTitleTop, collapsed=$collapsedTitleTop）",
            collapsedTitleTop < initialTitleTop - 20.dp,
        )

        compose.onRoot().performTouchInput { swipeDown() }
        compose.waitForIdle()
        val restoredTitleTop = compose.onAllNodesWithText("角色记忆")[0].getUnclippedBoundsInRoot().top
        assertTrue(
            "空态下拉后大标题应恢复展开（collapsed=$collapsedTitleTop, restored=$restoredTitleTop）",
            restoredTitleTop > collapsedTitleTop + 20.dp,
        )
    }

    // 进阶模式少条目非空态：LazyColumn 撑满整页，在卡片下方空白区滑动同样可推收大标题
    @Test
    fun `进阶模式记忆页少条目在底部空白区也可滑动推收大标题`() {
        content(
            shown = mapOf(
                MemoryCategory.PROFILE to listOf(
                    MemoryFile(
                        category = MemoryCategory.PROFILE,
                        name = "饮食偏好",
                        content = "不吃香菜",
                        updatedAt = 0L,
                    ),
                ),
            ),
            layoutMode = PageLayoutMode.Advanced,
        )
        val initialCardTop = compose.onNodeWithText("饮食偏好").getUnclippedBoundsInRoot().top
        // 在页面下半区空白处（远低于单张卡片）发起上滑，验证 LazyColumn 已 fillMaxSize 无死区
        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, height * 0.78f),
                end = Offset(centerX, height * 0.35f),
            )
        }
        compose.waitForIdle()
        val collapsedCardTop = compose.onNodeWithText("饮食偏好").getUnclippedBoundsInRoot().top
        assertTrue(
            "少条目在空白区上滑后卡片应随大标题收起上移（initial=$initialCardTop, collapsed=$collapsedCardTop）",
            collapsedCardTop < initialCardTop - 20.dp,
        )

        compose.onRoot().performTouchInput {
            swipe(
                start = Offset(centerX, height * 0.45f),
                end = Offset(centerX, height * 0.82f),
            )
        }
        compose.waitForIdle()
        val restoredCardTop = compose.onNodeWithText("饮食偏好").getUnclippedBoundsInRoot().top
        assertTrue(
            "少条目下拉后卡片应随大标题展开回落（collapsed=$collapsedCardTop, restored=$restoredCardTop）",
            restoredCardTop > collapsedCardTop + 20.dp,
        )
    }
}