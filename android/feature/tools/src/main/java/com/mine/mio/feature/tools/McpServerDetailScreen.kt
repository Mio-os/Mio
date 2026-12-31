package com.mine.mio.feature.tools

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.McpPromptInfo
import com.mine.mio.core.model.McpPromptResult
import com.mine.mio.core.model.McpReadSkillFileResult
import com.mine.mio.core.model.McpResourceInfo
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpSkillInfo
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateHttpUrl
import com.mine.mio.feature.tools.component.McpServerConfigContent
import com.mine.mio.feature.tools.component.McpServerExtrasContent
import com.mine.mio.feature.tools.component.McpServerToolsContent
import org.koin.androidx.compose.koinViewModel

// MCP 服务器编辑页：SettingsTabsPage 三页签「配置 / 工具 / 扩展」；配置页签右上「保存」，工具与扩展页签右上「刷新」。
@Composable
fun McpServerDetailScreen(
    serverId: String,
    fallback: McpServer? = null,
    viewModel: McpServerDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val tools by viewModel.tools.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val serverStatus by viewModel.serverStatus.collectAsStateWithLifecycle()
    val prompts by viewModel.prompts.collectAsStateWithLifecycle()
    val resources by viewModel.resources.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val extrasLoading by viewModel.extrasLoading.collectAsStateWithLifecycle()
    val extrasError by viewModel.extrasError.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarState = rememberAppSnackbarState()
    var selectedTab by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(serverId) { viewModel.load(serverId) }
    LaunchedEffect(viewModel) { viewModel.events.collect { snackbarState.show(it) } }
    LaunchedEffect(selectedTab) {
        when (selectedTab) {
            1 -> viewModel.refreshTools()
            2 -> viewModel.refreshExtras()
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.launchAuthUrl.collect { authUrl ->
            val err = validateHttpUrl(authUrl, "OAuth 授权地址")
            if (err != null) {
                MineLog.w("McpServerDetail", "拦截非法 OAuth 授权地址（$authUrl）：$err")
                snackbarState.show(err, AppSnackbarType.Error)
                return@collect
            }
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl.trim()))) }
                .onFailure { e ->
                    MineLog.w("McpServerDetail", "打开 OAuth 授权地址失败（$authUrl）：${e.message}")
                    snackbarState.show("无法打开授权浏览器页面", AppSnackbarType.Error)
                }
        }
    }

    McpServerDetailContent(
        uiState = uiState,
        tools = tools,
        overrides = overrides,
        connectionState = connectionState,
        serverStatus = serverStatus,
        prompts = prompts,
        resources = resources,
        skills = skills,
        extrasLoading = extrasLoading,
        extrasError = extrasError,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = onBack,
        onTransportChange = viewModel::onTransportChange,
        onNameChange = viewModel::onNameChange,
        onUrlChange = viewModel::onUrlChange,
        onAddHeader = viewModel::onAddHeader,
        onHeaderKeyChange = viewModel::onHeaderKeyChange,
        onHeaderValueChange = viewModel::onHeaderValueChange,
        onRemoveHeader = viewModel::onRemoveHeader,
        onEnabledChange = viewModel::onEnabledChange,
        onLongTaskChange = viewModel::onLongTaskChange,
        onAuthorizeClick = viewModel::onAuthorizeClick,
        onClearAuthClick = viewModel::onClearAuthClick,
        onSave = { viewModel.onSave() },
        onRefresh = { if (selectedTab == 2) viewModel.refreshExtras() else viewModel.forceRefreshTools() },
        onDescriptionChange = viewModel::onDescriptionChange,
        onRenderPrompt = viewModel::renderPrompt,
        onReadResource = viewModel::readResourcePreview,
        onReadSkillFile = viewModel::readSkillFileVerified,
    )
}

