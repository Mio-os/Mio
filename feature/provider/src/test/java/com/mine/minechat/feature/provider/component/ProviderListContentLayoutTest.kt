package com.mine.minechat.feature.provider.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.feature.provider.ProviderUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 提供商列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观 —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 [ProviderListContent]：`SettingsPage` 骨架 + `contentScrollable = false`
 * （内容区高度有界，列表自持拖拽 `LazyColumn`）。这条**恒定关骨架纵滚**的路径正是
 * 2026-10-30 那类「双层竖向滚动 / 无限高度测量」的反例样板，空列表与有数据各钉一条。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProviderListContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(providers: List<Provider>) {
        compose.setContent {
            MineChatTheme {
                ProviderListContent(
                    uiState = ProviderUiState(providers = providers),
                    onBack = {},
                    onProviderClick = {},
                    onMove = { _, _ -> },
                    onDragFinished = {},
                    onDeleteRequest = {},
                    onDeleteConfirm = {},
                    onDismissDelete = {},
                    onAddClick = {},
                    onFormatPick = {},
                    onDismissFormat = {},
                    onDismissCreate = {},
                    onCreateNameChange = {},
                    onCreateConfirm = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空列表：`LazyColumn` 没有条目（本页无独立空态插画分支），骨架仍要完成一次测量。 */
    @Test
    fun `提供商列表页空态能完成布局`() {
        content(emptyList())
    }

    /** 有数据：可拖拽排序的 `EntityCard` 列表（每项包一层 `ReorderableItem`）。 */
    @Test
    fun `提供商列表页有数据能完成布局`() {
        content(listOf(Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI)))
    }
}