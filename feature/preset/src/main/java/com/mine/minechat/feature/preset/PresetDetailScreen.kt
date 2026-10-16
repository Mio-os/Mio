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

/**
 * 预设详情页：「条目 / 模板 / 参数 / 配置」四页签（对齐 MR PresetDetailScreen，
 * 配置页签为产品裁剪版：仅预设正则脚本入口 + 压缩系统消息）。骨架已拆
 * [PresetDetailContent]（守 200 行软上限），本文件只持注入 / 冲刷时机 / 页签选中态。
 * 全部改动驻内存草稿，无保存按钮——任何离开路径（系统返回 / 顶栏返回 /
 * 进条目编辑 / 进预设正则页）前统一冲刷落库（saveIfDirty，dirty 判断在 VM 内）。
 */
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
    // 栈顶门（2026-10-16 手势被吞根治）：本页有 push 子页入口（进条目编辑 / 预设正则页），
    // 转场期间手势被无条件 enabled 的 BackHandler 吞掉会误触发 saveAndBack（pop 刚
    // push 的子页）——以 [LocalNavForeground] 加门，非栈顶时禁用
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
