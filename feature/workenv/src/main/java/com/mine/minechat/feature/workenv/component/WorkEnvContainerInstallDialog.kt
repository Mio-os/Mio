package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.workenv.R

// 容器安装/重装弹窗：输入 rootfs 下载链接（预填官方链接，可改）。
// 确认 = 后台受理安装，弹窗立即关；输入框只用单行。
@Composable
internal fun WorkEnvContainerInstallDialog(
    // true = 已有容器时长按触发，标题变「重装容器」。
    isReinstall: Boolean,
    url: String,
    onUrlChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isReinstall) R.string.workenv_config_reinstall_title
                    else R.string.workenv_config_install,
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                EditorTextField(
                    label = stringResource(R.string.workenv_config_url_label),
                    value = url,
                    onValueChange = onUrlChange,
                )
                Text(
                    text = stringResource(R.string.workenv_config_url_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.secondary,
                )
            }
        },
        confirmButton = {
            // 链接为空也放行点击，由 VM 回可读错误（不留死按钮）。
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.workenv_config_url_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.workenv_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvContainerInstallDialogPreview() {
    MineChatTheme {
        WorkEnvContainerInstallDialog(
            isReinstall = false,
            url = "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.2-aarch64.tar.gz",
            onUrlChange = {},
            onConfirm = {},
            onDismiss = {},
        )
    }
}
