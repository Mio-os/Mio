package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.feature.settings.component.SettingsDataGroup
import com.mine.minechat.feature.settings.component.SettingsDebugGroup
import com.mine.minechat.feature.settings.component.SettingsFeatureGroup
import com.mine.minechat.feature.settings.component.SettingsGeneralGroup
import com.mine.minechat.feature.settings.component.SettingsServiceGroup
import com.mine.minechat.feature.settings.component.SettingsTabTopBar
import com.mine.minechat.feature.settings.component.SettingsUserHeader
import org.koin.androidx.compose.koinViewModel

/**
 * 设置主页内容（2026-09-23 用户拍板「setting 归 home」第二步后改造）。
 *
 * **本页不再是独立一页，而是 home 家族的「设置」页签内容**（feature/home 的 `HomeTab.Settings`；
 * 本模块不认识它，故此处只作文字提及、不留 KDoc 链接）：
 * - 由 app 壳经 `HomeScreen(settingsSlot = ...)` 注入（feature/home 不认识本模块，禁止 feature 间互依赖）；
 * - **顶栏 = 钉死纯标题「设置」**（2026-09-25 用户拍板恢复、并钉死不随内容滚；2026-09-23 曾连
 *   返回箭头一并铲除）——56dp 固定行 + titleLarge，即子页折叠顶栏「收起态」的同款形态，
 *   **无返回箭头、无折叠动画**，进出的唯一通道仍是 home 常驻底栏的左右两槽；
 * - **不画底栏、不铺底色**——底栏与页面底色归页签容器（底栏恒定在滑动区之外，底色 = `surfaceContainerLow`，
 *   与主页页签同底，故本页只填内容、透明背景）。
 *
 * 因此这里**不套 `SettingsPage` 骨架**（那是「独立一页 + 折叠顶栏」的形态），顶栏手搭钉死款；
 * 骨架的 inset 契约照旧遵守（顶栏内 `statusBarsPadding` + 滚动列 `imePadding` + 侧/底 inset）。
 *
 * 顶部第一元素 = **用户头**（[SettingsUserHeader]，2026-09-24 自 chat 抽屉底部迁入）：
 * 无分区裸行，左头像右名称，整行经 `onUserProfileClick` 进用户资料页（app 壳接线）。
 *
 * 本页推出去的 14 个子页（用户资料/偏好/提供商/助手/预设/世界书/正则/数据/工具/MCP/知识库/工作环境/抓包/日志）
 * **仍是推出去的独立页**：各自保留 `SettingsPage` 骨架（顶栏 + 返回箭头），会整幅盖住底栏。
 */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    onUserProfileClick: () -> Unit = {},
    onPreferencesClick: () -> Unit = {},
    onProviderClick: () -> Unit = {},
    onAssistantClick: () -> Unit = {},
    onPresetClick: () -> Unit = {},
    onWorldBookClick: () -> Unit = {},
    onRegexClick: () -> Unit = {},
    onDataUsageClick: () -> Unit = {},
    onToolsClick: () -> Unit = {},
    onMcpClick: () -> Unit = {},
    onKnowledgeClick: () -> Unit = {},
    onWorkEnvClick: () -> Unit = {},
    onNetcaptureClick: () -> Unit = {},
    onLogcatClick: () -> Unit = {},
    onA2uiSpikeClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreenContent(
        uiState = uiState,
        onColorModeSelect = viewModel::onColorModeSelect,
        onUserProfileClick = onUserProfileClick,
        onPreferencesClick = onPreferencesClick,
        onProviderClick = onProviderClick,
        onAssistantClick = onAssistantClick,
        onPresetClick = onPresetClick,
        onWorldBookClick = onWorldBookClick,
        onRegexClick = onRegexClick,
        onDataUsageClick = onDataUsageClick,
        onToolsClick = onToolsClick,
        onMcpClick = onMcpClick,
        onKnowledgeClick = onKnowledgeClick,
        onWorkEnvClick = onWorkEnvClick,
        onNetcaptureClick = onNetcaptureClick,
        onLogcatClick = onLogcatClick,
        onA2uiSpikeClick = onA2uiSpikeClick,
    )
}

/**
 * 页面主体（2026-09-26 ④ A批拆包；2026-10-04 D10 四气泡迁出）：本函数只留「顶栏 + 滚动骨架 +
 * 用户头 + 分区顺序」，四个分区气泡（通用/功能/数据/调试）住 `component/SettingsGroups.kt`，
 * 服务配置在 `component/SettingsServiceGroup.kt`。
 */
@Composable
private fun SettingsScreenContent(
    uiState: SettingsUiState,
    onColorModeSelect: (ColorMode) -> Unit,
    onUserProfileClick: () -> Unit,
    onPreferencesClick: () -> Unit,
    onProviderClick: () -> Unit,
    onAssistantClick: () -> Unit,
    onPresetClick: () -> Unit,
    onWorldBookClick: () -> Unit,
    onRegexClick: () -> Unit,
    onDataUsageClick: () -> Unit,
    onToolsClick: () -> Unit,
    onMcpClick: () -> Unit,
    onKnowledgeClick: () -> Unit,
    onWorkEnvClick: () -> Unit,
    onNetcaptureClick: () -> Unit,
    onLogcatClick: () -> Unit,
    onA2uiSpikeClick: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SettingsTabTopBar()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.pageSideInset)
                .padding(top = Dimens.spacingL, bottom = Dimens.pageBottomInset),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            // 用户头（2026-09-24 自 chat 抽屉底部迁入）：无分区裸行，左头像右名称，整行进用户资料页
            SettingsUserHeader(onClick = onUserProfileClick)
            SettingsGeneralGroup(
                colorMode = uiState.colorMode,
                onColorModeSelect = onColorModeSelect,
                onPreferencesClick = onPreferencesClick,
            )
            // 服务配置：助手 / 提供商 / 预设 / 世界书 / 正则表达式（五入口拆进 component，各自 feature 列表页）
            SettingsServiceGroup(
                onAssistantClick = onAssistantClick,
                onProviderClick = onProviderClick,
                onPresetClick = onPresetClick,
                onWorldBookClick = onWorldBookClick,
                onRegexClick = onRegexClick,
            )
            SettingsFeatureGroup(
                onToolsClick = onToolsClick,
                onMcpClick = onMcpClick,
                onKnowledgeClick = onKnowledgeClick,
                onWorkEnvClick = onWorkEnvClick,
            )
            SettingsDataGroup(onDataUsageClick = onDataUsageClick)
            SettingsDebugGroup(
                onNetcaptureClick = onNetcaptureClick,
                onLogcatClick = onLogcatClick,
                onA2uiSpikeClick = onA2uiSpikeClick,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    MineChatTheme {
        SettingsScreenContent(
            uiState = SettingsUiState(),
            onColorModeSelect = {},
            onUserProfileClick = {},
            onPreferencesClick = {},
            onProviderClick = {},
            onAssistantClick = {},
            onPresetClick = {},
            onWorldBookClick = {},
            onRegexClick = {},
            onDataUsageClick = {},
            onToolsClick = {},
            onMcpClick = {},
            onKnowledgeClick = {},
            onWorkEnvClick = {},
            onNetcaptureClick = {},
            onLogcatClick = {},
            onA2uiSpikeClick = {},
        )
    }
}
