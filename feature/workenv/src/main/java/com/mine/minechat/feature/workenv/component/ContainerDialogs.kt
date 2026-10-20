package com.mine.minechat.feature.workenv.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ContainerInfo
import com.mine.minechat.core.model.ContainerState
import com.mine.minechat.feature.workenv.LinuxEnvUiState
import com.mine.minechat.feature.workenv.R

/**
 * 容器页弹层四件（M3方案 §3.5，一件文件收口）：
 * [AddContainerDialog] 添加弹窗（URL 占位符 = 官方默认链接 + sha256 可选 + 未验警示）；
 * [ContainerActionSheet] 三点动作弹层（装/重装/卸载/删登记按态给）；[ContainerConfirmDialog] 卸载/删除确认；
 * [ContainerPageOverlays] 页面弹层挂载（Screen 只传 state + 回调，menuFor = 页内局部态由 Screen 持有）。
 */

/** 容器页弹层挂载：动作弹层（menuFor）/ 添加弹窗 / 卸载删除确认，三者由 uiState 与 menuFor 驱动。 */
@Composable
internal fun ContainerPageOverlays(
    uiState: LinuxEnvUiState,
    menuFor: ContainerState?,
    onMenuDismiss: () -> Unit,
    onInstallClick: (String) -> Unit,
    onReinstallClick: (String) -> Unit,
    onUninstallRequest: (ContainerInfo) -> Unit,
    onRemoveRequest: (ContainerInfo) -> Unit,
    onAddUrlChange: (String) -> Unit,
    onAddSha256Change: (String) -> Unit,
    onAddConfirm: () -> Unit,
    onAddDismiss: () -> Unit,
    onConfirmYes: () -> Unit,
    onConfirmDismiss: () -> Unit,
) {
    menuFor?.let { target ->
        ContainerActionSheet(
            info = target.info,
            onInstall = { onInstallClick(target.info.imageId); onMenuDismiss() },
            onReinstall = { onReinstallClick(target.info.imageId); onMenuDismiss() },
            onUninstall = { onUninstallRequest(target.info); onMenuDismiss() },
            onRemove = { onRemoveRequest(target.info); onMenuDismiss() },
            onDismiss = onMenuDismiss,
        )
    }
    if (uiState.showAddDialog) {
        AddContainerDialog(
            url = uiState.addUrl,
            sha256 = uiState.addSha256,
            canSubmit = uiState.canAdd,
            defaultUrl = uiState.defaultUrl,
            onUrlChange = onAddUrlChange,
            onSha256Change = onAddSha256Change,
            onConfirm = onAddConfirm,
            onDismiss = onAddDismiss,
        )
    }
    uiState.confirmTarget?.let { target ->
        ContainerConfirmDialog(
            info = target,
            remove = uiState.confirmRemove,
            onConfirm = onConfirmYes,
            onDismiss = onConfirmDismiss,
        )
    }
}

/** 添加容器弹窗：URL 占位符 = 内置官方默认链接（空输确认 = 添加官方容器）、sha256 可选——空 = 未校验装（标红知情项）。 */
@Composable
internal fun AddContainerDialog(
    url: String,
    sha256: String,
    canSubmit: Boolean,
    defaultUrl: String,
    onUrlChange: (String) -> Unit,
    onSha256Change: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workenv_container_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                EditorTextField(
                    label = stringResource(R.string.workenv_container_add_url_label),
                    value = url,
                    onValueChange = onUrlChange,
                    placeholder = defaultUrl,
                )
                EditorTextField(
                    label = stringResource(R.string.workenv_container_add_sha_label),
                    value = sha256,
                    onValueChange = onSha256Change,
                )
                Text(
                    text = stringResource(
                        if (sha256.isBlank()) {
                            R.string.workenv_container_add_warning
                        } else {
                            R.string.workenv_container_add_verify_note
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error.takeIf { sha256.isBlank() }
                        ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = canSubmit) {
                Text(stringResource(R.string.workenv_container_add_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.workenv_cancel))
            }
        },
    )
}

/** 三点动作弹层：未装 = 安装；已装/损坏 = 重装 + 卸载；自定义条目（非 builtin）另给删除登记。 */
@Composable
internal fun ContainerActionSheet(
    info: ContainerInfo,
    onInstall: () -> Unit,
    onReinstall: () -> Unit,
    onUninstall: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = buildList {
        add(
            SheetAction(
                icon = AppIcons.Workenv_Linux,
                label = stringResource(R.string.workenv_linux_install),
                onClick = onInstall,
            )
        )
        add(
            SheetAction(
                icon = AppIcons.Refresh,
                label = stringResource(R.string.workenv_linux_reinstall),
                onClick = onReinstall,
            )
        )
        add(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.workenv_linux_uninstall),
                destructive = true,
                onClick = onUninstall,
            )
        )
        if (!info.builtin) {
            add(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.workenv_container_remove),
                    destructive = true,
                    onClick = onRemove,
                )
            )
        }
    }
    EntityActionSheet(
        title = info.displayName,
        actions = actions,
        onDismiss = onDismiss,
        avatarText = info.displayName.take(1),
    )
}

/** 卸载/删除确认弹窗（[remove] = true 走删除登记文案；红键字照语义）。 */
@Composable
internal fun ContainerConfirmDialog(
    info: ContainerInfo,
    remove: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(
            if (remove) R.string.workenv_container_remove_title else R.string.workenv_linux_uninstall_title
        ),
        message = stringResource(
            if (remove) R.string.workenv_container_remove_message else R.string.workenv_linux_uninstall_message,
            info.displayName,
        ),
        confirmLabel = stringResource(
            if (remove) R.string.workenv_container_remove else R.string.workenv_linux_uninstall
        ),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        confirmColor = MaterialTheme.colorScheme.error,
    )
}

/** 容器绑定选择器（详情设置 TAB rootfs 绑定行点击弹，M3-D6）：跟随默认 / 各登记条目单选
 *  （候选行 = 公共 [EntityOptionRow]，照 feature/tools WorkEnvBindDialog 逐形先例；选中即生效并关闭）。 */
@Composable
internal fun ContainerBindDialog(
    rootfsId: String,
    containers: List<ContainerState>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workenv_container_bind_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            ) {
                EntityOptionRow(
                    name = stringResource(R.string.workenv_container_bind_default),
                    selected = rootfsId.isEmpty(),
                    onClick = { onSelect("") },
                )
                containers.forEach { container ->
                    EntityOptionRow(
                        name = container.info.displayName,
                        selected = rootfsId == container.info.imageId,
                        onClick = { onSelect(container.info.imageId) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.workenv_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun AddContainerDialogPreview() {
    MineChatTheme {
        AddContainerDialog(
            url = "",
            sha256 = "",
            canSubmit = true,
            defaultUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.2-aarch64.tar.gz",
            onUrlChange = {},
            onSha256Change = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
