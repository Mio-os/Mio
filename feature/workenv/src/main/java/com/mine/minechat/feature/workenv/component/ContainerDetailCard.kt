package com.mine.minechat.feature.workenv.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.formatWorkEnvBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 本文件私有格式与常量（页面级不进 theme/Dimens）
private val installedAtFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

/** sha256 短形式位数（「校验」行；全串 64 位太长，短形式足够人眼比对）。 */
private const val SHA_SHORT_LENGTH = 12

/**
 * 容器信息卡（M2 状态卡下沉为 per-container，M3 + 用户修正）：五态一行「状态」+ 按态展开——
 * Installed = 镜像/版本/ABI/占用/校验（sha256 短形式）/安装时间六行；Broken = 原因行（error 色）；
 * 未校验容器（sha256 期望空）加一行红警示（删树重装不受影响，风险知情项）。
 * 下载/解压推进态只报状态行，双段进度条归 [ContainerDetailActions]。
 */
@Composable
internal fun ContainerDetailCard(state: ContainerState, modifier: Modifier = Modifier) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.workenv_linux_card_title)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.workenv_linux_status)) },
            supportingContent = { Text(containerStatusText(state.status, installing = false)) },
        )
        if (state.info.sha256.isBlank()) {
            item(
                headlineContent = { Text(stringResource(R.string.workenv_container_unverified)) },
                supportingContent = {
                    Text(
                        stringResource(R.string.workenv_container_unverified_note),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
            )
        }
        when (val status = state.status) {
            is LinuxEnvStatus.Installed -> containerImageRows(status.image)
            is LinuxEnvStatus.Broken -> item(
                headlineContent = { Text(stringResource(R.string.workenv_linux_broken_reason)) },
                supportingContent = {
                    Text(status.reason, color = MaterialTheme.colorScheme.error)
                },
            )
            else -> Unit
        }
    }
}

/** 已装镜像六行明细。 */
private fun CardGroupScope.containerImageRows(image: RootfsImageInfo) {
    item(
        headlineContent = { Text(stringResource(R.string.workenv_linux_image)) },
        supportingContent = { Text(image.displayName) },
    )
    item(
        headlineContent = { Text(stringResource(R.string.workenv_linux_version)) },
        supportingContent = { Text(image.version) },
    )
    item(
        headlineContent = { Text(stringResource(R.string.workenv_cap_abi)) },
        supportingContent = { Text(image.abi) },
    )
    item(
        headlineContent = { Text(stringResource(R.string.workenv_info_size)) },
        supportingContent = { Text(formatWorkEnvBytes(image.sizeBytes)) },
    )
    item(
        headlineContent = { Text(stringResource(R.string.workenv_linux_sha256)) },
        supportingContent = { Text(shortSha(image.sha256)) },
    )
    item(
        headlineContent = { Text(stringResource(R.string.workenv_linux_installed_at)) },
        supportingContent = {
            Text(
                if (image.installedAt > 0L) {
                    installedAtFormat.format(Date(image.installedAt))
                } else {
                    "-"
                },
            )
        },
    )
}

private fun shortSha(sha256: String): String =
    if (sha256.isBlank()) "-" else sha256.take(SHA_SHORT_LENGTH) + "…"

@Preview(showBackground = true)
@Composable
private fun ContainerDetailCardInstalledPreview() {
    MineChatTheme {
        ContainerDetailCard(
            state = ContainerState(
                info = com.mine.minechat.core.model.ContainerInfo(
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
                        sha256 = "a1b2c3d4e5f6".padEnd(64, '0'),
                        sizeBytes = 78 * 1024 * 1024L,
                        installedAt = System.currentTimeMillis(),
                    ),
                ),
            ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerDetailCardUnverifiedPreview() {
    MineChatTheme {
        ContainerDetailCard(
            state = ContainerState(
                info = com.mine.minechat.core.model.ContainerInfo(
                    imageId = "custom-1",
                    displayName = "my-rootfs",
                    url = "https://example.com/my-rootfs.tar.gz",
                    sha256 = "",
                ),
                status = LinuxEnvStatus.NotInstalled,
            ),
        )
    }
}
