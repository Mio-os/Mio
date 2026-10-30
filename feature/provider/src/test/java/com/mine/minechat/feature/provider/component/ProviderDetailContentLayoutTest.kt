package com.mine.minechat.feature.provider.component

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.provider.ProviderDetailUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 提供商详情页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观 —— 判断的是「这棵树能不能被测量」。
 *
 * 页面主体 [ProviderDetailContent]：`SettingsTabsPage` 骨架（悬浮药丸两页 + 内容从药丸下穿过），
 * 两个页签各自把 `weight(1f)` 的有界高度收下（配置表单自滚 / 模型列表自持 LazyColumn），
 * 这正是历史崩溃那类「自带滚动的骨架里再套一层 verticalScroll」的高危位。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProviderDetailContentLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun content(
        uiState: ProviderDetailUiState = ProviderDetailUiState(),
        tab: Int = 0,
    ) {
        compose.setContent {
            MineChatTheme {
                ProviderDetailContent(
                    uiState = uiState,
                    tab = tab,
                    onTabSelect = {},
                    onBack = {},
                    onNameChange = {},
                    onBaseUrlChange = {},
                    onApiKeyChange = {},
                    onPathChange = {},
                    onToggleEnabled = {},
                    onDeleteModel = {},
                    onEditModel = {},
                    onAddModel = {},
                    showAdd = false,
                    onShowAddChange = {},
                    showPicker = false,
                    onShowPickerChange = {},
                    onSave = {},
                    onTestConnection = {},
                    onFetchModels = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 配置页签：空状态（无名/无地址/无密钥）→ 顶栏回落页面标题，表单全默认分支。 */
    @Test
    fun `提供商详情配置页能完成布局`() {
        content(tab = 0)
    }

    /** 模型页签空态：`models` / `availableModels` 全空，底部药丸带 0 角标（不显示）。 */
    @Test
    fun `提供商详情模型页空态能完成布局`() {
        content(tab = 1)
    }

    /** 模型页签有数据：`EntityCard` 列表 + 可用模型计数角标，页签内 LazyColumn 占满 weight(1f)。 */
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
}