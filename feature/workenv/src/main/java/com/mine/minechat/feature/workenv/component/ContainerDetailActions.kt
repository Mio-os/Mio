package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.feature.workenv.R

/**
 * 容器信息页动作区（M2 三态钮下沉为 per-container，M3 + 用户修正）：
 * 双段进度条（下载 = 字节百分比定量，负值不定量 / 解压 = 条目数无总量走不定量）
 * + 主按钮三态（未装 =「下载安装」；已装/损坏 =「重装」+「卸载」error 色；推进中 = 禁用「安装中…」）。
 */
@Composable
internal fun ContainerDetailActions(
    status: LinuxEnvStatus,
    installing: Boolean,
    onInstallClick: () -> Unit,
    onReinstallClick: () -> Unit,
    onUninstallRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        ContainerDetailProgress(status)
        when {
            installing -> Button(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.workenv_linux_installing)) }
            status is LinuxEnvStatus.Installed || status is LinuxEnvStatus.Broken ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                ) {
                    OutlinedButton(
                        onClick = onReinstallClick,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.workenv_linux_reinstall)) }
                    Button(
                        onClick = onUninstallRequest,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Text(stringResource(R.string.workenv_linux_uninstall)) }
                }
            else -> Button(
                onClick = onInstallClick,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.workenv_linux_install)) }
        }
    }
}

/** 双段进度条：Downloading(percent) 定量（负值 = 不定量全走 indeterminate）/ Extracting 不定量；其余态不占位。 */
@Composable
internal fun ContainerDetailProgress(status: LinuxEnvStatus) {
    when (status) {
        is LinuxEnvStatus.Downloading -> if (status.percent >= 0) {
            LinearProgressIndicator(
                progress = { status.percent / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        is LinuxEnvStatus.Extracting -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        else -> Unit
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerDetailActionsNotInstalledPreview() {
    MineChatTheme {
        ContainerDetailActions(
            status = LinuxEnvStatus.NotInstalled,
            installing = false,
            onInstallClick = {},
            onReinstallClick = {},
            onUninstallRequest = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ContainerDetailActionsDownloadingPreview() {
    MineChatTheme {
        ContainerDetailActions(
            status = LinuxEnvStatus.Downloading(-1),
            installing = true,
            onInstallClick = {},
            onReinstallClick = {},
            onUninstallRequest = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
