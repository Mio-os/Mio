package com.mine.minechat.feature.provider

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.feature.provider.component.ProviderDetailContent
import org.koin.androidx.compose.koinViewModel

// 提供商详情页 Screen 薄壳：两页签（配置/模型），动作由底部两圆驱动，弹层态与 Snackbar 在此持有。
// fallback = 列表页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun ProviderDetailScreen(
    providerId: String,
    fallback: Provider? = null,
    viewModel: ProviderDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onModelClick: (ModelInfo) -> Unit = {},
    onAddModelClick: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var showTestPicker by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val snackbarState = rememberAppSnackbarState()

    LaunchedEffect(providerId) { viewModel.load(providerId) }
    LaunchedEffect(Unit) { viewModel.events.collect { snackbarState.show(it) } }

    // 测连接入口：多个 CHAT 模型 ⇒ 先选再测（单模型直接测，不添一次多余点）；
    // 无 CHAT 模型也直接走 VM——它的「请先添加聊天模型」提示是唯一可读出口。
    val chatModelCount = uiState.models.count { it.type == ModelType.CHAT }
    val onTestClick = {
        if (chatModelCount > 1) showTestPicker = true else viewModel.onTestConnection()
    }

    ProviderDetailContent(
        uiState = uiState,
        tab = tab,
        onTabSelect = { next ->
            // 换页清焦点，防 IME 重弹
            focusManager.clearFocus()
            val enteringModels = next == 1 && tab != 1
            tab = next
            // 进入模型页时自动获取一次
            if (enteringModels) viewModel.onRefreshModels()
        },
        onBack = onBack,
        onNameChange = viewModel::onNameChange,
        onBaseUrlChange = viewModel::onBaseUrlChange,
        onApiKeyChange = viewModel::onApiKeyChange,
        onPathChange = viewModel::onPathChange,
        onToggleThinkingPassback = viewModel::onToggleThinkingPassback,
        onToggleEnabled = viewModel::onToggleEnabled,
        onDeleteModel = viewModel::onDeleteModel,
        onModelClick = onModelClick,
        onAddModel = viewModel::onAddModel,
        onAddModelClick = onAddModelClick,
        showPicker = showPicker,
        onShowPickerChange = { showPicker = it },
        onSave = { viewModel.onSave() },
        onTestConnection = onTestClick,
        showTestPicker = showTestPicker,
        onShowTestPickerChange = { showTestPicker = it },
        onTestModelPick = { modelId -> viewModel.onTestConnection(modelId) },
        onOpenModelPicker = { showPicker = true },
    )
}
