package com.mine.minechat.feature.regex

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.RegexGroup
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 正则组列表页 Compose 布局冒烟（Robolectric）：只挂载抓约束违反，不点不测外观
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RegexGroupScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(groups: List<RegexGroup>, embedded: Boolean = false) {
        compose.setContent {
            MineChatTheme {
                RegexGroupScreenContent(
                    uiState = RegexGroupUiState(groups = groups),
                    onBack = {},
                    onCreateClick = {},
                    onGroupClick = {},
                    onExport = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    embedded = embedded,
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态
    @Test
    fun `正则组列表页空态能完成布局`() {
        content(emptyList())
    }

    // 有数据
    @Test
    fun `正则组列表页有数据能完成布局`() {
        content(listOf(RegexGroup(id = "g1", name = "去思维链套装", scriptCount = 2)))
    }

    // 嵌入页签形态（不套骨架，列表体自建滚动；weight 有界高度由聚合页提供）
    @Test
    fun `正则组列表页嵌入形态能完成布局`() {
        content(emptyList(), embedded = true)
    }

    // 嵌入页签有数据：滚动容器 + 页签条避让的布局冒烟
    @Test
    fun `正则组列表页嵌入形态有数据能完成布局`() {
        content(listOf(RegexGroup(id = "g1", name = "去思维链套装", scriptCount = 2)), embedded = true)
    }
}