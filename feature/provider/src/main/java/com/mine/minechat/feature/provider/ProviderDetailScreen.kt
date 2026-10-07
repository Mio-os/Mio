package com.mine.minechat.feature.provider

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.provider.component.ProviderDetailContent
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * 提供商详情页：自持顶栏 + 底部导航两页（配置/模型）+ 横滑 Pager（见 ProviderDetailContent，
 * 底部导航形态为用户拍板保留）。Screen 只持 VM 注入与 Pager 状态；
 * 启用开关（配置页）自列表页收编至此；删除留在列表页三点弹层（顶栏删除 2026-09-18 用户拍板移除）。
 */
@Composable
fun ProviderDetailScreen(
    providerId: String,
    viewModel: ProviderDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    LaunchedEffect(providerId) { viewModel.load(providerId) }

    // 切到模型页时用最新配置重新拉取模型目录（对齐 MR 懒加载；保存后切过来即拿新配置）
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage == 1) viewModel.onRefreshModels()
    }

    // 换页清焦点（堵键盘状态泄漏）：键盘跟的是焦点不是页面——配置页输入后横滑/点页签
    // 切到模型页若不清焦点，回主屏再回前台时输入法会因残留焦点自动重弹（IMM resume 行为），
    // 把无输入框的模型页底部悬浮工具栏顶起（2026-10-07 修复）。settledPage = 页面落定
    // 才清，拖一半回弹（settledPage 未变）不清；点页签与横滑两条路全覆盖。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.drop(1).collect { focusManager.clearFocus() }
    }

    ProviderDetailContent(
        uiState = uiState,
        pagerState = pagerState,
        onTabSelect = { page ->
            scope.launch { pagerState.animateScrollToPage(page) }
        },
        onBack = onBack,
        onTypeChange = viewModel::onTypeChange,
        onNameChange = viewModel::onNameChange,
        onBaseUrlChange = viewModel::onBaseUrlChange,
        onApiKeyChange = viewModel::onApiKeyChange,
        onPathChange = viewModel::onPathChange,
        onToggleEnabled = viewModel::onToggleEnabled,
        onDeleteModel = viewModel::onDeleteModel,
        onEditModel = viewModel::onEditModel,
        onAddModel = viewModel::onAddModel,
        onSave = { viewModel.onSave() },
    )
}
