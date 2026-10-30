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
import com.mine.minechat.feature.workenv.R

/**
 * 容器安装弹窗（M4 · 容器归工作区）：**输入 rootfs 下载链接**。
 *
 * [url] 是**实体文本预填**（不是 placeholder）——默认填入内置官方 Alpine 链接，
 * 用户可直接改成本地/其他镜像链接再下载（2026-10-29 用户令：可输入其他链接）。
 * 不校验 sha256（同日用户令）。确认 = 后台受理安装，弹窗立即关。
 *
 * ⚠ 输入框**只用单行**（`minLines = 1`）：多行走 `CursorFollowTextField`，在 AlertDialog 里
 * 焦点/光标跟随与弹窗窗口协作不稳；链接是单行文本，单行框即可。
 */
@Composable
internal fun WorkEnvContainerInstallDialog(
    /** true = 已有容器时长按触发：标题「重装容器」（同一弹窗、同一套下载，仅标题变）。 */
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            // 不用 enabled 卡确认：链接为空时点了也要有反馈（由 VM 回可读错误），
            // 绝不出现「按钮在但点不动」的死按钮。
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
