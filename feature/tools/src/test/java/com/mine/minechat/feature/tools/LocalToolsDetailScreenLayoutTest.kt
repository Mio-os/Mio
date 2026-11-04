package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 本地工具集详情页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[LocalToolsDetailScreen] 里套的是 `SettingsPage`（骨架自滚）。
 * 正文是「一个工具一张可编辑描述卡」（`ToolDescriptionCard` 内含 `CursorFollowTextField`），
 * 工具清单由 `LaunchedEffect(groupId) { viewModel.load(groupId) }` 填。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalToolsDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(groupId: String, toolNames: List<String>) {
        val viewModel = LocalToolsDetailViewModel(
            FakeToolCatalog(toolNames.map { fakeTool(it, groupId) }),
            FakeToolDescriptionRepository(),
            FakeToolSettingsRepository(),
        )
        compose.setContent {
            MineChatTheme {
                LocalToolsDetailScreen(
                    groupId = groupId,
                    viewModel = viewModel,
                    onBack = {},
                    onSettingsClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：该组一个工具都没有 ⇒ 内容列为空，骨架仍须可测量。 */
    @Test
    fun `本地工具详情页空态能完成布局`() {
        screen(groupId = "moegirl", toolNames = emptyList())
    }

    /** 有数据：无组级配置项的组（萌娘百科）⇒ 顶栏不出现设置按钮。 */
    @Test
    fun `本地工具详情页有数据能完成布局`() {
        screen(groupId = "moegirl", toolNames = listOf("moegirl_search"))
    }

    /**
     * Hanime1 组：顶栏多一个设置按钮（`groupId == HANIME_TOOL_ID` 分支），且默认两个工具 ⇒ 两张卡。
     * 单独一条的理由：顶栏 actions 分支只在 page 层出现，骨架配置不同。
     */
    @Test
    fun `本地工具详情页有配置项的组能完成布局`() {
        screen(groupId = "hanime", toolNames = listOf("hanime_search", "hanime_details"))
    }
}