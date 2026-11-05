package com.mine.minechat.feature.preset.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.preset.PresetDetailUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 预设详情页 Compose 布局冒烟（Robolectric/JVM）：逐页签 setContent + waitForIdle，抓布局期约束违反
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PresetDetailContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(selectedTab: Int, uiState: PresetDetailUiState = PresetDetailUiState()) {
        compose.setContent {
            MineChatTheme {
                PresetDetailContent(
                    uiState = uiState,
                    selectedTab = selectedTab,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onParamsChange = {},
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

    // 模板页签：fillMaxSize + verticalScroll 的长表单
    @Test
    fun `预设详情页模板页签能完成布局`() {
        content(selectedTab = 1)
    }

    // 参数页签：同类长表单（两分组卡）
    @Test
    fun `预设详情页参数页签能完成布局`() {
        content(selectedTab = 2)
    }

    // 配置页签：名称输入 + 正则入口卡 + 开关
    @Test
    fun `预设详情页配置页签能完成布局`() {
        content(selectedTab = 3)
    }
}