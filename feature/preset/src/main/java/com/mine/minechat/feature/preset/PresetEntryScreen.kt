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
import androidx.compose.runtime.remember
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
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.feature.preset.component.EntryActivationTab
import com.mine.minechat.feature.preset.component.EntryBasicTab
import com.mine.minechat.feature.preset.component.ReadOnlyBanner
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

// 预设条目编辑页：SettingsTabsPage 骨架 +「基础/激活」页签；返回即落库，marker 条目只读。
// fallback = 详情页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun PresetEntryScreen(
    presetId: String,
    entryIndex: Int,
    fallback: PresetEntry? = null,
    viewModel: PresetEntryViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback, presetId, entryIndex) {
        fallback?.let { viewModel.seed(presetId, entryIndex, it) }
        true
    }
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
    // 栈顶门：转场期间非栈顶时禁用 BackHandler，防手势误吞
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
    ) { animatedTab ->
        if (uiState.loaded && !uiState.exists) {
            EntryMissingHint()
        } else {
            if (uiState.marker) {
                ReadOnlyBanner(
                    // 骨架无框：横幅水平边距自管
                    modifier = Modifier.padding(
                        start = Dimens.pageSideInset,
                        end = Dimens.pageSideInset,
                        bottom = Dimens.spacingM,
                    ),
                )
            }
            when (animatedTab) {
                0 -> EntryBasicTab(
                    uiState = uiState,
                    onNameChange = onNameChange,
                    onContentChange = onContentChange,
                    modifier = Modifier.weight(1f).padding(horizontal = Dimens.pageSideInset),
                )
                else -> EntryActivationTab(
                    uiState = uiState,
                    onRoleChange = onRoleChange,
                    onPositionChange = onPositionChange,
                    onDepthTextChange = onDepthTextChange,
                    onOrderTextChange = onOrderTextChange,
                    modifier = Modifier.weight(1f).padding(horizontal = Dimens.pageSideInset),
                )
            }
        }
    }
}

// 条目缺失提示：居中灰字
@Composable
private fun EntryMissingHint() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.preset_entry_missing),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.textColors.secondary,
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
