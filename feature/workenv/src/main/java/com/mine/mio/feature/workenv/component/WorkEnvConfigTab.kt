package com.mine.mio.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvDetailUiState

// 工作区详情「配置」页签：名称框 + 容器状态 + 绑定容器两组气泡 + 工作区拓展区。
// 首次点击弹「安装容器」，已有容器长按弹「重装容器」。
@Composable
internal fun WorkEnvConfigTab(
    uiState: WorkEnvDetailUiState,
    onNameChange: (String) -> Unit,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    onMemoryClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    extensionActions: WorkEnvExtensionActions = WorkEnvExtensionActions(),
) {
    val topInset = LocalSettingsTabsTopInset.current
    val supportsContainer = uiState.capability?.supportsContainer ?: true
    Column(
        modifier = modifier
            .fillMaxWidth()
            // 滚动归各 tab 自持；顶/底部留出悬浮顶栏与悬浮药丸避让
            .verticalScroll(rememberScrollState())
            .padding(top = topInset + Dimens.spacingM, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        CardGroup(title = { Text(stringResource(R.string.workenv_config_section)) }) {
            // ⓪ 名称（原设置页签迁入，容器状态上方；单行框不在多行宿主禁令面）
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
                // ① 容器状态 / 容器镜像 / 胶囊 = 镜像展示名
                item(
                    headlineContent = { Text(stringResource(R.string.workenv_config_container_status)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            Text(
                                text = stringResource(R.string.workenv_config_container_info),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.textColors.secondary,
                            )
                            when {
                                // 装中：胶囊位让给进度条
                                uiState.containerInstalling -> ProgressBody(uiState.containerStatus)
                                // 已装：胶囊 = 镜像展示名
                                uiState.containerReady -> WideCapsule(
                                    text = containerImage(uiState.containerStatus),
                                    noneText = stringResource(R.string.workenv_config_none),
                                )
                                // 未创建 / 损坏：按钮占位
                                else -> WideCapsule(
                                    text = null,
                                    noneText = stringResource(R.string.workenv_config_none),
                                )
                            }
                            // 损坏原因单独一行
                            (uiState.containerStatus as? LinuxEnvStatus.Broken)?.let { broken ->
                                Text(
                                    text = stringResource(R.string.workenv_config_broken, broken.reason),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.textColors.danger,
                                )
                            }
                        }
                    },
                )
                // ② 绑定容器 / 容器路径 / 胶囊 = 路径
                item(
                    onClick = if (uiState.containerReady) null else onInstallClick,
                    // 已有容器 ⇒ 长按重装
                    onLongClick = if (uiState.containerReady) onReinstallClick else null,
                    headlineContent = { Text(stringResource(R.string.workenv_config_bind_title)) },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                            Text(
                                text = stringResource(R.string.workenv_config_path_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.textColors.secondary,
                            )
                            WideCapsule(
                                text = uiState.containerPath.takeIf { uiState.containerReady },
                                noneText = stringResource(R.string.workenv_config_not_created),
                            )
                        }
                    },
                )
            }
            item(
                onClick = onMemoryClick,
                leadingContent = {
                    Icon(
                        imageVector = AppIcons.Settings_Memory,
                        contentDescription = null,
                        modifier = Modifier.size(Dimens.iconMedium),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                headlineContent = { Text(stringResource(R.string.workenv_memory_title)) },
                supportingContent = { Text(stringResource(R.string.workenv_memory_desc)) },
            )
        }
        if (supportsContainer) {
            uiState.containerError?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                )
            }
        }
        WorkEnvExtensionSection(
            uiState = uiState,
            actions = extensionActions,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// 容器镜像展示名：直接用 displayName（已含发行版、版本与 ABI）。
private fun containerImage(status: LinuxEnvStatus): String? {
    return (status as? LinuxEnvStatus.Installed)?.image?.displayName
}

// 装中进度（下载定量 / 解压不定量）。
@Composable
private fun ProgressBody(status: LinuxEnvStatus) {
    when (status) {
        is LinuxEnvStatus.Downloading -> {
            if (status.percent >= 0) {
                Text(
                    text = stringResource(R.string.workenv_config_downloading, status.percent),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                )
                LinearProgressIndicator(
                    progress = { status.percent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    text = stringResource(R.string.workenv_config_downloading_indeterminate),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        is LinuxEnvStatus.Extracting -> {
            Text(
                text = stringResource(R.string.workenv_config_extracting, status.entries),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        else -> Unit
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvConfigTabNotCreatedPreview() {
    MioTheme {
        WorkEnvConfigTab(
            uiState = WorkEnvDetailUiState(envId = "env-1", name = "测试工作区"),
            onNameChange = {},
            onInstallClick = {},
            onReinstallClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvConfigTabInstalledPreview() {
    MioTheme {
        WorkEnvConfigTab(
            uiState = WorkEnvDetailUiState(
                envId = "env-1",
                name = "测试工作区",
                containerStatus = LinuxEnvStatus.Installed(
                    image = RootfsImageInfo(
                        imageId = "alpine-3.24.2-aarch64",
                        displayName = "Alpine Linux 3.24.2（aarch64）",
                        version = "3.24.2",
                        abi = "aarch64",
                    ),
                ),
                containerPath = "/data/user/0/com.mine.mio/files/workenv/envs/env-1/rootfs/root",
            ),
            onNameChange = {},
            onInstallClick = {},
            onReinstallClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
