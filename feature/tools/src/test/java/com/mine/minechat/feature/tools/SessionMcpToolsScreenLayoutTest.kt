package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.model.McpServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 会话·MCP 工具页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[SessionMcpToolsScreen] 套 `SettingsPage`，`contentScrollable = servers.any { it.enabled }`：
 * 无启用 server 时空态要撑满（关骨架滚），有则开关行由骨架自滚。与助手版同款骨架、不同数据面
 * （本会话快照），故两页各测一支。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionMcpToolsScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(selection: ChatSelection, servers: List<McpServer>) {
        val viewModel = SessionMcpToolsViewModel(
            selection,
            FakeSessionRepository(),
            FakeAssistantRepository(listOf(fakeAssistant())),
            FakeMcpServerRepository(servers),
            FakeMcpToolRegistry(),
        )
        compose.setContent {
            MineChatTheme {
                SessionMcpToolsScreen(
                    onBack = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：没有 server ⇒ 空提示占位走 `contentScrollable = false` 分支。 */
    @Test
    fun `会话MCP工具页空态能完成布局`() {
        screen(fakeSelection(), emptyList())
    }

    /** 有数据：一个启用 server ⇒ server 级勾选列表（勾选读写本会话快照）。 */
    @Test
    fun `会话MCP工具页有数据能完成布局`() {
        screen(fakeSelection().apply { restoreAssistant("a1") }, listOf(fakeMcpServer()))
    }
}