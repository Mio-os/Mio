package com.mine.minechat.feature.workenv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarHost
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.rememberAppSnackbarState
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.feature.workenv.component.ContainerList
import com.mine.minechat.feature.workenv.component.ContainerPageOverlays
import org.koin.androidx.compose.koinViewModel

/**
 * 容器列表页（薄壳，M3方案 §3.5）：注入 + 收集 + snackbar 一次性消费，UI 在 [LinuxEnvScreenContent]。
 * 入口 = 工作环境列表页顶栏容器图标；右上 + = 添加容器（登记 + 自动安装一条龙）。
 * 列表默认空（登记表空）；行 = 容器卡片（EntityCard），三点 = 动作弹层（装/重装/卸载/删登记）。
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
        onAddClick = viewModel::onAddClick,
        onAddUrlChange = viewModel::onAddUrlChange,
        onAddSha256Change = viewModel::onAddSha256Change,
        onAddConfirm = viewModel::onAddConfirm,
        onAddDismiss = viewModel::onAddDismiss,
        onInstallClick = viewModel::onInstallClick,
        onReinstallClick = viewModel::onReinstallClick,
        onUninstallRequest = viewModel::onUninstallRequest,
        onRemoveRequest = viewModel::onRemoveRequest,
        onConfirmYes = viewModel::onConfirmYes,
        onConfirmDismiss = viewModel::onConfirmDismiss,
    )
}

/** 主件：SettingsPage 骨架 + 顶栏加号 + 列表体 + 弹层挂载（列表体/弹层拆 component 守 200 行门）。 */
@Composable
private fun LinuxEnvScreenContent(
    uiState: LinuxEnvUiState,
    snackbarState: AppSnackbarState,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onAddUrlChange: (String) -> Unit,
    onAddSha256Change: (String) -> Unit,
    onAddConfirm: () -> Unit,
    onAddDismiss: () -> Unit,
    onInstallClick: (String) -> Unit,
    onReinstallClick: (String) -> Unit,
    onUninstallRequest: (ContainerInfo) -> Unit,
    onRemoveRequest: (ContainerInfo) -> Unit,
    onConfirmYes: () -> Unit,
    onConfirmDismiss: () -> Unit,
) {
    var menuFor by remember { mutableStateOf<ContainerState?>(null) }
    SettingsPage(
        title = stringResource(R.string.workenv_linux_title),
        onBack = onBack,
        snackbarHost = { AppSnackbarHost(snackbarState) },
        topBarActions = {
            IconButton(onClick = onAddClick) {
                Icon(AppIcons.Add, contentDescription = stringResource(R.string.workenv_container_add_title))
            }
        },
        contentScrollable = uiState.containers.isNotEmpty(),
    ) {
        ContainerList(
            containers = uiState.containers,
            busyIds = uiState.busyIds,
            onInstallClick = onInstallClick,
            onMore = { menuFor = it },
        )
    }
    ContainerPageOverlays(
        uiState = uiState,
        menuFor = menuFor,
        onMenuDismiss = { menuFor = null },
        onInstallClick = onInstallClick,
        onReinstallClick = onReinstallClick,
        onUninstallRequest = onUninstallRequest,
        onRemoveRequest = onRemoveRequest,
        onAddUrlChange = onAddUrlChange,
        onAddSha256Change = onAddSha256Change,
        onAddConfirm = onAddConfirm,
        onAddDismiss = onAddDismiss,
        onConfirmYes = onConfirmYes,
        onConfirmDismiss = onConfirmDismiss,
    )
}

/** 预览共享假数据。 */
private fun previewState(containers: List<ContainerState>) = LinuxEnvUiState(containers = containers)

@Preview(showBackground = true)
@Composable
private fun LinuxEnvScreenEmptyPreview() {
    MineChatTheme {
        LinuxEnvScreenContent(
            uiState = previewState(emptyList()),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onAddClick = {},
            onAddUrlChange = {},
            onAddSha256Change = {},
            onAddConfirm = {},
            onAddDismiss = {},
            onInstallClick = {},
            onReinstallClick = {},
            onUninstallRequest = {},
            onRemoveRequest = {},
            onConfirmYes = {},
            onConfirmDismiss = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LinuxEnvScreenListPreview() {
    MineChatTheme {
        LinuxEnvScreenContent(
            uiState = previewState(
                listOf(
                    ContainerState(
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
                    ContainerState(
                        info = ContainerInfo(
                            imageId = "custom-1",
                            displayName = "my-rootfs",
                            url = "https://example.com/my-rootfs.tar.gz",
                            sha256 = "",
                        ),
                        status = LinuxEnvStatus.Downloading(42),
                    ),
                ),
            ),
            snackbarState = rememberAppSnackbarState(),
            onBack = {},
            onAddClick = {},
            onAddUrlChange = {},
            onAddSha256Change = {},
            onAddConfirm = {},
            onAddDismiss = {},
            onInstallClick = {},
            onReinstallClick = {},
            onUninstallRequest = {},
            onRemoveRequest = {},
            onConfirmYes = {},
            onConfirmDismiss = {},
        )
    }
}
