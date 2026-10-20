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
 * 容器页弹层四件（M3方案 §3.5 + 用户修正，一件文件收口）：
 * [AddContainerDialog] 添加弹窗（**打开即预填默认官方链接的实体文本**，换镜像 = 全删再输；sha256 可选 + 未验警示）；
 * [ContainerActionSheet] 三点动作弹层（**唯二：重装 + 删除**——快捷装/独立卸载已铲除，下载安装归信息页）；
 * [ContainerConfirmDialog] 删除确认（删树 + 删登记）；
 * [ContainerPageOverlays] 页面弹层挂载（Screen 只传 state + 回调，menuFor = 页内局部态由 Screen 持有）。
 */

/** 容器页弹层挂载：动作弹层（menuFor）/ 添加弹窗 / 删除确认，三者由 uiState 与 menuFor 驱动。 */
@Composable
internal fun ContainerPageOverlays(
    uiState: LinuxEnvUiState,
    menuFor: ContainerState?,
    onMenuDismiss: () -> Unit,
    onReinstallClick: (String) -> Unit,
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
            onReinstall = { onReinstallClick(target.info.imageId); onMenuDismiss() },
            onRemove = { onRemoveRequest(target.info); onMenuDismiss() },
            onDismiss = onMenuDismiss,
        )
    }
    if (uiState.showAddDialog) {
        AddContainerDialog(
            url = uiState.addUrl,
            sha256 = uiState.addSha256,
            canSubmit = uiState.canAdd,
            onUrlChange = onAddUrlChange,
            onSha256Change = onAddSha256Change,
            onConfirm = onAddConfirm,
            onDismiss = onAddDismiss,
        )
    }
    uiState.confirmTarget?.let { target ->
        ContainerConfirmDialog(
            info = target,
            onConfirm = onConfirmYes,
            onDismiss = onConfirmDismiss,
        )
    }
}

/** 添加容器弹窗：URL 框**预填默认官方链接实体文本**（换镜像 = 全删再输；无空输回退）；sha256 可选——空 = 未校验装（标红知情项）。 */
@Composable
internal fun AddContainerDialog(
    url: String,
    sha256: String,
    canSubmit: Boolean,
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

/** 三点动作弹层（用户拍板唯二）：重装（普通）+ 删除（destructive，删树 + 删登记，经确认弹窗）。
 *  下载安装归容器信息页三态钮，不在此层。 */
@Composable
internal fun ContainerActionSheet(
    info: ContainerInfo,
    onReinstall: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = info.displayName,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Refresh,
                label = stringResource(R.string.workenv_linux_reinstall),
                onClick = onReinstall,
            ),
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.workenv_container_remove),
                destructive = true,
                onClick = onRemove,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = info.displayName.take(1),
    )
}

/** 删除确认弹窗（删树 + 删登记；对齐条目与自定义条目同权可删）。 */
@Composable
internal fun ContainerConfirmDialog(
    info: ContainerInfo,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.workenv_container_remove_title),
        message = stringResource(R.string.workenv_container_remove_message, info.displayName),
        confirmLabel = stringResource(R.string.workenv_container_remove),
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
            url = "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.2-aarch64.tar.gz",
            sha256 = "",
            canSubmit = true,
            onUrlChange = {},
            onSha256Change = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
