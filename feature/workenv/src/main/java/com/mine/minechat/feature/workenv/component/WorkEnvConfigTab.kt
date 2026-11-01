package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState

/**
 * 工作区详情「配置」页签（M4 · 容器归工作区）——**样式与全局配置「模型选择」同款**：
 * `CardGroup` 分区 + `CardGroup.item`（标题 + 副标题 + 气泡），气泡一律用公共件 [WideCapsule]。
 *
 * 两个气泡（2026-10-29 用户口述定稿）：
 * 1. **容器状态**（主标题）+ **容器镜像**（副标题）+ 胶囊 = **镜像自身展示名**
 *    （`image.displayName`，如 `Alpine Linux 3.24.2（aarch64）`；不再额外拼接 ABI）；
 *    未创建 ⇒ 胶囊显示「暂无」；装中 ⇒ 胶囊位显示加载条。
 * 2. **绑定容器** + 「容器路径」副标题 + 胶囊 = 容器落盘路径；未创建 =「未创建」。
 *
 * 动作（用户口述）：
 * - **首次点击**（未创建）⇒ 弹「安装容器」输入链接 → 取消 / 开始下载；
 * - **已有容器时再次长按** ⇒ 弹「重装容器」（同一弹窗，标题变更）→ 可改链接 → 开始下载即按新链接重装；
 * - 不再有下方常驻「重装/卸载」区。
 */
@Composable
internal fun WorkEnvConfigTab(
    uiState: WorkEnvDetailUiState,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    modifier: Modifier = Modifier,
    extensionActions: WorkEnvExtensionActions = WorkEnvExtensionActions(),
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // 与设置/文件页签同款：滚动归各 tab 自持（SettingsTabsPage 骨架不提供内容滚动），
            // 底部留出悬浮药丸避让，否则最后一段会被 tab 条压住。
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        CardGroup(title = { Text(stringResource(R.string.workenv_config_section)) }) {
            // ① 容器状态（主标题）/ 容器镜像（副标题）/ 胶囊 = 镜像展示名
            item(
                headlineContent = { Text(stringResource(R.string.workenv_config_container_status)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(R.string.workenv_config_container_info),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        when {
                            // 装中：胶囊位让给进度条（进度比占位文案有用）
                            uiState.containerInstalling -> ProgressBody(uiState.containerStatus)
                            // 已装：胶囊 = 镜像自身展示名（不再拼 ABI）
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
                        // 损坏原因单独一行（胶囊装的是镜像，不塞错误）
                        (uiState.containerStatus as? LinuxEnvStatus.Broken)?.let { broken ->
                            Text(
                                text = stringResource(R.string.workenv_config_broken, broken.reason),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
            )
            // ② 绑定容器 / 容器路径 / 胶囊 = 路径（未创建 =「未创建」）
            item(
                onClick = if (uiState.containerReady) null else onInstallClick,
                // 已有容器 ⇒ 长按重装（用户口述：再次长按弹「重装容器」）
                onLongClick = if (uiState.containerReady) onReinstallClick else null,
                headlineContent = { Text(stringResource(R.string.workenv_config_bind_title)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(R.string.workenv_config_path_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        WideCapsule(
                            text = uiState.containerPath.takeIf { uiState.containerReady },
                            noneText = stringResource(R.string.workenv_config_not_created),
                        )
                    }
                },
            )
        }
        uiState.containerError?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        WorkEnvExtensionSection(
            uiState = uiState,
            actions = extensionActions,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 容器镜像展示名：直接用 `displayName`（已含发行版、版本与 ABI），不再额外拼接。 */
private fun containerImage(status: LinuxEnvStatus): String? {
    return (status as? LinuxEnvStatus.Installed)?.image?.displayName
}

/** 装中进度（下载定量 / 解压不定量）。 */
@Composable
private fun ProgressBody(status: LinuxEnvStatus) {
    when (status) {
        is LinuxEnvStatus.Downloading -> {
            if (status.percent >= 0) {
                Text(
                    text = stringResource(R.string.workenv_config_downloading, status.percent),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = { status.percent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    text = stringResource(R.string.workenv_config_downloading_indeterminate),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        is LinuxEnvStatus.Extracting -> {
            Text(
                text = stringResource(R.string.workenv_config_extracting, status.entries),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        else -> Unit
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvConfigTabNotCreatedPreview() {
    MineChatTheme {
        WorkEnvConfigTab(
            uiState = WorkEnvDetailUiState(envId = "env-1", name = "测试工作区"),
            onInstallClick = {},
            onReinstallClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvConfigTabInstalledPreview() {
    MineChatTheme {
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
                containerPath = "/data/user/0/com.mine.minechat/files/workenv/envs/env-1/rootfs/root",
            ),
            onInstallClick = {},
            onReinstallClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
