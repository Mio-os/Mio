package com.mine.mio.feature.container.component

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
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.feature.container.R
import com.mine.mio.feature.container.ContainerDetailUiState
import com.mine.mio.feature.container.containerStatusText
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

// 工作环境详情「配置」页签：名称 + 独立 Linux 容器（点击安装 / 长按重装）+ 容器路径。
// 不含工作区目录、不含工作区拓展、不含工作区记忆（工作区归侧边栏独立管理）。
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ContainerConfigTab(
    uiState: ContainerDetailUiState,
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
            .padding(top = topInset + MaterialTheme.mioSpacing.m, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        val supportsContainer = uiState.capability?.supportsContainer != false
        CardGroup(
            title = {
                Text(
                    stringResource(
                        if (supportsContainer) R.string.container_config_section else R.string.container_title,
                    ),
                )
            },
        ) {
            item(
                headlineContent = { Text(stringResource(R.string.container_name_label)) },
                supportingContent = {
                    EditorTextField(
                        label = stringResource(R.string.container_name_label),
                        value = uiState.name,
                        onValueChange = onNameChange,
                    )
                },
            )
            if (supportsContainer) {
                item(
                    headlineContent = { Text(stringResource(R.string.container_config_container_status)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
                            val capsuleModifier = Modifier.combinedClickable(
                                enabled = !uiState.containerBusy && !uiState.containerInstalling,
                                onClick = { if (!uiState.containerReady) onInstallClick() },
                                onLongClick = { if (uiState.containerReady) onReinstallClick() else onInstallClick() },
                            )
                            WideCapsule(
                                text = if (uiState.containerStatus is ContainerRuntimeStatus.NotInstalled) {
                                    null
                                } else {
                                    containerStatusText(uiState.containerStatus)
                                },
                                noneText = stringResource(R.string.container_config_install),
                                leadingIcon = iconPack.resolve(MioIconKey.Shell),
                                modifier = capsuleModifier,
                            )
                            if (uiState.containerInstalling) {
                                val status = uiState.containerStatus
                                if (status is ContainerRuntimeStatus.Downloading && status.percent in 0..100) {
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
                                uiState.containerReady -> stringResource(R.string.container_container_ready_hint)
                                else -> stringResource(R.string.container_container_install_hint)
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
                    headlineContent = { Text(stringResource(R.string.container_config_path_label)) },
                    supportingContent = {
                        WideCapsule(
                            text = uiState.containerPath.takeIf { it.isNotBlank() && it != "-" },
                            noneText = stringResource(R.string.container_config_not_created),
                            leadingIcon = iconPack.resolve(MioIconKey.SettingsContainer),
                        )
                    },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerConfigTabPreview() {
    MioTheme {
        ContainerConfigTab(
            uiState = ContainerDetailUiState(
                envId = "env-1",
                name = "Python 容器",
                containerStatus = ContainerRuntimeStatus.Installed(
                    RootfsImageInfo("alpine-3.24", "Alpine Linux 3.24（aarch64）", "3.24", "aarch64"),
                ),
                containerPath = "/data/user/0/com.mine.mio/files/containers/c-1/rootfs",
            ),
            onNameChange = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
