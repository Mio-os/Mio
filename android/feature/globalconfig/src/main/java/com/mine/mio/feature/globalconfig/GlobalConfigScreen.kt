package com.mine.mio.feature.globalconfig

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.feature.globalconfig.component.GlobalConfigActions
import com.mine.mio.feature.globalconfig.component.GlobalConfigContent
import com.mine.mio.feature.globalconfig.component.GlobalConfigPicker
import com.mine.mio.feature.globalconfig.component.GlobalConfigPickerHosts
import org.koin.androidx.compose.koinViewModel

// 全局配置页薄壳：注入 VM、托管弹层开启态、把写口转成 GlobalConfigActions；只编全局种子（新建助手的出厂默认）。
@Composable
fun GlobalConfigScreen(
    onBack: () -> Unit = {},
    viewModel: GlobalConfigViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(viewModel) {
        viewModel.errors.collect { message ->
            snackbarState.show(message, AppSnackbarType.Error)
        }
    }
    var picker by remember { mutableStateOf<GlobalConfigPicker?>(null) }
    LaunchedEffect(state.showLinuxContainer) {
        if (!state.showLinuxContainer && picker == GlobalConfigPicker.Container) {
            picker = null
        }
    }

    val actions = remember(viewModel) {
        GlobalConfigActions(
            openPicker = { picker = it },
            writeCompressPrecompact = viewModel::onCompressPrecompactSelect,
            writeCompressTrigger = viewModel::onCompressTriggerSelect,
            writeCompressKeep = viewModel::onCompressKeepSelect,
            writeCompressRatio = viewModel::onCompressRatioSelect,
            writeCompressModel = viewModel::onCompressModelSelect,
            writeChatModel = viewModel::onChatModelSelect,
            writeDefaultAssistant = viewModel::onDefaultAssistantSelect,
            writePreset = viewModel::onPresetSelect,
            writeRegex = viewModel::onRegexSelect,
            clearRegex = viewModel::onRegexClear,
            writeKnowledgeBase = viewModel::onKnowledgeBaseSelect,
            writeContainer = viewModel::onContainerSelect,
            writeAdvancedImage = viewModel::onAdvancedImageSelect,
            writeVideo = viewModel::onVideoSelect,
            writeImageModel = viewModel::onImageModelSelect,
            writeSandboxMode = viewModel::onSandboxModeChange,
            writeSandboxNetwork = viewModel::onSandboxNetworkChange,
            writeAutoCheckpoints = viewModel::onAutoCheckpointsChange,
        )
    }

    GlobalConfigContent(
        state = state,
        onBack = onBack,
        actions = actions,
    )
    GlobalConfigPickerHosts(
        picker = picker,
        state = state,
        actions = actions,
        onDismiss = { picker = null },
    )
}
