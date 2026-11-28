package com.mine.mio.feature.regex

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SwipeDeleteCard
import com.mine.mio.core.designsystem.component.editorSwitchColors
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript
import com.mine.mio.feature.regex.R
import com.mine.mio.feature.regex.component.RegexCreateDialogHost
import com.mine.mio.feature.regex.component.regexSummary
import org.koin.androidx.compose.koinViewModel

// 正则脚本列表页：组详情 / 助手级 / 预设级 / 全局库四入口共用；卡片左滑删除、Switch 启停
@Composable
fun RegexScreen(
    ownerAssistantId: String? = null,
    presetId: String? = null,
    groupId: String? = null,
    viewModel: RegexViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onScriptClick: (RegexScript) -> Unit = {},
) {
    LaunchedEffect(ownerAssistantId, presetId, groupId) {
        viewModel.load(ownerAssistantId, presetId, groupId)
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateDialog by remember { mutableStateOf(false) }

    RegexScreenContent(
        uiState = uiState,
        onBack = onBack,
        onCreateClick = { showCreateDialog = true },
        onScriptClick = onScriptClick,
        onToggleDisabled = viewModel::onToggleDisabled,
        onDelete = viewModel::onDelete,
    )

    // 名称草稿与文件选择器由 Host 自持，Screen 只持布尔
    RegexCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = { name -> viewModel.onCreate(name) { onScriptClick(it) } },
        onImport = { root, fallbackName -> viewModel.onImport(root, fallbackName) },
    )
}

// 脚本列表页无状态骨架：SettingsPage 挂载 + 私有 LazyColumn 子件；内容区自持滚动故骨架关纵滚
@Composable
private fun RegexScreenContent(
    uiState: RegexUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onScriptClick: (RegexScript) -> Unit,
    onToggleDisabled: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    SettingsPage(
        // 标题按 level 分四入口
        title = when (uiState.level) {
            RegexLevel.ASSISTANT -> stringResource(R.string.regex_title_assistant)
            RegexLevel.PRESET -> stringResource(R.string.regex_title_preset)
            RegexLevel.GROUP -> uiState.groupName.ifBlank { stringResource(R.string.regex_title) }
            RegexLevel.GLOBAL -> stringResource(R.string.regex_title)
        },
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.regex_create),
                )
            }
        },
        contentScrollable = false,
    ) {
        if (!uiState.loaded) {
            com.mine.mio.core.designsystem.component.EntityCardSkeletonList()
        } else if (uiState.scripts.isEmpty()) {
            // 空态文案按 level 区分
            EmptyStateHint(
                text = stringResource(
                    when (uiState.level) {
                        RegexLevel.ASSISTANT -> R.string.regex_empty_assistant
                        RegexLevel.PRESET -> R.string.regex_empty_preset
                        RegexLevel.GROUP, RegexLevel.GLOBAL -> R.string.regex_empty
                    },
                ),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            RegexScriptList(
                scripts = uiState.scripts,
                onScriptClick = onScriptClick,
                onToggleDisabled = onToggleDisabled,
                onDelete = onDelete,
            )
        }
    }
}

// 脚本卡片 LazyColumn（左滑删除 + 启停 Switch）
@Composable
private fun RegexScriptList(
    scripts: List<RegexScript>,
    onScriptClick: (RegexScript) -> Unit,
    onToggleDisabled: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + Dimens.spacingS),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(scripts, key = { it.id }) { script ->
            SwipeDeleteCard(onDelete = { onDelete(script.id) }) {
                EntityCard(
                    title = script.name.ifBlank { script.findRegex },
                    subtitle = regexSummary(script),
                    onClick = { onScriptClick(script) },
                    trailing = {
                        Switch(
                            checked = !script.disabled,
                            onCheckedChange = { onToggleDisabled(script.id) },
                            colors = editorSwitchColors(),
                        )
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RegexScreenPreview() {
    MioTheme {
        RegexScreenContent(
            uiState = RegexUiState(
                scripts = listOf(
                    RegexScript(
                        id = "r1",
                        name = "去思维链",
                        findRegex = "<think>.*?</think>",
                        placement = listOf(RegexPlacement.AI_OUTPUT),
                    ),
                    RegexScript(
                        id = "r2",
                        name = "宏展开",
                        findRegex = "\\{\\{user\\}\\}",
                        placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.WORLD_INFO),
                        substituteRegex = true,
                        disabled = true,
                    ),
                ),
            ),
            onBack = {},
            onCreateClick = {},
            onScriptClick = {},
            onToggleDisabled = {},
            onDelete = {},
        )
    }
}
