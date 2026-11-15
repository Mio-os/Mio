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

// 提供商列表页 Compose 布局冒烟：只 setContent + waitForIdle，验证树能被测量。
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
                    onPresetPick = {},
                    onDismissFormat = {},
                    onDismissCreate = {},
                    onCreateNameChange = {},
                    onCreateConfirm = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空列表：骨架仍要完成一次测量。
    @Test
    fun `提供商列表页空态能完成布局`() {
        content(emptyList())
    }

    // 有数据：可拖拽排序的 EntityCard 列表。
    @Test
    fun `提供商列表页有数据能完成布局`() {
        content(listOf(Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI)))
    }
}