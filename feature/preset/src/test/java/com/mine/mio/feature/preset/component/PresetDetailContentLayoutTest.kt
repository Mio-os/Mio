package com.mine.mio.feature.preset.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.feature.preset.PresetDetailUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 预设详情页 Compose 布局与添加条目防闪跳回归（Robolectric/JVM）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class PresetDetailContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(selectedTab: Int, uiState: PresetDetailUiState = PresetDetailUiState()) {
        compose.setContent {
            MioTheme {
                PresetDetailContent(
                    uiState = uiState,
                    selectedTab = selectedTab,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onEntryClick = {},
                    onNavigateToRegexList = {},
                    onCreateEntry = {},
                    onToggleEntry = { _, _ -> },
                    onMountEntry = {},
                    onUnmountEntry = {},
                    onDeleteEntry = {},
                    onMoveEntry = { _, _ -> },
                )
            }
        }
        compose.waitForIdle()
    }

    // 条目页签（空条目）：空态提示 + 惰性列
    @Test
    fun `预设详情页条目页签空态能完成布局`() {
        content(selectedTab = 0)
    }

    // 参数页签：同类长表单（两分组卡）
    @Test
    fun `预设详情页参数页签能完成布局`() {
        content(selectedTab = 1)
    }

    // 配置页签：名称输入 + 正则入口卡 + 开关
    @Test
    fun `预设详情页配置页签能完成布局`() {
        content(selectedTab = 2)
    }

    // 添加条目（短列表）：新卡已在可视区内时列表保持静止，不发生强拉顶边导致的整表闪跳
    @Test
    fun `点击添加条目在可视区内直接落位且不引发列表跳动`() {
        var state by mutableStateOf(
            PresetDetailUiState(
                presetId = "p1",
                name = "测试预设",
                entries = listOf(
                    PresetEntry(entryIndex = 0, identifier = "main", name = "主提示词", systemPrompt = true, mounted = true),
                    PresetEntry(entryIndex = 1, identifier = "e1", name = "已有条目", mounted = true),
                ),
                loaded = true,
            ),
        )
        compose.setContent {
            MioTheme {
                PresetDetailContent(
                    uiState = state,
                    selectedTab = 0,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onEntryClick = {},
                    onNavigateToRegexList = {},
                    onCreateEntry = {
                        val next = PresetEntry(
                            entryIndex = state.entries.size,
                            identifier = "new-${state.entries.size}",
                            name = "新建条目",
                            enabled = false,
                            mounted = true,
                        )
                        state = state.copy(entries = state.entries + next)
                    },
                    onToggleEntry = { _, _ -> },
                    onMountEntry = {},
                    onUnmountEntry = {},
                    onDeleteEntry = {},
                    onMoveEntry = { _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        val beforeTop = compose.onNodeWithText("主提示词").getUnclippedBoundsInRoot().top

        compose.onNodeWithContentDescription("添加条目").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("新建条目").assertIsDisplayed()
        val afterTop = compose.onNodeWithText("主提示词").getUnclippedBoundsInRoot().top
        assertEquals("新条目已在可视区内时首项位置不应跳动", beforeTop.value, afterTop.value, 1.0f)
    }

    // 添加条目（长列表离屏）：等待重组完成后温和滚入视野底部，不越界崩溃也不强顶到顶边
    @Test
    fun `长列表点击添加条目温和滚入视野且不强顶到顶边`() {
        val initial = (0 until 15).map { i ->
            PresetEntry(entryIndex = i, identifier = "e$i", name = "条目 $i", mounted = true)
        }
        var state by mutableStateOf(
            PresetDetailUiState(presetId = "p1", name = "长预设", entries = initial, loaded = true),
        )
        compose.setContent {
            MioTheme {
                PresetDetailContent(
                    uiState = state,
                    selectedTab = 0,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onEntryClick = {},
                    onNavigateToRegexList = {},
                    onCreateEntry = {
                        val next = PresetEntry(
                            entryIndex = state.entries.size,
                            identifier = "new-${state.entries.size}",
                            name = "新建条目",
                            enabled = false,
                            mounted = true,
                        )
                        state = state.copy(entries = state.entries + next)
                    },
                    onToggleEntry = { _, _ -> },
                    onMountEntry = {},
                    onUnmountEntry = {},
                    onDeleteEntry = {},
                    onMoveEntry = { _, _ -> },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("添加条目").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("新建条目").assertIsDisplayed()
        val newTop = compose.onNodeWithText("新建条目").getUnclippedBoundsInRoot().top
        assertTrue("长列表新建条目应落位在视野下半区而非被强行顶到最顶边（top=$newTop）", newTop.value > 400f)
    }
}
