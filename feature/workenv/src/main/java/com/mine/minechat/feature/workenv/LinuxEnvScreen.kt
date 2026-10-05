package com.mine.minechat.feature.workenv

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
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.feature.workenv.component.LinuxEnvActions
import com.mine.minechat.feature.workenv.component.LinuxEnvStatusCard
import org.koin.androidx.compose.koinViewModel

/**
 * Linux 环境管理页（薄壳，M2方案 §3.7）：注入 + 收集 + snackbar 一次性消费，UI 在 [LinuxEnvScreenContent]。
 * 入口 = 工作环境列表页顶栏第二图标；安装/重装/卸载全走仓库状态机流，页面零本地状态机。
 */
@Composable
fun LinuxEnvScreen(
    onBack: () -> Unit = {},
    viewModel: LinuxEnvViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    LaunchedEffect(uiState.message) {
        uiState.message?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.onMessageShown()
        }
    }
    LinuxEnvScreenContent(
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

/** 主件：SettingsPage 骨架 + 状态卡 + 动作区（进度/三态钮/说明）+ 卸载确认弹窗。 */
@Composable
private fun LinuxEnvScreenContent(
    uiState: LinuxEnvUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    onUninstallRequest: () -> Unit,
    onUninstallConfirm: () -> Unit,
    onDialogDismiss: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.workenv_linux_title),
        onBack = onBack,
        snackbarHost = { AppSnackbarHost(snackbarState) },
    ) {
        LinuxEnvStatusCard(status = uiState.status)
        LinuxEnvActions(
            status = uiState.status,
            installing = uiState.installing,
            onInstallClick = onInstallClick,
            onReinstallClick = onReinstallClick,
            onUninstallRequest = onUninstallRequest,
            modifier = Modifier.padding(top = Dimens.spacingM),
        )
    }

    if (uiState.showUninstallDialog) {
        ConfirmDialog(
            title = stringResource(R.string.workenv_linux_uninstall_title),
            message = stringResource(R.string.workenv_linux_uninstall_message),
            confirmLabel = stringResource(R.string.workenv_linux_uninstall),
            onDismiss = onDialogDismiss,
            onConfirm = onUninstallConfirm,
            confirmColor = MaterialTheme.colorScheme.error,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LinuxEnvScreenNotInstalledPreview() {
    MineChatTheme {
        LinuxEnvScreenContent(
            uiState = LinuxEnvUiState(),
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
private fun LinuxEnvScreenInstalledPreview() {
    MineChatTheme {
        LinuxEnvScreenContent(
            uiState = LinuxEnvUiState(
                status = LinuxEnvStatus.Installed(
                    RootfsImageInfo(
                        imageId = "alpine-3.20.3-aarch64",
                        displayName = "Alpine",
                        version = "3.20.3",
                        abi = "aarch64",
                        sha256 = "a1b2c3d4e5f6".padEnd(64, '0'),
                        sizeBytes = 78 * 1024 * 1024L,
                        installedAt = System.currentTimeMillis(),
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
