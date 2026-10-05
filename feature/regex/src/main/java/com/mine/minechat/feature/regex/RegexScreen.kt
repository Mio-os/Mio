package com.mine.minechat.feature.regex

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
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SwipeDeleteCard
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.feature.regex.R
import com.mine.minechat.feature.regex.component.RegexCreateDialogHost
import com.mine.minechat.feature.regex.component.regexSummary
import org.koin.androidx.compose.koinViewModel

/**
 * 正则脚本列表页（组详情 / 助手级 / 预设级三入口共用）：[groupId] 非 null 为某全局
 * 正则组内的脚本（组列表页点入，标题 = 组名），[ownerAssistantId] 非 null 为该助手
 * 私有脚本入口，[presetId] 非 null 为该预设内置脚本入口（预设详情「配置」页签跳入），
 * 皆 null 为遗留全局脚本库入口。右上角 + 弹「添加脚本」弹窗（名称 + 新建 / 导入，
 * 与预设 / 世界书页同款规范）：新建先落库命名空脚本再进编辑器续编，导入解析 ST JSON 落库；
 * 卡片 = 名称 + 摘要 + 启停 Switch，左滑删除。模型无排序字段 → 无拖拽排序。
 */
@Composable
fun RegexScreen(
    ownerAssistantId: String? = null,
    presetId: String? = null,
    groupId: String? = null,
    viewModel: RegexViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onScriptClick: (String) -> Unit = {},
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

    // 名称草稿与文件选择器由 Host 自持（与 PresetScreen 同款），Screen 只持布尔
    RegexCreateDialogHost(
        visible = showCreateDialog,
        onDismiss = { showCreateDialog = false },
        onCreate = { name -> viewModel.onCreate(name) { onScriptClick(it) } },
        onImport = { root, fallbackName -> viewModel.onImport(root, fallbackName) },
    )
}

/**
 * 脚本列表页无状态骨架（2026-09-26 ④ A批拆包）：主件只留 SettingsPage 挂载；
 * 脚本 LazyColumn 内聚为私有子件。
 * 2026-10-02 空态统一批：手搭 Scaffold 迁回 SettingsPage 骨架；`contentScrollable = false`——
 * 内容区自持 LazyColumn（左滑删除卡），骨架关纵滚让高度有界，空态 EmptyStateHint 才能
 * fillMaxSize 双轴居中；折叠联动不受影响（LazyColumn 滚动照样经骨架 nestedScroll 冒泡收顶栏）。
 */
@Composable
private fun RegexScreenContent(
    uiState: RegexUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onScriptClick: (String) -> Unit,
    onToggleDisabled: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    SettingsPage(
        // 标题按 level 分四入口（助手级 / 预设级 / 组名 / 全局库）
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
        if (uiState.scripts.isEmpty()) {
            EmptyStateHint(
                // 空态文案按 level 区分（助手级 / 预设级 / 组·全局共用）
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

/** 脚本卡片 LazyColumn（左滑删除 + 启停 Switch）；左右/底留白由骨架提供，只补顶部一档间距。 */
@Composable
private fun RegexScriptList(
    scripts: List<RegexScript>,
    onScriptClick: (String) -> Unit,
    onToggleDisabled: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = Dimens.spacingS),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(scripts, key = { it.id }) { script ->
            SwipeDeleteCard(onDelete = { onDelete(script.id) }) {
                EntityCard(
                    title = script.name.ifBlank { script.findRegex },
                    subtitle = regexSummary(script),
                    onClick = { onScriptClick(script.id) },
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
    MineChatTheme {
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
