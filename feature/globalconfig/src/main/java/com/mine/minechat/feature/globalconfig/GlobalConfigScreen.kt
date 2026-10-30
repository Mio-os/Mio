package com.mine.minechat.feature.globalconfig

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
 *
 * 分类改版：底部三药丸页签（模型配置 / 注入绑定 / 功能绑定，见 [GlobalConfigContent]）；
 * 右上「恢复出厂」已撤——全局种子就是出厂默认本身，无重置语义。
 */
@Composable
fun GlobalConfigScreen(
    onBack: () -> Unit = {},
    viewModel: GlobalConfigViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var picker by remember { mutableStateOf<GlobalConfigPicker?>(null) }

    val actions = remember(viewModel) {
        GlobalConfigActions(
            openPicker = { picker = it },
            writePromptMode = viewModel::onPromptModeSelect,
            writeTemperature = viewModel::onTemperatureSelect,
            writeTopP = viewModel::onTopPSelect,
            writeCompressMode = viewModel::onCompressModeSelect,
            writeCompressTrigger = viewModel::onCompressTriggerSelect,
            writeCompressKeep = viewModel::onCompressKeepSelect,
        writeCompressRatio = viewModel::onCompressRatioSelect,
            writeCompressModel = viewModel::onCompressModelSelect,
            writeChatModel = viewModel::onChatModelSelect,
            writePreset = viewModel::onPresetSelect,
            writeWorldBook = viewModel::onWorldBookSelect,
            clearWorldBook = viewModel::onWorldBookClear,
            writeRegex = viewModel::onRegexSelect,
            clearRegex = viewModel::onRegexClear,
            writeKnowledgeBase = viewModel::onKnowledgeBaseSelect,
            writeWorkEnv = viewModel::onWorkEnvSelect,
            writeImageModel = viewModel::onImageModelSelect,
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
