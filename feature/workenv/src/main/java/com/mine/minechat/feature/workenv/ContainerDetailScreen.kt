package com.mine.minechat.feature.workenv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.feature.workenv.component.ContainerDetailActions
import com.mine.minechat.feature.workenv.component.ContainerDetailCard
import org.koin.androidx.compose.koinViewModel

/**
 * 容器信息页（薄壳，M3 + 用户修正）：列表行点击进入的单容器子页——M2 状态卡页同款内容
 * （五态状态 + 已装六行明细 + 三态动作 + 卸载确认），容器流实时投影（登记被删 → 空态指路返回）。
 */
@Composable
fun ContainerDetailScreen(
    imageId: String,
    onBack: () -> Unit = {},
    viewModel: ContainerDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(imageId) { viewModel.load(imageId) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(uiState.message) {
        uiState.message?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.onMessageShown()
        }
    }
    ContainerDetailScreenContent(
        uiState = uiState,
        snackbarState = snackbarState,
        onBack = onBack,
        onInstallClick = viewModel::onInstallClick,
        onReinstallClick = viewModel::onReinstallClick,
        onUninstallRequest = viewModel::onUninstallRequest,
        onUninstallConfirm = viewModel::onUninstallConfirm,
        onDialogDismiss = viewModel::onDialogDismiss,
    )
}

/** 主件：SettingsPage + 信息卡 + 动作区（null 容器 = 空态）+ 卸载确认弹窗。 */
@Composable
private fun ContainerDetailScreenContent(
    uiState: ContainerDetailUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    onUninstallRequest: () -> Unit,
    onUninstallConfirm: () -> Unit,
    onDialogDismiss: () -> Unit,
) {
    val container = uiState.container
    SettingsPage(
        title = container?.info?.displayName ?: stringResource(R.string.workenv_container_detail_title),
        onBack = onBack,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    ) {
        if (container == null) {
            EmptyStateHint(
                text = stringResource(R.string.workenv_container_missing),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            ContainerDetailCard(state = container)
            ContainerDetailActions(
                status = container.status,
                installing = uiState.installing,
                onInstallClick = onInstallClick,
                onReinstallClick = onReinstallClick,
                onUninstallRequest = onUninstallRequest,
                modifier = Modifier.padding(top = Dimens.spacingM),
            )
        }
    }

    if (uiState.showUninstallDialog) {
        ConfirmDialog(
            title = stringResource(R.string.workenv_linux_uninstall_title),
            message = stringResource(
                R.string.workenv_linux_uninstall_message,
                container?.info?.displayName ?: "",
            ),
            confirmLabel = stringResource(R.string.workenv_linux_uninstall),
            onDismiss = onDialogDismiss,
            onConfirm = onUninstallConfirm,
            confirmColor = MaterialTheme.colorScheme.error,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerDetailScreenNotInstalledPreview() {
    MineChatTheme {
        ContainerDetailScreenContent(
            uiState = ContainerDetailUiState(
                container = ContainerState(
                    info = ContainerInfo(
                        imageId = "custom-1",
                        displayName = "my-rootfs",
                        url = "https://example.com/my-rootfs.tar.gz",
                        sha256 = "",
                    ),
                    status = LinuxEnvStatus.NotInstalled,
                ),
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onInstallClick = {},
            onReinstallClick = {},
            onUninstallRequest = {},
            onUninstallConfirm = {},
            onDialogDismiss = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerDetailScreenInstalledPreview() {
    MineChatTheme {
        ContainerDetailScreenContent(
            uiState = ContainerDetailUiState(
                container = ContainerState(
                    info = ContainerInfo(
                        imageId = "alpine-3.24.2-aarch64",
                        displayName = "Alpine Linux 3.24.2（aarch64）",
                        url = "https://dl-cdn.alpinelinux.org/x.tar.gz",
                        sha256 = "9bf70a7f",
                        builtin = true,
                    ),
                    status = LinuxEnvStatus.Installed(
                        RootfsImageInfo(
                            imageId = "alpine-3.24.2-aarch64",
                            displayName = "Alpine Linux 3.24.2（aarch64）",
                            version = "3.24.2",
                            abi = "aarch64",
                        ),
                    ),
                ),
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onInstallClick = {},
            onReinstallClick = {},
            onUninstallRequest = {},
            onUninstallConfirm = {},
            onDialogDismiss = {},
        )
    }
}
