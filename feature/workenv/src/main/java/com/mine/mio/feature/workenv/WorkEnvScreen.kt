package com.mine.mio.feature.workenv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.LoadableListContent
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.formatFileSize
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.feature.workenv.component.WorkEnvActionSheet
import com.mine.mio.feature.workenv.component.WorkEnvGlobalContainerCard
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
        onOpenDirectoryPicker = viewModel::onOpenDirectoryPicker,
        onBrowseDirectory = viewModel::onBrowseDirectory,
        onSelectCreateHostPath = viewModel::onSelectCreateHostPath,
        onCloseDirectoryPicker = viewModel::onCloseDirectoryPicker,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
        onInstallClick = viewModel::onInstallClick,
        onReinstallClick = viewModel::onReinstallClick,
        onInstallUrlChange = viewModel::onInstallUrlChange,
        onInstallConfirm = viewModel::onInstallConfirm,
    )
}

@Composable
private fun WorkEnvScreenContent(
    uiState: WorkEnvUiState,
    onBack: () -> Unit,
    onWorkEnvClick: (WorkEnv) -> Unit,
    onCreateClick: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onOpenDirectoryPicker: () -> Unit,
    onBrowseDirectory: (String) -> Unit,
    onSelectCreateHostPath: (String) -> Unit,
    onCloseDirectoryPicker: () -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (WorkEnvSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
    onInstallClick: () -> Unit = {},
    onReinstallClick: () -> Unit = {},
    onInstallUrlChange: (String) -> Unit = {},
    onInstallConfirm: () -> Unit = {},
) {
    var menuFor by remember { mutableStateOf<WorkEnvSummary?>(null) }
    val hasScrollableContent = uiState.supportsContainer || !uiState.loaded || uiState.summaries.isNotEmpty()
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
        contentScrollable = hasScrollableContent,
    ) {
        if (uiState.supportsContainer) {
            WorkEnvGlobalContainerCard(
                uiState = uiState,
                onInstallClick = onInstallClick,
                onReinstallClick = onReinstallClick,
            )
        }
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
        onOpenDirectoryPicker = onOpenDirectoryPicker,
        onBrowseDirectory = onBrowseDirectory,
        onSelectCreateHostPath = onSelectCreateHostPath,
        onCloseDirectoryPicker = onCloseDirectoryPicker,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
        onInstallUrlChange = onInstallUrlChange,
        onInstallConfirm = onInstallConfirm,
    )
}

@Composable
private fun WorkEnvList(
    summaries: List<WorkEnvSummary>,
    loaded: Boolean,
    onWorkEnvClick: (WorkEnv) -> Unit,
    onMoreClick: (WorkEnvSummary) -> Unit,
) {
    LoadableListContent(
        loaded = loaded,
        isEmpty = summaries.isEmpty(),
        emptyText = stringResource(R.string.workenv_empty),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            summaries.forEach { summary ->
                val subtitle = when {
                    summary.workEnv.hostPath.isNotBlank() -> summary.workEnv.hostPath
                    summary.statsLoaded -> stringResource(
                        R.string.workenv_summary,
                        summary.stats.fileCount,
                        formatFileSize(summary.stats.totalBytes),
                    )
                    else -> stringResource(R.string.workenv_summary_loading)
                }
                EntityCard(
                    title = summary.workEnv.name,
                    subtitle = subtitle,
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
            onOpenDirectoryPicker = {},
            onBrowseDirectory = {},
            onSelectCreateHostPath = {},
            onCloseDirectoryPicker = {},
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
                supportsContainer = true,
                summaries = listOf(
                    WorkEnvSummary(
                        workEnv = WorkEnv(id = "env1", name = "测试区", hostPath = "/storage/emulated/0/Projects/Demo"),
                        stats = WorkEnvStats(fileCount = 3, totalBytes = 45 * 1024),
                        statsLoaded = true,
                    ),
                    WorkEnvSummary(
                        workEnv = WorkEnv(id = "env2", name = "剧本素材"),
                        stats = WorkEnvStats(fileCount = 12, totalBytes = 3 * 1024 * 1024),
                        statsLoaded = true,
                    ),
                ),
            ),
            onBack = {},
            onWorkEnvClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onOpenDirectoryPicker = {},
            onBrowseDirectory = {},
            onSelectCreateHostPath = {},
            onCloseDirectoryPicker = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
