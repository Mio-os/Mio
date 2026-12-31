package com.mine.mio.feature.preset

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsTabsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.feature.preset.component.EntryActivationTab
import com.mine.mio.feature.preset.component.EntryBasicTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines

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
    // 首帧兜底（先于 collect）：校验条目序号一致后快照组合期一次种进 VM
    remember(viewModel, fallback, presetId, entryIndex) {
        fallback?.takeIf { it.entryIndex == entryIndex }?.let { viewModel.seed(presetId, entryIndex, it) }
        true
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var exiting by remember { mutableStateOf(false) }

    LaunchedEffect(presetId, entryIndex) { viewModel.load(presetId, entryIndex) }
    LaunchedEffect(viewModel) { viewModel.events.collect { snackbarState.show(it) } }

    val saveAndBack: () -> Unit = {
        if (!exiting) {
            exiting = true
            scope.launch {
                val ok = try {
                    viewModel.save()
                } catch (e: CancellationException) {
                    exiting = false
                    throw e
                }
                if (ok) {
                    onBack()
                } else {
                    exiting = false
                }
            }
        }
    }
    // 栈顶门：转场期间非栈顶时禁用 BackHandler，防手势误吞
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    PresetEntryContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = saveAndBack,
        onDiscard = {
            if (!exiting) {
                exiting = true
                onBack()
            }
        },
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
    onDiscard: () -> Unit = onBack,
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
        topBarActions = {
            if (uiState.errorMessage != null) {
                MioTextButton(onClick = onDiscard) {
                    Text(stringResource(R.string.preset_discard))
                }
            }
        },
    ) { animatedTab ->
        if (uiState.loaded && !uiState.exists) {
            EmptyStateHint(
                text = stringResource(R.string.preset_entry_missing),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            when (animatedTab) {
                0 -> EntryBasicTab(
                    uiState = uiState,
                    onNameChange = onNameChange,
                    onContentChange = onContentChange,
                    modifier = Modifier.weight(1f).padding(horizontal = MaterialTheme.mioBaselines.pageSideInset),
                )
                else -> EntryActivationTab(
                    uiState = uiState,
                    onRoleChange = onRoleChange,
                    onPositionChange = onPositionChange,
                    onDepthTextChange = onDepthTextChange,
                    onOrderTextChange = onOrderTextChange,
                    modifier = Modifier.weight(1f).padding(horizontal = MaterialTheme.mioBaselines.pageSideInset),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PresetEntryScreenPreview() {
    MioTheme {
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
