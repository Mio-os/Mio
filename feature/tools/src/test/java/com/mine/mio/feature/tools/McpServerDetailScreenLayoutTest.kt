package com.mine.mio.feature.tools

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.McpServer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// MCP 服务器编辑页 Compose 布局冒烟（Robolectric / JVM）：SettingsTabsPage 两页签，
// 同时守住「页签槽里的表单能被测量」。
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
            MioTheme {
                McpServerDetailScreen(
                    serverId = serverId,
                    viewModel = viewModel,
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 空态（serverId 查不到）：uiState 保持默认空值，标题回退「MCP」。
    @Test
    fun `MCP服务器详情页空态能完成布局`() {
        screen(serverId = "", servers = emptyList())
    }

    // 有数据：load(serverId) 回填名称 / 传输 / 地址。
    @Test
    fun `MCP服务器详情页有数据能完成布局`() {
        screen(serverId = "1", servers = listOf(fakeMcpServer()))
    }
}