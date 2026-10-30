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
 * 助手·MCP 工具开关页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[AssistantMcpToolsScreen] 自己套 `SettingsPage`，且**滚动归属随数据切换**：
 * `contentScrollable = servers.any { it.enabled }` —— 无启用 server 时空态 `fillMaxSize`
 * 要由骨架给的有界高度撑住；有启用 server 时开关行由骨架自滚。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantMcpToolsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(servers: List<McpServer>) {
        val viewModel = AssistantMcpToolsViewModel(
            FakeAssistantRepository(listOf(fakeAssistant())),
            FakeMcpServerRepository(servers),
            FakeMcpToolRegistry(),
        )
        compose.setContent {
            MineChatTheme {
                AssistantMcpToolsScreen(
                    assistantId = "a1",
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：没有启用 server ⇒ `EmptyStateHint(fillMaxSize)` 走 `contentScrollable = false` 分支。 */
    @Test
    fun `助手MCP工具页空态能完成布局`() {
        screen(emptyList())
    }

    /** 有数据：一个启用 server ⇒ 开关行进 `CardGroup`，内容区回到骨架自滚。 */
    @Test
    fun `助手MCP工具页有数据能完成布局`() {
        screen(listOf(fakeMcpServer()))
    }
}