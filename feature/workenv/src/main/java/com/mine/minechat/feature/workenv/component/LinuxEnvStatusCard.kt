package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.model.RootfsImageInfo
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.formatWorkEnvBytes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 本文件私有格式与常量（页面级不进 theme/Dimens）
private val installedAtFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

/** sha256 短形式位数（状态卡「校验」行；全串 64 位太长，短形式足够人眼比对）。 */
private const val SHA_SHORT_LENGTH = 12

/**
 * Linux 镜像状态卡（M2方案 §3.7）：五态一行「状态」+ 按态展开——
 * Installed = 镜像/版本/ABI/占用/校验（sha256 短形式）/安装时间六行；Broken = 原因行（error 色）。
 * 下载/解压推进态只报状态行，双段进度条归 [LinuxEnvProgress]（按钮区上方）。
 */
@Composable
internal fun LinuxEnvStatusCard(status: LinuxEnvStatus, modifier: Modifier = Modifier) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.workenv_linux_card_title)) }) {
        item(
            headlineContent = { Text(stringResource(R.string.workenv_linux_status)) },
            supportingContent = { LinuxEnvStatusText(status) },
        )
        when (status) {
            is LinuxEnvStatus.Installed -> linuxEnvImageRows(status.image)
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
private fun CardGroupScope.linuxEnvImageRows(image: RootfsImageInfo) {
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

/** 状态行人读文本（Broken 用 error 色突出，提示重装）。 */
@Composable
private fun LinuxEnvStatusText(status: LinuxEnvStatus) {
    when (status) {
        LinuxEnvStatus.NotInstalled ->
            Text(stringResource(R.string.workenv_linux_status_not_installed))
        is LinuxEnvStatus.Downloading ->
            Text(stringResource(R.string.workenv_linux_status_downloading, status.percent))
        is LinuxEnvStatus.Extracting ->
            Text(stringResource(R.string.workenv_linux_status_extracting, status.entries))
        is LinuxEnvStatus.Installed ->
            Text(stringResource(R.string.workenv_linux_status_installed))
        is LinuxEnvStatus.Broken ->
            Text(
                stringResource(R.string.workenv_linux_status_broken),
                color = MaterialTheme.colorScheme.error,
            )
    }
}

@Preview(showBackground = true)
@Composable
private fun LinuxEnvStatusCardInstalledPreview() {
    MineChatTheme {
        LinuxEnvStatusCard(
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
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
