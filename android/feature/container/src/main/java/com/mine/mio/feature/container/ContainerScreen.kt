package com.mine.mio.feature.container

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerStats
import com.mine.mio.feature.container.component.ContainerActionSheet
import com.mine.mio.feature.container.component.ContainerListDialogs
import org.koin.androidx.compose.koinViewModel

// 工作环境列表页（薄壳）：管理独立容器与工具链环境。
@Composable
fun ContainerScreen(
    viewModel: ContainerViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onContainerClick: (Container) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(viewModel, snackbar) { viewModel.events.collect { snackbar.show(it) } }
    ContainerScreenContent(
        uiState = uiState,
        onBack = onBack,
        onContainerClick = onContainerClick,
        onCreateClick = viewModel::onCreateClick,
        onCreateNameChange = viewModel::onCreateNameChange,
        onDialogDismiss = viewModel::onDialogDismiss,
        onCreateConfirm = viewModel::onCreateConfirm,
        onDeleteRequest = viewModel::onDeleteRequest,
        onDeleteConfirm = viewModel::onDeleteConfirm,
    )
}

@Composable
private fun ContainerScreenContent(
    uiState: ContainerUiState,
    onBack: () -> Unit,
    onContainerClick: (Container) -> Unit,
    onCreateClick: () -> Unit,
    onCreateNameChange: (String) -> Unit,
    onDialogDismiss: () -> Unit,
    onCreateConfirm: () -> Unit,
    onDeleteRequest: (ContainerSummary) -> Unit,
    onDeleteConfirm: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<ContainerSummary?>(null) }
    val hasScrollableContent = !uiState.loaded || uiState.summaries.isNotEmpty()
    SettingsPage(
        title = stringResource(R.string.container_title),
        onBack = onBack,
        topBarActions = {
            if (uiState.supportsContainer) {
                MioIconButton(onClick = onCreateClick) {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                        contentDescription = stringResource(R.string.container_create_title),
                    )
                }
            }
        },
        contentScrollable = hasScrollableContent,
    ) {
        ContainerList(
            summaries = uiState.summaries,
            loaded = uiState.loaded,
            supportsContainer = uiState.supportsContainer,
            onContainerClick = onContainerClick,
            onMoreClick = { menuFor = it },
        )
    }

    menuFor?.let { target ->
        ContainerActionSheet(
            summary = target,
            onDelete = {
                onDeleteRequest(target)
                menuFor = null
            },
            onDismiss = { menuFor = null },
        )
    }
    ContainerListDialogs(
        uiState = uiState,
        onCreateNameChange = onCreateNameChange,
        onDialogDismiss = onDialogDismiss,
        onCreateConfirm = onCreateConfirm,
        onDeleteConfirm = onDeleteConfirm,
    )
}

@Composable
private fun ContainerList(
    summaries: List<ContainerSummary>,
    loaded: Boolean,
    supportsContainer: Boolean,
    onContainerClick: (Container) -> Unit,
    onMoreClick: (ContainerSummary) -> Unit,
) {
    LoadableListContent(
        loaded = loaded,
        isEmpty = summaries.isEmpty(),
        emptyText = stringResource(
            if (supportsContainer) R.string.container_empty else R.string.container_unsupported_node,
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
            if (!supportsContainer) {
                Text(
                    text = stringResource(R.string.container_unsupported_node),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.textColors.secondary,
                )
            }
            summaries.forEach { summary ->
                val subtitle = if (supportsContainer) {
                    containerStatusText(summary.containerStatus)
                } else if (summary.statsLoaded) {
                    stringResource(
                        R.string.container_summary,
                        summary.stats.fileCount,
                        formatFileSize(summary.stats.totalBytes),
                    )
                } else {
                    stringResource(R.string.container_summary_loading)
                }
                EntityCard(
                    title = summary.container.name,
                    subtitle = subtitle,
                    onClick = { onContainerClick(summary.container) },
                    onMore = { onMoreClick(summary) },
                )
            }
        }
    }
}

@Composable
internal fun containerStatusText(status: ContainerRuntimeStatus): String = when (status) {
    is ContainerRuntimeStatus.Installed -> status.image.displayName
    ContainerRuntimeStatus.NotInstalled -> stringResource(R.string.container_config_not_created)
    is ContainerRuntimeStatus.Downloading -> if (status.percent >= 0) {
        stringResource(R.string.container_config_downloading, status.percent)
    } else {
        stringResource(R.string.container_config_downloading_indeterminate)
    }
    is ContainerRuntimeStatus.Extracting -> stringResource(R.string.container_config_extracting, status.entries)
    is ContainerRuntimeStatus.Broken -> stringResource(R.string.container_config_broken, status.reason)
}

@Preview(showBackground = true)
@Composable
private fun ContainerScreenEmptyPreview() {
    MioTheme {
        ContainerScreenContent(
            uiState = ContainerUiState(),
            onBack = {},
            onContainerClick = {},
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
private fun ContainerScreenListPreview() {
    MioTheme {
        ContainerScreenContent(
            uiState = ContainerUiState(
                supportsContainer = true,
                summaries = listOf(
                    ContainerSummary(
                        container = Container(id = "env1", name = "Python 容器"),
                        containerStatus = ContainerRuntimeStatus.Installed(
                            RootfsImageInfo("alpine-3.24", "Alpine Linux 3.24（aarch64）", "3.24", "aarch64"),
                        ),
                    ),
                    ContainerSummary(
                        container = Container(id = "env2", name = "Node 容器"),
                        containerStatus = ContainerRuntimeStatus.NotInstalled,
                    ),
                ),
            ),
            onBack = {},
            onContainerClick = {},
            onCreateClick = {},
            onCreateNameChange = {},
            onDialogDismiss = {},
            onCreateConfirm = {},
            onDeleteRequest = {},
            onDeleteConfirm = {},
        )
    }
}
