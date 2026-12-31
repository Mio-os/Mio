package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.LocalAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.model.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// MCP 服务器编辑页 Compose 布局与表单校验回归（Robolectric / JVM）：
// 覆盖 SettingsTabsPage 布局、脏 URL 内联报错/拒收写库/Snackbar 收集，以及合法 URL 保存。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McpServerDetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class RecordingMcpRepo(initial: List<McpServer>) : McpServerRepository {
        override val servers = MutableStateFlow(initial)
        val upserts = mutableListOf<McpServer>()
        override suspend fun getById(id: String): McpServer? = servers.value.firstOrNull { it.id == id }
        override suspend fun upsert(server: McpServer) {
            upserts += server
            servers.value = servers.value.filterNot { it.id == server.id } + server
        }
        override suspend fun delete(id: String) {
            servers.value = servers.value.filterNot { it.id == id }
        }
    }

    private fun screen(
        serverId: String,
        servers: List<McpServer>,
        mountSnackbarHost: Boolean = false,
    ): RecordingMcpRepo {
        val repo = RecordingMcpRepo(servers)
        val snackbarState = AppSnackbarState()
        val viewModel = McpServerDetailViewModel(
            repo,
            FakeMcpToolRegistry(),
            FakeToolDescriptionRepository(),
            FakeToolSettingsRepository(),
        )
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalAppSnackbarState provides snackbarState) {
                    Box {
                        McpServerDetailScreen(
                            serverId = serverId,
                            viewModel = viewModel,
                            onBack = {},
                        )
                        if (mountSnackbarHost) {
                            AppSnackbarHost(state = snackbarState)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        return repo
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

    // 反例交互：编辑为脏 URL 实时显示内联错误、点保存不写库并经 AppSnackbarHost 弹出错误提示；改合法 URL 后内联错误即时清除。
    @Test
    fun `MCP服务器详情页脏URL内联报错并拒收写库`() {
        val initial = McpServer(id = "1", name = "测试服务", url = "https://old.example.com/mcp", enabled = false)
        val repo = screen(serverId = "1", servers = listOf(initial), mountSnackbarHost = true)

        compose.onNodeWithText("服务器地址").performTextClearance()
        compose.onNodeWithText("服务器地址").performTextInput("invalid-url")
        compose.waitForIdle()

        val expectedErr = "MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
        compose.onNodeWithText(expectedErr).assertIsDisplayed()

        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()
        assertTrue("脏 URL 点保存严禁调用 upsert", repo.upserts.isEmpty())
        // 表单内联报错 + AppSnackbarHost 同时呈现该错误（证明 events 已接入 rememberAppSnackbarState）
        compose.onAllNodesWithText(expectedErr).assertCountEquals(2)

        // 替换为合法 URL 后，表单内联错误立刻清除（仅余顶部尚未到期的错误 Snackbar 1 处）
        compose.onNodeWithText("服务器地址").performTextClearance()
        compose.onNodeWithText("服务器地址").performTextInput("https://mcp.example.com/mcp")
        compose.waitForIdle()
        compose.onAllNodesWithText(expectedErr).assertCountEquals(1)
    }

    // 正例交互：合法 URL（含首尾空白）点保存后裁剪落库，并经 AppSnackbarHost 弹出「已保存」提示。
    @Test
    fun `MCP服务器详情页合法URL裁剪保存并弹成功提示`() {
        val initial = McpServer(id = "1", name = "测试服务", url = "https://old.example.com/mcp", enabled = false)
        val repo = screen(serverId = "1", servers = listOf(initial), mountSnackbarHost = true)

        compose.onNodeWithText("服务器地址").performTextClearance()
        compose.onNodeWithText("服务器地址").performTextInput("  https://mcp.example.com/mcp  ")
        compose.waitForIdle()

        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()
        assertEquals(1, repo.upserts.size)
        assertEquals("https://mcp.example.com/mcp", repo.upserts.single().url)
        compose.onNodeWithText("已保存").assertIsDisplayed()
    }
}