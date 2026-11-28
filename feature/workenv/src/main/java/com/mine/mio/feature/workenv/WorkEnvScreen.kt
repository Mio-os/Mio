package com.mine.mio.feature.workenv

import com.mine.mio.core.designsystem.component.formatFileSize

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
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.feature.workenv.component.WorkEnvActionSheet
import com.mine.mio.feature.workenv.component.WorkEnvListDialogs
import org.koin.androidx.compose.koinViewModel

// 工作环境列表页（薄壳）：注入 + 收集 + 转交。
@Composable
fun WorkEnvScreen(
    viewModel: WorkEnvViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onWorkEnvClick: (WorkEnv) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    WorkEnvScreenContent(
        uiState = uiState,
        onBack = onBack,
        onWorkEnvClick = onWorkEnvClick,
        onCreateClick = viewModel::onCreateClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

// 主件：SettingsPage 骨架 + 顶栏创建钮 + 列表体 + 两弹窗。
@Composable
private fun WorkEnvScreenContent(
    uiState: WorkEnvUiState,
    onBack: () -> Unit,
    onWorkEnvClick: (WorkEnv) -> Unit,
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
            IconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.workenv_create_title),
                )
            }
        },
        contentScrollable = !uiState.loaded || uiState.summaries.isNotEmpty(),
    ) {
        WorkEnvList(
            summaries = uiState.summaries,
            loaded = uiState.loaded,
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

// 列表体：空态提示 / 工作区卡片列（副题 = 文件数 · 大小，三点转动作弹层）。
@Composable
private fun WorkEnvList(
    summaries: List<WorkEnvSummary>,
    loaded: Boolean,
    onWorkEnvClick: (WorkEnv) -> Unit,
    onMoreClick: (WorkEnvSummary) -> Unit,
) {
    if (!loaded) {
        com.mine.mio.core.designsystem.component.EntityCardSkeletonList()
    } else if (summaries.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.workenv_empty),
            modifier = Modifier.fillMaxSize(),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            summaries.forEach { summary ->
                EntityCard(
                    title = summary.workEnv.name,
                    // 体量未算完先占位，算完只换副题
                    subtitle = if (summary.statsLoaded) {
                        stringResource(
                            R.string.workenv_summary,
                            summary.stats.fileCount,
                            formatFileSize(summary.stats.totalBytes),
                        )
                    } else {
                        stringResource(R.string.workenv_summary_loading)
                    },
                    onClick = { onWorkEnvClick(summary.workEnv) },
                    onMore = { onMoreClick(summary) },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvScreenEmptyPreview() {
    MioTheme {
        WorkEnvScreenContent(
            uiState = WorkEnvUiState(),
            onBack = {},
            onWorkEnvClick = {},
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
    MioTheme {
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
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
