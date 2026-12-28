package com.mine.mio.feature.workenv.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioLinearProgressIndicator
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvDetailUiState
import com.mine.mio.feature.workenv.containerStatusText

// 工作环境详情「配置」页签：名称 + 独立 Linux 容器（点击安装 / 长按重装）+ 容器路径。
// 不含工作区目录、不含工作区拓展、不含工作区记忆（工作区归侧边栏独立管理）。
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WorkEnvConfigTab(
    uiState: WorkEnvDetailUiState,
    onNameChange: (String) -> Unit,
    onInstallClick: () -> Unit = {},
    onReinstallClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val iconPack = LocalMioIconPack.current
    val topInset = LocalSettingsTabsTopInset.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = topInset + Dimens.spacingM, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        val supportsContainer = uiState.capability?.supportsContainer != false
        CardGroup(
            title = {
                Text(
                    stringResource(
                        if (supportsContainer) R.string.workenv_config_section else R.string.workenv_title,
                    ),
                )
            },
        ) {
            item(
                headlineContent = { Text(stringResource(R.string.workenv_name_label)) },
                supportingContent = {
                    EditorTextField(
                        label = stringResource(R.string.workenv_name_label),
                        value = uiState.name,
                        onValueChange = onNameChange,
                    )
                },
            )
            if (supportsContainer) {
                item(
                    headlineContent = { Text(stringResource(R.string.workenv_config_container_status)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                            val capsuleModifier = Modifier.combinedClickable(
                                enabled = !uiState.containerBusy && !uiState.containerInstalling,
                                onClick = { if (!uiState.containerReady) onInstallClick() },
                                onLongClick = { if (uiState.containerReady) onReinstallClick() else onInstallClick() },
                            )
                            WideCapsule(
                                text = if (uiState.containerStatus is LinuxEnvStatus.NotInstalled) {
                                    null
                                } else {
                                    containerStatusText(uiState.containerStatus)
                                },
                                noneText = stringResource(R.string.workenv_config_install),
                                leadingIcon = iconPack.resolve(MioIconKey.Shell),
                                modifier = capsuleModifier,
                            )
                            if (uiState.containerInstalling) {
                                val status = uiState.containerStatus
                                if (status is LinuxEnvStatus.Downloading && status.percent in 0..100) {
                                    MioLinearProgressIndicator(
                                        progress = { status.percent / 100f },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    MioLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                            val hintText = when {
                                !uiState.containerError.isNullOrBlank() -> uiState.containerError
                                uiState.containerReady -> stringResource(R.string.workenv_container_ready_hint)
                                else -> stringResource(R.string.workenv_container_install_hint)
                            }
                            Text(
                                text = hintText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!uiState.containerError.isNullOrBlank()) {
                                    MaterialTheme.textColors.danger
                                } else {
                                    MaterialTheme.textColors.secondary
                                },
                            )
                        }
                    },
                )
                item(
                    headlineContent = { Text(stringResource(R.string.workenv_config_path_label)) },
                    supportingContent = {
                        WideCapsule(
                            text = uiState.containerPath.takeIf { it.isNotBlank() && it != "-" },
                            noneText = stringResource(R.string.workenv_config_not_created),
                            leadingIcon = iconPack.resolve(MioIconKey.SettingsWorkEnv),
                        )
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvConfigTabPreview() {
    MioTheme {
        WorkEnvConfigTab(
            uiState = WorkEnvDetailUiState(
                envId = "env-1",
                name = "Python 容器",
                containerStatus = LinuxEnvStatus.Installed(
                    RootfsImageInfo("alpine-3.24", "Alpine Linux 3.24（aarch64）", "3.24", "aarch64"),
                ),
                containerPath = "/data/user/0/com.mine.mio/files/workenv/envs/env-1/rootfs",
            ),
            onNameChange = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
