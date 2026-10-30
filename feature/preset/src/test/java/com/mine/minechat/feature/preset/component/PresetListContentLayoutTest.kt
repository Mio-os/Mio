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

/**
 * 预设列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`，抓布局期约束违反。**不点、不测外观**。
 *
 * 页面主体 [PresetListContent]：`SettingsPage` 骨架 +
 * `contentScrollable = presets.isNotEmpty()`（空态关骨架滚，让 `EmptyStateHint.fillMaxSize` 有界）。
 */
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

    /** 空态：`contentScrollable = false` + `EmptyStateHint.fillMaxSize`（本页最高危的一条）。 */
    @Test
    fun `预设列表页空态能完成布局`() {
        content(emptyList())
    }

    /** 有数据：`contentScrollable = true`，卡片列交由骨架滚动。 */
    @Test
    fun `预设列表页有数据能完成布局`() {
        content(listOf(PresetListItem("p1", "默认预设")))
    }

    /** 嵌入页签形态（不套骨架，父级已自带滚动）：骨架路径之外的另一条布局路。 */
    @Test
    fun `预设列表页嵌入形态能完成布局`() {
        content(emptyList(), embedded = true)
    }
}