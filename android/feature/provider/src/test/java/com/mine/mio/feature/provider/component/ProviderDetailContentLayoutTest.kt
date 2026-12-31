package com.mine.mio.feature.provider.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.provider.FakeChatStreamRepository
import com.mine.mio.feature.provider.FakeModelRepository
import com.mine.mio.feature.provider.FakeProviderRepository
import com.mine.mio.feature.provider.FakeRemoteModelRepository
import com.mine.mio.feature.provider.ProviderDetailScreen
import com.mine.mio.feature.provider.ProviderDetailUiState
import com.mine.mio.feature.provider.ProviderDetailViewModel
import com.mine.mio.feature.provider.model
import com.mine.mio.feature.provider.storedProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 提供商详情页 Compose 布局与交互回归（Robolectric）：配置表单行内报错 / 模型挑选器失败重试 vs 暂无。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProviderDetailContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(
        uiState: ProviderDetailUiState = ProviderDetailUiState(),
        tab: Int = 0,
        showPicker: Boolean = false,
        onRetryFetchModels: () -> Unit = {},
    ) {
        compose.setContent {
            MioTheme {
                ProviderDetailContent(
                    uiState = uiState,
                    tab = tab,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onToggleThinkingPassback = {},
                    onToggleEnabled = {},
                    onDeleteModel = {},
                    onModelClick = {},
                    onAddModel = {},
                    onAddModelClick = {},
                    showPicker = showPicker,
                    onShowPickerChange = {},
                    onSave = {},
                    onTestConnection = {},
                    onOpenModelPicker = {},
                    onRetryFetchModels = onRetryFetchModels,
                )
            }
        }
        compose.waitForIdle()
    }

    // 配置页签：空状态 → 表单全默认分支。
    @Test
    fun `提供商详情配置页能完成布局`() {
        content(tab = 0)
    }

    // 模型页签空态：列表全空，角标不显示。
    @Test
    fun `提供商详情模型页空态能完成布局`() {
        content(tab = 1)
    }

    // 模型页签有数据：行卡列表 + 可用模型计数角标。
    @Test
    fun `提供商详情模型页有数据能完成布局`() {
        content(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "OpenAI",
                savedName = "OpenAI",
                models = listOf(
                    ModelInfo(id = "m1", wireId = "gpt-4o", name = "GPT-4o", providerId = "p1"),
                ),
                availableModels = listOf(
                    ModelInfo(id = "m2", wireId = "o1", name = "o1", providerId = "p1"),
                ),
            ),
            tab = 1,
        )
    }

    @Test
    fun `BUG-0005反例：ModelPickerSheet拉取失败显示错误文案与可点重试绝不显暂无且禁用全选`() {
        var retryClicks = 0
        val errorMsg = "获取模型失败：服务端错误（500）：服务暂时不可用，请稍后重试"
        compose.setContent {
            MioTheme {
                ModelPickerSheet(
                    available = emptyList(),
                    selectedIds = emptySet(),
                    onToggle = { _, _ -> },
                    onDismiss = {},
                    loading = false,
                    error = errorMsg,
                    onRetry = { retryClicks++ },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(errorMsg).assertIsDisplayed()
        compose.onNodeWithText("重试").assertIsDisplayed()
        compose.onNodeWithText("全选").assertIsNotEnabled()
        assertTrue(
            "Error state must never display empty state 「暂无」",
            compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty(),
        )

        // 即便输入了搜索词，失败态仍须优先展示错误与重试，不能被过滤空列表覆写成「暂无」
        compose.onNodeWithText("搜索模型").performTextInput("gpt")
        compose.waitForIdle()
        compose.onNodeWithText(errorMsg).assertIsDisplayed()
        assertTrue(
            "Non-empty query during error must still never display 「暂无」",
            compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty(),
        )

        compose.onNodeWithText("重试").performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun `BUG-0005正例：ModelPickerSheet在HTTP200空列表显示暂无且无重试按钮，有列表启用全选`() {
        compose.setContent {
            MioTheme {
                ModelPickerSheet(
                    available = emptyList(),
                    selectedIds = emptySet(),
                    onToggle = { _, _ -> },
                    onDismiss = {},
                    loading = false,
                    error = null,
                    onRetry = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("暂无").assertIsDisplayed()
        compose.onNodeWithText("全选").assertIsNotEnabled()
        assertTrue(compose.onAllNodesWithText("重试").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `BUG-0005正例：ModelPickerSheet有可用模型时启用全选并渲染模型项`() {
        compose.setContent {
            MioTheme {
                ModelPickerSheet(
                    available = listOf(model("gpt-4o", "p1")),
                    selectedIds = emptySet(),
                    onToggle = { _, _ -> },
                    onDismiss = {},
                    loading = false,
                    error = null,
                    onRetry = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("全选").assertIsEnabled()
        compose.onNodeWithText("gpt-4o").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("重试").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `BUG-0005端到端：ProviderDetailScreen切页失败后打开挑选器直接显错点重试恢复列表`() {
        val provider = storedProvider(id = "p1", name = "MockOpenAI", baseUrl = "http://127.0.0.1:8080/v1")
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = provider }
        val remote = FakeRemoteModelRepository().apply {
            error = IllegalStateException("服务端错误（500）：服务暂时不可用，请稍后重试")
        }
        val vm = ProviderDetailViewModel(providerRepo, FakeModelRepository(), remote, FakeChatStreamRepository())

        compose.setContent {
            MioTheme {
                ProviderDetailScreen(
                    providerId = "p1",
                    fallback = provider,
                    viewModel = vm,
                )
            }
        }
        compose.waitForIdle()

        // 切到「模型」页签触发首次拉取 → HTTP 500 落入 availableModelsError
        compose.onNodeWithText("模型").performClick()
        compose.waitUntil(5_000) { vm.uiState.value.availableModelsError != null }
        assertEquals(1, remote.calls.size)

        // 点「获取模型」打开挑选器：不清空也不重刷，立即展示错误与「重试」
        compose.onNodeWithContentDescription("获取模型").performClick()
        compose.waitForIdle()
        assertEquals("已有捕获错误时打开挑选器不应自动重刷覆盖错误态", 1, remote.calls.size)
        compose.onNodeWithText("获取模型失败：服务端错误（500）：服务暂时不可用，请稍后重试").assertIsDisplayed()
        compose.onNodeWithText("重试").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())

        // 恢复上游后点击「重试」→ 走 forceRefresh 并展示模型列表
        remote.error = null
        remote.toReturn = listOf(model("mock-gpt-4o", "p1"))
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("mock-gpt-4o").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, remote.calls.size)
        assertTrue(remote.calls.last().second)
        compose.onNodeWithText("mock-gpt-4o").assertIsDisplayed()
    }

    @Test
    fun `BUG-0006：ProviderConfigContent区分展示非法URL与空URL及空名称行内提示`() {
        content(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "",
                baseUrl = "not-a-valid-url",
                path = "/chat/completions",
                nameErrorMessage = "请填写提供商名称",
                baseUrlErrorMessage = "Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址",
            ),
            tab = 0,
        )
        compose.onNodeWithText("请填写提供商名称").assertIsDisplayed()
        compose.onNodeWithText("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("API 地址不能为空").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `BUG-0006边界：ProviderConfigContent空地址展示空地址提示而非格式错误`() {
        content(
            uiState = ProviderDetailUiState(
                providerId = "p1",
                name = "MockOpenAI",
                baseUrl = "",
                path = "/chat/completions",
                baseUrlErrorMessage = "API 地址不能为空",
            ),
            tab = 0,
        )
        compose.onNodeWithText("API 地址不能为空").assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText("Base URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址")
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }
}
