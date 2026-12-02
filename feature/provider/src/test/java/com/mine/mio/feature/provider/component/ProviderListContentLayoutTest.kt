package com.mine.mio.feature.provider.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.feature.provider.ProviderScreen
import com.mine.mio.feature.provider.ProviderUiState
import com.mine.mio.feature.provider.ProviderViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertTrue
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
            MioTheme {
                ProviderListContent(
                    uiState = ProviderUiState(providers = providers),
                    onProviderClick = {},
                    onMove = { _, _ -> },
                    onDragFinished = {},
                    onDeleteRequest = {},
                    onDeleteConfirm = {},
                    onDismissDelete = {},
                    onTemplatePick = {},
                    onDismissTemplate = {},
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

    // 模拟远端延迟：首包未到前首帧必显骨架且不闪「暂无」，回包后无闪切换真实卡片。
    @Test
    fun `远端延迟未回包时首帧显示骨架占位绝不闪暂无`() {
        val gate = CompletableDeferred<List<Provider>>()
        val delayedRepo = object : ProviderRepository {
            override val providers: Flow<List<Provider>> = flow { emit(gate.await()) }
            override suspend fun getById(id: String): Provider? = null
            override suspend fun upsert(provider: Provider) = Unit
            override suspend fun delete(id: String) = Unit
            override suspend fun reorder(orderedIds: List<String>) = Unit
        }
        val vm = ProviderViewModel(delayedRepo)
        compose.setContent {
            MioTheme {
                ProviderScreen(viewModel = vm)
            }
        }
        compose.waitForIdle()

        // 1. 网络在途：静默窗内不闪「暂无」也不闪 1 帧骨架；超过静默窗后显骨架占位
        assertTrue(
            "Loading state must never flash empty hint",
            compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty(),
        )
        compose.mainClock.advanceTimeBy(com.mine.mio.core.designsystem.component.DEFAULT_LOADING_GRACE_MILLIS + 50L)
        compose.waitForIdle()
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()
        assertTrue(
            "Loading state must never flash empty hint",
            compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty(),
        )

        // 2. 延迟回包到达：切出真实提供商卡片、骨架退场
        gate.complete(listOf(Provider(id = "p-cloud", name = "Cloud OpenAI", type = ProviderType.OpenAI)))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Cloud OpenAI").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
    }
}
