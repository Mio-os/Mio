package com.mine.minechat.feature.workenv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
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
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WorkEnv
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.feature.workenv.component.WorkEnvActionSheet
import com.mine.minechat.feature.workenv.component.WorkEnvListDialogs
import org.koin.androidx.compose.koinViewModel

/**
 * 工作环境列表页（薄壳）：注入 + 收集 + 转交，UI 在 [WorkEnvScreenContent]。
 * 顶栏 = 容器图标 + 加号**最右**（M3-D2 图标互换）；容器图标 → 容器列表页；加号 → 起名创建；
 * 卡片三点 → 动作弹层（删除转确认弹窗，EntityActionSheet 全项目唯一标准——2026-10-07 用户拍板收编直连捷径）。
 */
@Composable
fun WorkEnvScreen(
    viewModel: WorkEnvViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onWorkEnvClick: (String) -> Unit = {},
    onLinuxEnvClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    WorkEnvScreenContent(
        uiState = uiState,
        onBack = onBack,
        onWorkEnvClick = onWorkEnvClick,
        onLinuxEnvClick = onLinuxEnvClick,
        onCreateClick = viewModel::onCreateClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

/** 主件：SettingsPage 骨架 + 顶栏双钮（创建 / Linux 环境）+ 列表体 + 两弹窗（拆 [WorkEnvListDialogs]）。 */
@Composable
private fun WorkEnvScreenContent(
    uiState: WorkEnvUiState,
    onBack: () -> Unit,
    onWorkEnvClick: (String) -> Unit,
    onLinuxEnvClick: () -> Unit,
    onCreateClick: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (WorkEnvSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<WorkEnvSummary?>(null) }
    SettingsPage(
        title = stringResource(R.string.workenv_title),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onLinuxEnvClick) {
                Icon(
                    imageVector = AppIcons.Workenv_Linux,
                    contentDescription = stringResource(R.string.workenv_linux_title),
                )
            }
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.workenv_create_title),
                )
            }
        },
        contentScrollable = uiState.summaries.isNotEmpty(),
    ) {
        WorkEnvList(
            summaries = uiState.summaries,
            onWorkEnvClick = onWorkEnvClick,
            onMoreClick = { menuFor = it },
        )
    }

    menuFor?.let { target ->
        WorkEnvActionSheet(
            summary = target,
            onDelete = {
                onDeleteRequest(target)
                menuFor = null
            },
            onDismiss = { menuFor = null },
        )
    }
    WorkEnvListDialogs(
        uiState = uiState,
        onCreateNameChange = onCreateNameChange,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
    )
}

/** 列表体：空态 EmptyStateHint 双轴居中 / 工作区卡片列（副题 = 「N 个文件 · 大小」，三点转动作弹层）。 */
@Composable
private fun WorkEnvList(
    summaries: List<WorkEnvSummary>,
    onWorkEnvClick: (String) -> Unit,
    onMoreClick: (WorkEnvSummary) -> Unit,
) {
    if (summaries.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.workenv_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            summaries.forEach { summary ->
                EntityCard(
                    title = summary.workEnv.name,
                    // 体量未算完先占位（卡片先出，stats 算完只换副题）——2026-10-26 用户令 A
                    subtitle = if (summary.statsLoaded) {
                        stringResource(
                            R.string.workenv_summary,
                            summary.stats.fileCount,
                            formatWorkEnvBytes(summary.stats.totalBytes),
                        )
                    } else {
                        stringResource(R.string.workenv_summary_loading)
                    },
                    onClick = { onWorkEnvClick(summary.workEnv.id) },
                    onMore = { onMoreClick(summary) },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvScreenEmptyPreview() {
    MineChatTheme {
        WorkEnvScreenContent(
            uiState = WorkEnvUiState(),
            onBack = {},
            onWorkEnvClick = {},
            onLinuxEnvClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvScreenListPreview() {
    MineChatTheme {
        WorkEnvScreenContent(
            uiState = WorkEnvUiState(
                summaries = listOf(
                    WorkEnvSummary(
                        workEnv = WorkEnv(id = "env1", name = "测试区"),
                        stats = WorkEnvStats(fileCount = 3, totalBytes = 45 * 1024),
                    ),
                    WorkEnvSummary(
                        workEnv = WorkEnv(id = "env2", name = "剧本素材"),
                        stats = WorkEnvStats(fileCount = 12, totalBytes = 3 * 1024 * 1024),
                    ),
                ),
            ),
            onBack = {},
            onWorkEnvClick = {},
            onLinuxEnvClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
