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
 * MCP 服务器列表页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 骨架归属：[McpServersScreen] → `McpServersContent`（internal）→ `SettingsPage(contentScrollable = false)`：
 * 非空由 `LazyColumn` 自持滚动、空态由 `EmptyStateHint(fillMaxSize)` 双轴居中——
 * **两种形态对骨架滚动的诉求正好相反**（关骨架滚 / 用骨架高度），故两条都要测。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McpServersScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private fun screen(servers: List<McpServer>) {
        val viewModel = McpServersViewModel(FakeMcpServerRepository(servers), FakeMcpToolRegistry())
        compose.setContent {
            MineChatTheme {
                McpServersScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onServerClick = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 空态：无 server ⇒ `EmptyStateHint` 的 `fillMaxSize` 落在有界的内容槽里。 */
    @Test
    fun `MCP服务器列表页空态能完成布局`() {
        screen(emptyList())
    }

    /** 有数据：`LazyColumn` 自持滚动（外层骨架已关滚动，同向嵌套会崩）。 */
    @Test
    fun `MCP服务器列表页有数据能完成布局`() {
        screen(listOf(fakeMcpServer()))
    }
}