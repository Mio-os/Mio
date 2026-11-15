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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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

// 设置主页内容：home 家族的「设置」页签，由 app 壳注入；顶栏钉死标题，内容全出血滚过悬浮底栏
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = koinViewModel(),
    // 悬浮底栏总高；0 = 无悬浮栏场景/预览
    bottomOverlayInset: Dp = 0.dp,
    onUserProfileClick: () -> Unit = {},
    onPreferencesClick: () -> Unit = {},
    onGlobalConfigClick: () -> Unit = {},
    onProviderClick: () -> Unit = {},
    onAssistantClick: () -> Unit = {},
    onPresetClick: () -> Unit = {},
    onDataUsageClick: () -> Unit = {},
    onDataManageClick: () -> Unit = {},
    onMediaClick: () -> Unit = {},
    onToolsClick: () -> Unit = {},
    onKnowledgeClick: () -> Unit = {},
    onSkillClick: () -> Unit = {},
    onMemoryClick: () -> Unit = {},
    onWorkEnvClick: () -> Unit = {},
    onVoiceClick: () -> Unit = {},
    onFlowClick: () -> Unit = {},
    onAutomationClick: () -> Unit = {},
    onNetcaptureClick: () -> Unit = {},
    onLogcatClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreenContent(
        uiState = uiState,
        bottomOverlayInset = bottomOverlayInset,
        onColorModeSelect = viewModel::onColorModeSelect,
        onUserProfileClick = onUserProfileClick,
        onPreferencesClick = onPreferencesClick,
        onGlobalConfigClick = onGlobalConfigClick,
        onProviderClick = onProviderClick,
        onAssistantClick = onAssistantClick,
        // 三件套合并为「提示注入」聚合页，统一由 onPresetClick 进入
        onPresetClick = onPresetClick,
        onDataUsageClick = onDataUsageClick,
        onDataManageClick = onDataManageClick,
        onMediaClick = onMediaClick,
        onToolsClick = onToolsClick,
        onKnowledgeClick = onKnowledgeClick,
        onSkillClick = onSkillClick,
        onMemoryClick = onMemoryClick,
        onWorkEnvClick = onWorkEnvClick,
        onVoiceClick = onVoiceClick,
        onFlowClick = onFlowClick,
        onAutomationClick = onAutomationClick,
        onNetcaptureClick = onNetcaptureClick,
        onLogcatClick = onLogcatClick,
    )
}

// 页面主体：顶栏 + 滚动骨架 + 用户头 + 各分区气泡（分区子件住 component/）
@Composable
private fun SettingsScreenContent(
    uiState: SettingsUiState,
    bottomOverlayInset: Dp,
    onColorModeSelect: (ColorMode) -> Unit,
    onUserProfileClick: () -> Unit,
    onPreferencesClick: () -> Unit,
    onGlobalConfigClick: () -> Unit,
    onProviderClick: () -> Unit,
    onAssistantClick: () -> Unit,
    onPresetClick: () -> Unit,
    onDataUsageClick: () -> Unit,
    onDataManageClick: () -> Unit,
    onMediaClick: () -> Unit = {},
    onToolsClick: () -> Unit,
    onKnowledgeClick: () -> Unit,
    onSkillClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onWorkEnvClick: () -> Unit,
    onVoiceClick: () -> Unit,
    onFlowClick: () -> Unit,
    onAutomationClick: () -> Unit,
    onNetcaptureClick: () -> Unit,
    onLogcatClick: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SettingsTabTopBar()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.pageSideInset)
                // 底衬 = 页底 inset + 悬浮底栏总高（padding 在 verticalScroll 之后 = 滚动末端内衬）
                .padding(top = Dimens.spacingL, bottom = Dimens.pageBottomInset + bottomOverlayInset),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            // 用户头：无分区裸行，整行进用户资料页
            SettingsUserHeader(onClick = onUserProfileClick)
            SettingsGeneralGroup(
                colorMode = uiState.colorMode,
                onColorModeSelect = onColorModeSelect,
                onPreferencesClick = onPreferencesClick,
                onGlobalConfigClick = onGlobalConfigClick,
            )
            // 服务配置：助手 / 提供商 / 提示注入聚合页
            SettingsServiceGroup(
                onAssistantClick = onAssistantClick,
                onProviderClick = onProviderClick,
                onPresetClick = onPresetClick,
            )
            SettingsFeatureGroup(
                onToolsClick = onToolsClick,
                onKnowledgeClick = onKnowledgeClick,
                onSkillClick = onSkillClick,
                onMemoryClick = onMemoryClick,
                onWorkEnvClick = onWorkEnvClick,
                onVoiceClick = onVoiceClick,
                onFlowClick = onFlowClick,
                onAutomationClick = onAutomationClick,
            )
            SettingsDataGroup(
                onDataUsageClick = onDataUsageClick,
                onDataManageClick = onDataManageClick,
                onMediaClick = onMediaClick,
            )
            SettingsDebugGroup(
                onNetcaptureClick = onNetcaptureClick,
                onLogcatClick = onLogcatClick,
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
            bottomOverlayInset = 0.dp,
            onColorModeSelect = {},
            onUserProfileClick = {},
            onPreferencesClick = {},
            onGlobalConfigClick = {},
            onProviderClick = {},
            onAssistantClick = {},
            onPresetClick = {},
            onDataUsageClick = {},
            onDataManageClick = {},
            onToolsClick = {},
            onKnowledgeClick = {},
            onSkillClick = {},
            onMemoryClick = {},
            onWorkEnvClick = {},
            onVoiceClick = {},
            onFlowClick = {},
            onAutomationClick = {},
            onNetcaptureClick = {},
            onLogcatClick = {},
        )
    }
}
