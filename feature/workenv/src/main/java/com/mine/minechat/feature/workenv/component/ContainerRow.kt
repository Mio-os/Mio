package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.feature.workenv.R

/** 容器列表行（M3方案 §3.5）：EntityCard 标准形态——名称 + 状态副题（行高恒定，纯文字翻新零高度动画）
 *  + 未校验徽标（sha256 空 = 标红知情项）+ 三点动作弹层；未装态点行 = 快捷安装。 */
@Composable
internal fun ContainerRow(
    state: ContainerState,
    installing: Boolean,
    onInstallClick: () -> Unit,
    onMore: () -> Unit,
) {
    EntityCard(
        title = state.info.displayName,
        subtitle = containerStatusText(state.status, installing),
        badge = state.info.sha256.takeIf { it.isBlank() }
            ?.let { stringResource(R.string.workenv_container_unverified) },
        onClick = {
            if (state.status is LinuxEnvStatus.NotInstalled && !installing) onInstallClick()
        },
        onMore = onMore,
    )
}

/** 状态行人读文本：推进中 = 状态 +「安装中」合并（行内无进度条，副题纯文字翻新）。 */
@Composable
internal fun containerStatusText(status: LinuxEnvStatus, installing: Boolean): String {
    val base = when (status) {
        LinuxEnvStatus.NotInstalled -> stringResource(R.string.workenv_linux_status_not_installed)
        is LinuxEnvStatus.Downloading ->
            if (status.percent >= 0) {
                stringResource(R.string.workenv_linux_status_downloading, status.percent)
            } else {
                stringResource(R.string.workenv_linux_status_downloading_indeterminate)
            }
        is LinuxEnvStatus.Extracting -> stringResource(R.string.workenv_linux_status_extracting, status.entries)
        is LinuxEnvStatus.Installed -> stringResource(R.string.workenv_linux_status_installed)
        is LinuxEnvStatus.Broken -> stringResource(R.string.workenv_linux_status_broken)
    }
    return if (installing) "$base · ${stringResource(R.string.workenv_linux_installing)}" else base
}

/** 列表体：空态 EmptyStateHint / 容器行列（状态副题纯文字翻新，行高恒定零高度动画）。 */
@Composable
internal fun ContainerList(
    containers: List<ContainerState>,
    busyIds: Set<String>,
    onInstallClick: (String) -> Unit,
    onMore: (ContainerState) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (containers.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.workenv_containers_empty),
            modifier = modifier.fillMaxSize(),
        )
    } else {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            containers.forEach { container ->
                val installing = container.info.imageId in busyIds ||
                    container.status is LinuxEnvStatus.Downloading ||
                    container.status is LinuxEnvStatus.Extracting
                ContainerRow(
                    state = container,
                    installing = installing,
                    onInstallClick = { onInstallClick(container.info.imageId) },
                    onMore = { onMore(container) },
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerRowPreview() {
    MineChatTheme {
        ContainerRow(
            state = ContainerState(
                info = ContainerInfo(
                    imageId = "custom-1",
                    displayName = "my-rootfs",
                    url = "https://example.com/my-rootfs.tar.gz",
                    sha256 = "",
                ),
                status = LinuxEnvStatus.Downloading(42),
            ),
            installing = true,
            onInstallClick = {},
            onMore = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerRowInstalledPreview() {
    MineChatTheme {
        ContainerRow(
            state = ContainerState(
                info = ContainerInfo(
                    imageId = "alpine-3.24.2-aarch64",
                    displayName = "Alpine Linux 3.24.2（aarch64）",
                    url = "https://dl-cdn.alpinelinux.org/x.tar.gz",
                    sha256 = "9bf70a7f",
                    builtin = true,
                ),
                status = LinuxEnvStatus.Broken("bin/sh 缺失"),
            ),
            installing = false,
            onInstallClick = {},
            onMore = {},
        )
    }
}
