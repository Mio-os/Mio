package com.mine.minechat.feature.preset

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.preset.component.EntryActivationTab
import com.mine.minechat.feature.preset.component.EntryBasicTab
import com.mine.minechat.feature.preset.component.ReadOnlyBanner
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

/**
 * 预设条目编辑页：套 [SettingsTabsPage] 骨架（键盘 inset 由骨架统一消费）+
 * 「基础 / 激活」两分段页签（触发器/禁止覆盖管线不消费 → 不露出，见 [PresetEntryUiState]）。
 * 无保存按钮——返回（顶栏 / 系统手势）即把草稿无条件落库后出栈；
 * marker 条目全字段只读 + 顶部横幅（保存在 VM 内整体跳过）。
 * 2026-09-26 ④ A批拆包：PresetEntryContent 超 1 行——缺失态提示拆出 EntryMissingHint。
 */
@Composable
fun PresetEntryScreen(
    presetId: String,
    entryIndex: Int,
    viewModel: PresetEntryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(presetId, entryIndex) { viewModel.load(presetId, entryIndex) }

    val saveAndBack: () -> Unit = {
        scope.launch {
            viewModel.save()
            onBack()
        }
    }
    // 栈顶门（2026-10-16 手势被吞根治）：push 子页转场期间本页仍组合中，手势会被无条件
    // enabled 的 BackHandler 抢去吞掉——以 [LocalNavForeground] 加门，非栈顶时禁用
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    PresetEntryContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = saveAndBack,
        onNameChange = viewModel::onNameChange,
        onContentChange = viewModel::onContentChange,
        onRoleChange = viewModel::onRoleChange,
        onPositionChange = viewModel::onPositionChange,
        onDepthTextChange = viewModel::onDepthTextChange,
        onOrderTextChange = viewModel::onOrderTextChange,
    )
}

@Composable
private fun PresetEntryContent(
    uiState: PresetEntryUiState,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onRoleChange: (String) -> Unit,
    onPositionChange: (Int) -> Unit,
    onDepthTextChange: (String) -> Unit,
    onOrderTextChange: (String) -> Unit,
) {
    SettingsTabsPage(
        title = uiState.name.ifBlank { stringResource(R.string.preset_entry_title) },
        tabs = listOf(
            stringResource(R.string.preset_entry_tab_basic),
            stringResource(R.string.preset_entry_tab_activation),
        ),
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        onBack = onBack,
        horizontalPadding = true,
    ) { animatedTab ->
        if (uiState.loaded && !uiState.exists) {
            EntryMissingHint()
        } else {
            if (uiState.marker) {
                ReadOnlyBanner(modifier = Modifier.padding(bottom = Dimens.spacingM))
            }
            when (animatedTab) {
                0 -> EntryBasicTab(
                    uiState = uiState,
                    onNameChange = onNameChange,
                    onContentChange = onContentChange,
                    modifier = Modifier.weight(1f),
                )
                else -> EntryActivationTab(
                    uiState = uiState,
                    onRoleChange = onRoleChange,
                    onPositionChange = onPositionChange,
                    onDepthTextChange = onDepthTextChange,
                    onOrderTextChange = onOrderTextChange,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 条目缺失提示：居中灰字（2026-09-26 ④ A批拆包自 PresetEntryContent）。 */
@Composable
private fun EntryMissingHint() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.preset_entry_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetEntryScreenPreview() {
    MineChatTheme {
        PresetEntryContent(
            uiState = PresetEntryUiState(
                loaded = true,
                exists = true,
                identifier = "jailbreak",
                marker = true,
                name = "越狱",
                content = "在此写入越狱提示词……",
            ),
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
            onNameChange = {},
            onContentChange = {},
            onRoleChange = {},
            onPositionChange = {},
            onDepthTextChange = {},
            onOrderTextChange = {},
        )
    }
}