@Composable
private fun McpServerDetailContent(
    uiState: McpServerDetailUiState,
    tools: List<Tool>,
    overrides: Map<String, String>,
    connectionState: McpConnectionState,
    serverStatus: McpServerStatus?,
    prompts: List<McpPromptInfo> = emptyList(),
    resources: List<McpResourceInfo> = emptyList(),
    skills: List<McpSkillInfo> = emptyList(),
    extrasLoading: Boolean = false,
    extrasError: String? = null,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onTransportChange: (McpTransport) -> Unit,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onAddHeader: () -> Unit,
    onHeaderKeyChange: (Long, String) -> Unit,
    onHeaderValueChange: (Long, String) -> Unit,
    onRemoveHeader: (Long) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onLongTaskChange: (Boolean) -> Unit,
    onAuthorizeClick: () -> Unit,
    onClearAuthClick: () -> Unit,
    onSave: () -> Unit,
    onRefresh: () -> Unit,
    onDescriptionChange: (String, String) -> Unit,
    onRenderPrompt: suspend (String, Map<String, String>) -> Result<McpPromptResult> = { _, _ ->
        Result.failure(UnsupportedOperationException())
    },
    onReadResource: suspend (String) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    onReadSkillFile: suspend (String, String?) -> Result<McpReadSkillFileResult> = { _, _ ->
        Result.failure(UnsupportedOperationException())
    },
) {
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.tools_mcp_title) },
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.tools_mcp_tab_config),
            stringResource(R.string.tools_mcp_tab_tools),
            "扩展",
        ),
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        topBarActions = {
            if (selectedTab == 0) {
                MioTextButton(onClick = onSave, enabled = !uiState.saving) { Text(stringResource(R.string.tools_mcp_save)) }
            } else if (uiState.enabled) {
                MioTextButton(
                    onClick = onRefresh,
                    enabled = if (selectedTab == 2) !extrasLoading else connectionState != McpConnectionState.Checking,
                ) { Text(stringResource(R.string.tools_mcp_refresh)) }
            }
        },
    ) { animatedTab ->
        when (animatedTab) {
            0 -> McpServerConfigContent(
                uiState = uiState,
                serverStatus = serverStatus,
                onTransportChange = onTransportChange,
                onNameChange = onNameChange,
                onUrlChange = onUrlChange,
                onAddHeader = onAddHeader,
                onHeaderKeyChange = onHeaderKeyChange,
                onHeaderValueChange = onHeaderValueChange,
                onRemoveHeader = onRemoveHeader,
                onEnabledChange = onEnabledChange,
                onLongTaskChange = onLongTaskChange,
                onAuthorizeClick = onAuthorizeClick,
                onClearAuthClick = onClearAuthClick,
                modifier = Modifier.fillMaxSize(),
            )
            1 -> McpServerToolsContent(
                tools = tools,
                overrides = overrides,
                connectionState = connectionState,
                enabled = uiState.enabled,
                onDescriptionChange = onDescriptionChange,
                serverStatus = serverStatus,
                onAuthorizeClick = onAuthorizeClick,
            )
            else -> McpServerExtrasContent(
                enabled = uiState.enabled,
                loading = extrasLoading,
                error = extrasError,
                prompts = prompts,
                resources = resources,
                skills = skills,
                onRenderPrompt = onRenderPrompt,
                onReadResource = onReadResource,
                onReadSkillFile = onReadSkillFile,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun McpServerDetailPreview() {
    MioTheme {
        McpServerDetailContent(
            uiState = McpServerDetailUiState(
                serverId = "1",
                name = "文件系统",
                transport = McpTransport.HTTP,
                url = "https://mcp.example.com/mcp",
            ),
            tools = emptyList(),
            overrides = emptyMap(),
            connectionState = McpConnectionState.Idle,
            serverStatus = null,
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
            onTransportChange = {},
            onNameChange = {},
            onUrlChange = {},
            onAddHeader = {},
            onHeaderKeyChange = { _, _ -> },
            onHeaderValueChange = { _, _ -> },
            onRemoveHeader = {},
            onEnabledChange = {},
            onLongTaskChange = {},
            onAuthorizeClick = {},
            onClearAuthClick = {},
            onSave = {},
            onRefresh = {},
            onDescriptionChange = { _, _ -> },
        )
    }
}
