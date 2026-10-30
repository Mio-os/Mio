package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.McpServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MCP 服务器编辑页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[McpServerDetailScreen] → `McpServerDetailContent` → `SettingsTabsPage`（两页签「配置 / 工具」）。
 * 页签内容由骨架的 `AnimatedContent` 分发，配置页 `McpServerConfigContent` 里有多行输入框
 * （`CursorFollowTextField`）——所以这条同时守住「页签槽里的表单能被测量」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McpServerDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(serverId: String, servers: List<McpServer>) {
        val viewModel = McpServerDetailViewModel(
            FakeMcpServerRepository(servers),
            FakeMcpToolRegistry(),
            FakeToolDescriptionRepository(),
            FakeToolSettingsRepository(),
        )
        compose.setContent {
            MineChatTheme {
                McpServerDetailScreen(
                    serverId = serverId,
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态（serverId 查不到）：`uiState` 保持默认空值，标题回退「MCP」，配置页签照样铺满空表单。 */
    @Test
    fun `MCP服务器详情页空态能完成布局`() {
        screen(serverId = "", servers = emptyList())
    }

    /** 有数据：`load(serverId)` 回填名称 / 传输 / 地址，顶栏标题 = 服务器名。 */
    @Test
    fun `MCP服务器详情页有数据能完成布局`() {
        screen(serverId = "1", servers = listOf(fakeMcpServer()))
    }
}