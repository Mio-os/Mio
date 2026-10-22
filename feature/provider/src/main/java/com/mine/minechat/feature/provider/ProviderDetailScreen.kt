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
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.feature.provider.component.ProviderDetailContent
import org.koin.androidx.compose.koinViewModel

/**
 * 提供商详情页（2026-10-22 底栏改版）：套公共 [com.mine.minechat.core.designsystem.component.SettingsTabsPage]
 * 两页签（配置 / 模型），**无底部 NavigationBar、无横滑 Pager**；切换瞬切（与记忆页一致）。
 * Screen 只持 VM 注入、页签态、弹层态与 Snackbar 回执；保存 / 测试 / 获取 / 添加四个动作由底部两圆驱动。
 * 启用开关（配置页）自列表页收编至此；删除留在列表页三点弹层。
 */
@Composable
fun ProviderDetailScreen(
    providerId: String,
    viewModel: ProviderDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val snackbarState = remember { AppSnackbarState() }

    LaunchedEffect(providerId) { viewModel.load(providerId) }
    LaunchedEffect(Unit) { viewModel.events.collect { snackbarState.show(it) } }

    ProviderDetailContent(
        uiState = uiState,
        tab = tab,
        onTabSelect = { next ->
            // 换页清焦点（堵键盘状态泄漏）：配置页输入后切到模型页，残留焦点会让 IME 回前台时重弹
            focusManager.clearFocus()
            tab = next
            // 切到模型页时用最新配置重新拉取模型目录（与旧版懒加载一致）
            if (next == 1) viewModel.onRefreshModels()
        },
        onBack = onBack,
        onNameChange = viewModel::onNameChange,
        onBaseUrlChange = viewModel::onBaseUrlChange,
        onApiKeyChange = viewModel::onApiKeyChange,
        onPathChange = viewModel::onPathChange,
        onToggleEnabled = viewModel::onToggleEnabled,
        onDeleteModel = viewModel::onDeleteModel,
        onEditModel = viewModel::onEditModel,
        onAddModel = viewModel::onAddModel,
        showAdd = showAdd,
        onShowAddChange = { showAdd = it },
        showPicker = showPicker,
        onShowPickerChange = { showPicker = it },
        onSave = { viewModel.onSave() },
        onTestConnection = viewModel::onTestConnection,
        onFetchModels = {
            viewModel.onRefreshModels()
            showPicker = true
        },
        snackbarHost = { AppSnackbarHost(snackbarState) },
    )
}
