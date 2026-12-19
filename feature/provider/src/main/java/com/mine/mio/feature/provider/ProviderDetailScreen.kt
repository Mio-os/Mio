package com.mine.mio.feature.provider

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import com.mine.mio.feature.provider.component.ProviderDetailContent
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
    remember(viewModel, fallback) { fallback?.takeIf { it.id == providerId }?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val snackbarState = rememberAppSnackbarState()

    LaunchedEffect(providerId) { viewModel.load(providerId) }
    LaunchedEffect(Unit) { viewModel.events.collect { snackbarState.show(it) } }

    ProviderDetailContent(
        uiState = uiState,
        tab = tab,
        onTabSelect = { next ->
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
        onTestConnection = viewModel::onTestConnection,
        onOpenModelPicker = {
            showPicker = true
            if (!uiState.availableModelsLoading &&
                uiState.availableModels.isEmpty() &&
                uiState.availableModelsError == null
            ) {
                viewModel.onRefreshModels()
            }
        },
        onRetryFetchModels = viewModel::onRefreshModels,
        onProtocolConfigChange = viewModel::onProtocolConfigChange,
    )
}
