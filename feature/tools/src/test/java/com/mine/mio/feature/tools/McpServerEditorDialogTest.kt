package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.mine.mio.core.designsystem.component.AppSnackbarHost
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.LocalAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.plugin.PluginManager
import com.mine.mio.feature.tools.component.McpServerEditorDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.nio.file.Files

// BUG-0013 Compose 交互回归（Robolectric / JVM）：
// 覆盖添加弹窗初始无红字、脏 URL 内联报错且禁点保存、合法 URL 裁剪提交、以及 ToolsHubScreen 后端拒收保草稿不崩。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McpServerEditorDialogTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private class ControllableMcpRepo : McpServerRepository {
        override val servers = MutableStateFlow<List<McpServer>>(emptyList())
        val upserts = mutableListOf<McpServer>()
        var upsertError: Throwable? = null
        override suspend fun getById(id: String): McpServer? = servers.value.firstOrNull { it.id == id }
        override suspend fun upsert(server: McpServer) {
            upsertError?.let { throw it }
            upserts += server
            servers.value = servers.value.filterNot { it.id == server.id } + server
        }
        override suspend fun delete(id: String) {
            servers.value = servers.value.filterNot { it.id == id }
        }
    }

    private class ThrowingCheckRegistry : McpToolRegistry {
        override val connectionStates = MutableStateFlow<Map<String, McpConnectionState>>(emptyMap())
        override suspend fun listTools(server: McpServer): List<Tool> = emptyList()
        override fun cachedTools(): List<Tool> = emptyList()
        override fun cachedToolCounts(): Map<String, Int> = emptyMap()
        override suspend fun check(server: McpServer) {
            throw IOException("connection refused")
        }
        override fun invalidate(serverId: String) = Unit
    }

    @Test
    fun `新建弹窗初始无提前红错脏URL实时标红禁点保存合法URL清错并裁剪回调`() {
        val saved = mutableListOf<McpServer>()
        compose.setContent {
            MioTheme {
                McpServerEditorDialog(
                    initial = McpServer(id = "draft-1", name = ""),
                    isCreate = true,
                    onSave = { saved += it },
                    onDelete = null,
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()

        // 1. 初始空白态：保存禁用，且不显示提前红错
        compose.onNodeWithText("添加服务器").assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("请填写 MCP 服务 URL").assertDoesNotExist()
        compose.onNodeWithText("MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址").assertDoesNotExist()

        // 2. 输入 dirty-mcp + invalid-url：实时内联报错且保存置灰，点击无回调
        compose.onNodeWithText("名称").performTextInput("dirty-mcp")
        compose.onNodeWithText("服务器地址").performTextInput("invalid-url")
        compose.waitForIdle()
        val dirtyErr = "MCP 服务 URL 格式无效：必须是以 http:// 或 https:// 开头的完整地址"
        compose.onNodeWithText(dirtyErr).assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("保存").performClick()
        assertTrue("非法 URL 时禁止回调 onSave", saved.isEmpty())

        // 3. 含空格 URL：保留空格以触发空格校验文案，保存继续禁用
        compose.onNodeWithText("服务器地址").performTextClearance()
        compose.onNodeWithText("服务器地址").performTextInput("http://bad host/mcp")
        compose.waitForIdle()
        compose.onNodeWithText("MCP 服务 URL 格式无效：不能包含空格或换行").assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsNotEnabled()

        // 4. 换为合法 HTTP URL（含首尾空格与换行剥离）：立刻清错、启用保存并裁剪回传
        compose.onNodeWithText("服务器地址").performTextClearance()
        compose.onNodeWithText("服务器地址").performTextInput("  http://127.0.0.1:3100/mcp\n  ")
        compose.waitForIdle()
        compose.onNodeWithText(dirtyErr).assertDoesNotExist()
        compose.onNodeWithText("保存").assertIsEnabled()
        compose.onNodeWithText("保存").performClick()

        assertEquals(1, saved.size)
        assertEquals("dirty-mcp", saved.single().name)
        assertEquals("http://127.0.0.1:3100/mcp", saved.single().url)
        assertEquals(McpTransport.HTTP, saved.single().transport)
    }

    @Test
    fun `ToolsHubScreen后端拒收时保弹窗与草稿展示saveError编辑清错并在成功后关闭显示新项`() {
        val repo = ControllableMcpRepo().apply {
            upsertError = IOException("后端拒绝：服务地址不可达")
        }
        val snackbarState = AppSnackbarState()
        val localToolsVm = LocalToolsViewModel(FakeToolCatalog(emptyList()))
        val mcpVm = McpServersViewModel(repo, ThrowingCheckRegistry())
        val pluginVm = PluginViewModel(
            pluginManager = PluginManager(Files.createTempDirectory("plugins-mcp-test").toFile()),
            catalog = FakeToolCatalog(emptyList()),
            io = Dispatchers.Unconfined,
        )

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalAppSnackbarState provides snackbarState) {
                    Box {
                        ToolsHubScreen(
                            localToolsViewModel = localToolsVm,
                            mcpViewModel = mcpVm,
                            pluginViewModel = pluginVm,
                        )
                        AppSnackbarHost(state = snackbarState)
                    }
                }
            }
        }
        compose.waitForIdle()

        // 切至 MCP 页签并点顶栏「+」打开添加服务器弹窗
        compose.onNodeWithText("MCP").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("添加").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("添加服务器").assertIsDisplayed()
        compose.onNodeWithText("名称").performTextInput("dirty-mcp")
        compose.onNodeWithText("服务器地址").performTextInput("http://127.0.0.1:3100/mcp")
        compose.waitForIdle()

        // 1. 后端拒收：弹窗保持打开、草稿未被重组清空、弹窗内与 Snackbar 均可见该错误
        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("添加服务器").assertIsDisplayed()
        compose.onNodeWithText("dirty-mcp").assertIsDisplayed()
        compose.onNodeWithText("http://127.0.0.1:3100/mcp").assertIsDisplayed()
        compose.onAllNodesWithText("后端拒绝：服务地址不可达").assertCountEquals(2)

        // 2. 任意编辑字段立刻清除弹窗内 saveError（仅剩后台 Snackbar 或清零）
        compose.onNodeWithText("名称").performTextInput("-v2")
        compose.waitForIdle()
        assertEquals(null, mcpVm.editorError.value)

        // 3. 后端放行（即使 registry.check 抛 IOException）：弹窗立即关闭且新服务器出现在列表、零崩溃
        repo.upsertError = null
        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("添加服务器").assertDoesNotExist()
        compose.onNodeWithText("dirty-mcp-v2").assertIsDisplayed()
        assertEquals(1, repo.upserts.size)
        assertEquals("http://127.0.0.1:3100/mcp", repo.upserts.single().url)
    }
}
