package com.mine.minechat.feature.globalconfig

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.feature.globalconfig.component.GlobalConfigActions
import com.mine.minechat.feature.globalconfig.component.GlobalConfigContent
import com.mine.minechat.feature.globalconfig.component.GlobalConfigPicker
import com.mine.minechat.feature.globalconfig.component.GlobalConfigPickerHosts
import org.koin.androidx.compose.koinViewModel

/**
 * 全局配置页（入口：设置 › 通用设置 › 偏好设置下方「全局配置」，副标题「全局默认参数」）。
 *
 * 本页只编**全局种子**（`config_snapshot` 的 `scope = GLOBAL` 行）：新建助手时由
 * `AssistantRepositoryImpl` 读它一次物化，此后助手/会话各改各的、互不回溯。
 * 页面只做三件事：注入 VM、托管弹层开启态、把写口转成 [GlobalConfigActions]。
 */
@Composable
fun GlobalConfigScreen(
    onBack: () -> Unit = {},
    viewModel: GlobalConfigViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var picker by remember { mutableStateOf<GlobalConfigPicker?>(null) }
    var resetConfirm by remember { mutableStateOf(false) }

    val actions = remember(viewModel) {
        GlobalConfigActions(
            openPicker = { picker = it },
            writePromptMode = viewModel::onPromptModeSelect,
            writeTemperature = viewModel::onTemperatureSelect,
            writeTopP = viewModel::onTopPSelect,
            writeCompressModel = viewModel::onCompressModelSelect,
            writeCompressTrigger = viewModel::onCompressTriggerSelect,
            writeCompressKeep = viewModel::onCompressKeepSelect,
            writeCompressTarget = viewModel::onCompressTargetSelect,
            writePreset = viewModel::onPresetSelect,
            writeWorldBooks = viewModel::onWorldBooksSelect,
            writeRegexScripts = viewModel::onRegexScriptsSelect,
            toggleWorldBookEnabled = viewModel::onWorldBookEnabledToggle,
            toggleRegexEnabled = viewModel::onRegexEnabledToggle,
            writeKnowledgeBase = viewModel::onKnowledgeBaseSelect,
            writeWorkEnv = viewModel::onWorkEnvSelect,
            writeImageModel = viewModel::onImageModelSelect,
            resetToFactory = viewModel::onResetToFactory,
        )
    }

    GlobalConfigContent(
        state = state,
        onBack = onBack,
        actions = actions,
        onResetClick = { resetConfirm = true },
    )
    GlobalConfigPickerHosts(
        picker = picker,
        state = state,
        actions = actions,
        onDismiss = { picker = null },
    )
    if (resetConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.global_config_reset_title),
            message = stringResource(R.string.global_config_reset_message),
            confirmLabel = stringResource(R.string.global_config_reset_confirm),
            onDismiss = { resetConfirm = false },
            onConfirm = {
                actions.resetToFactory()
                resetConfirm = false
            },
        )
    }
}
