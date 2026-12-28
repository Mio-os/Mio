package com.mine.mio.feature.workenv.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.TextInputDialog
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.workenv.R

// 容器安装/重装弹窗：输入 rootfs 下载链接（预填官方链接，可改）。
// 确认 = 后台受理安装，弹窗立即关；复用公共 TextInputDialog。
@Composable
internal fun WorkEnvContainerInstallDialog(
    // true = 已有容器时长按触发，标题变「重装容器」。
    isReinstall: Boolean,
    url: String,
    onUrlChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    TextInputDialog(
        title = stringResource(
            if (isReinstall) R.string.workenv_config_reinstall_title
            else R.string.workenv_config_install,
        ),
        value = url,
        onValueChange = onUrlChange,
        label = stringResource(R.string.workenv_config_url_label),
        supportingText = stringResource(R.string.workenv_config_url_hint),
        confirmLabel = stringResource(R.string.workenv_config_url_confirm),
        // 链接为空也放行点击，由 VM 回可读错误（不留死按钮）。
        confirmEnabled = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvContainerInstallDialogPreview() {
    MioTheme {
        WorkEnvContainerInstallDialog(
            isReinstall = false,
            url = "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.2-aarch64.tar.gz",
            onUrlChange = {},
            onConfirm = {},
            onDismiss = {},
        )
    }
}
