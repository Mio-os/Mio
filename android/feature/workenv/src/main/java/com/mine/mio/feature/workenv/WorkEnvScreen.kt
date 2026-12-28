package com.mine.mio.feature.workenv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.LoadableListContent
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.formatFileSize
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvStats
import com.mine.mio.feature.workenv.component.WorkEnvActionSheet
import com.mine.mio.feature.workenv.component.WorkEnvListDialogs
import org.koin.androidx.compose.koinViewModel

// 工作环境列表页（薄壳）：管理独立容器与工具链环境。
@Composable
fun WorkEnvScreen(
    viewModel: WorkEnvViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onWorkEnvClick: (WorkEnv) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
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
    val hasScrollableContent = !uiState.loaded || uiState.summaries.isNotEmpty()
    SettingsPage(
        title = stringResource(R.string.workenv_title),
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.workenv_create_title),
                )
            }
        },
        contentScrollable = hasScrollableContent,
    ) {
        WorkEnvList(
            summaries = uiState.summaries,
            loaded = uiState.loaded,
            supportsContainer = uiState.supportsContainer,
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

@Composable
private fun WorkEnvList(
    summaries: List<WorkEnvSummary>,
    loaded: Boolean,
    supportsContainer: Boolean,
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
                val subtitle = if (supportsContainer) {
                    containerStatusText(summary.containerStatus)
                } else if (summary.statsLoaded) {
                    stringResource(
                        R.string.workenv_summary,
                        summary.stats.fileCount,
                        formatFileSize(summary.stats.totalBytes),
                    )
                } else {
                    stringResource(R.string.workenv_summary_loading)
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

@Composable
internal fun containerStatusText(status: LinuxEnvStatus): String = when (status) {
    is LinuxEnvStatus.Installed -> status.image.displayName
    LinuxEnvStatus.NotInstalled -> stringResource(R.string.workenv_config_not_created)
    is LinuxEnvStatus.Downloading -> if (status.percent >= 0) {
        stringResource(R.string.workenv_config_downloading, status.percent)
    } else {
        stringResource(R.string.workenv_config_downloading_indeterminate)
    }
    is LinuxEnvStatus.Extracting -> stringResource(R.string.workenv_config_extracting, status.entries)
    is LinuxEnvStatus.Broken -> stringResource(R.string.workenv_config_broken, status.reason)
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
                supportsContainer = true,
                summaries = listOf(
                    WorkEnvSummary(
                        workEnv = WorkEnv(id = "env1", name = "Python 环境"),
                        containerStatus = LinuxEnvStatus.Installed(
                            RootfsImageInfo("alpine-3.24", "Alpine Linux 3.24（aarch64）", "3.24", "aarch64"),
                        ),
                    ),
                    WorkEnvSummary(
                        workEnv = WorkEnv(id = "env2", name = "Node 环境"),
                        containerStatus = LinuxEnvStatus.NotInstalled,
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
