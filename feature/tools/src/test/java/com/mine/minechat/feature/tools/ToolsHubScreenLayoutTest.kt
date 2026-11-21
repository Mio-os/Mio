package com.mine.minechat.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.McpServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 「工具集合」页 Compose 布局冒烟（Robolectric / JVM）：Pager 骨架 + 两种列表体的测量回归。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ToolsHubScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(servers: List<McpServer>, toolNames: List<String>) {
        val localToolsViewModel = LocalToolsViewModel(
            FakeToolCatalog(toolNames.map { fakeTool(it, "moegirl") }),
        )
        val mcpViewModel = McpServersViewModel(FakeMcpServerRepository(servers), FakeMcpToolRegistry())
        val pluginViewModel = PluginViewModel(
            pluginManager = com.mine.minechat.core.plugin.PluginManager(
                java.nio.file.Files.createTempDirectory("plugins-test").toFile(),
            ),
            catalog = FakeToolCatalog(emptyList()),
            io = kotlinx.coroutines.Dispatchers.Unconfined,
        )
        compose.setContent {
            MineChatTheme {
                ToolsHubScreen(
                    onBack = {},
                    onToolSetClick = {},
                    onServerClick = {},
                    localToolsViewModel = localToolsViewModel,
                    mcpViewModel = mcpViewModel,
                    pluginViewModel = pluginViewModel,
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态：两段数据都空 ⇒ 分区整组不渲染。
    @Test
    fun `工具集合页空态能完成布局`() {
        screen(servers = emptyList(), toolNames = emptyList())
    }

    // 有数据：两段各自有内容（MCP 段由 Pager 按需组合）。
    @Test
    fun `工具集合页有数据能完成布局`() {
        screen(servers = listOf(fakeMcpServer()), toolNames = listOf("moegirl_search"))
    }
}