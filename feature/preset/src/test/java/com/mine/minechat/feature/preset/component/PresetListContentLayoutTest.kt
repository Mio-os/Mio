package com.mine.minechat.feature.preset.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.preset.PresetListItem
import com.mine.minechat.feature.preset.PresetUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 预设列表页 Compose 布局冒烟（Robolectric/JVM）：setContent + waitForIdle，抓布局期约束违反
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PresetListContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(presets: List<PresetListItem>, embedded: Boolean = false) {
        compose.setContent {
            MineChatTheme {
                PresetListContent(
                    uiState = PresetUiState(presets = presets),
                    onBack = {},
                    onPresetClick = {},
                    onCreateClick = {},
                    onCopy = {},
                    onExport = {},
                    onDelete = {},
                    embedded = embedded,
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态：关骨架滚，EmptyStateHint.fillMaxSize 有界
    @Test
    fun `预设列表页空态能完成布局`() {
        content(emptyList())
    }

    // 有数据：卡片列交由骨架滚动
    @Test
    fun `预设列表页有数据能完成布局`() {
        content(listOf(PresetListItem("p1", "默认预设")))
    }

    // 嵌入页签形态（不套骨架，列表体自建滚动；weight 有界高度由聚合页提供）
    @Test
    fun `预设列表页嵌入形态能完成布局`() {
        content(emptyList(), embedded = true)
    }

    // 嵌入页签有数据：滚动容器 + 页签条避让的布局冒烟
    @Test
    fun `预设列表页嵌入形态有数据能完成布局`() {
        content(listOf(PresetListItem("p1", "默认预设")), embedded = true)
    }
}