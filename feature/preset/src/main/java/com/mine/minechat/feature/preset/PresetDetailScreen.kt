package com.mine.minechat.feature.preset

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.feature.preset.component.PresetDetailContent
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 预设详情页：四页签；改动驻内存，任何离开路径前统一冲刷落库
@Composable
fun PresetDetailScreen(
    presetId: String,
    viewModel: PresetDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEntryClick: (String, Int) -> Unit = { _, _ -> },
    onNavigateToRegex: (String) -> Unit = { _ -> },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(presetId) { viewModel.load(presetId) }

    // 返回 = 先冲刷草稿再出栈
    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.saveIfDirty()
            onBack()
        }
    }
    // 栈顶门：非栈顶时禁用 BackHandler，防转场期间手势误触发 saveAndBack
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    PresetDetailContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = saveAndBack,
        onNameChange = viewModel::onNameChange,
        onParamsChange = viewModel::onParamsChange,
        onEntryClick = { entryIndex ->
            // 先落库再进条目编辑器：编辑器重新 getById 取整组聚合，不能读到旧数据
            scope.launch {
                viewModel.saveIfDirty()
                onEntryClick(presetId, entryIndex)
            }
        },
        onNavigateToRegexList = {
            // 先落库再进预设正则页：保持「离开路径统一冲刷」语义一致
            scope.launch {
                viewModel.saveIfDirty()
                onNavigateToRegex(presetId)
            }
        },
        onCreateEntry = viewModel::onCreateEntry,
        onToggleEntry = viewModel::onToggleEntry,
        onMountEntry = viewModel::onMountEntry,
        onUnmountEntry = viewModel::onUnmountEntry,
        onDeleteEntry = viewModel::onDeleteEntry,
        onMoveEntry = viewModel::onMoveEntry,
    )
}
