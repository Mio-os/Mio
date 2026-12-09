package com.mine.mio.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.feature.workenv.R
import com.mine.mio.feature.workenv.WorkEnvUiState

// Android 专属全局共享 Linux 容器工具链卡（置于工作环境列表页顶部；Linux/Windows 宿主机自动隐藏）。
// 安装后供全部工作区与日常模式共享，不会改动任何工作目录。
@Composable
internal fun WorkEnvGlobalContainerCard(
    uiState: WorkEnvUiState,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        CardGroup(title = { Text(stringResource(R.string.workenv_global_container_section)) }) {
            item(
                onClick = if (uiState.containerReady) null else onInstallClick,
                onLongClick = if (uiState.containerReady) onReinstallClick else null,
                headlineContent = { Text(stringResource(R.string.workenv_global_container_title)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(
                                if (uiState.containerReady) R.string.workenv_global_container_ready_hint
                                else R.string.workenv_global_container_hint,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                        when {
                            uiState.containerInstalling -> ContainerProgressBody(uiState.containerStatus)
                            uiState.containerReady -> WideCapsule(
                                text = (uiState.containerStatus as? LinuxEnvStatus.Installed)?.image?.displayName,
                                noneText = stringResource(R.string.workenv_config_none),
                                leadingIcon = AppIcons.Workenv_Shell,
                            )
                            else -> WideCapsule(
                                text = null,
                                noneText = stringResource(R.string.workenv_config_not_created),
                                leadingIcon = AppIcons.Workenv_Shell,
                            )
                        }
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
            if (uiState.containerReady && uiState.containerPath.isNotBlank()) {
                item(
                    headlineContent = { Text(stringResource(R.string.workenv_config_path_label)) },
                    supportingContent = {
                        WideCapsule(
                            text = uiState.containerPath,
                            noneText = stringResource(R.string.workenv_config_not_created),
                            leadingIcon = AppIcons.Settings_WorkEnv,
                        )
                    },
                )
            }
        }
        uiState.containerError?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }
    }
}

@Composable
private fun ContainerProgressBody(status: LinuxEnvStatus) {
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
