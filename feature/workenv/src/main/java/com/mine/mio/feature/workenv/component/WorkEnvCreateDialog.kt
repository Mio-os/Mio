package com.mine.mio.feature.workenv.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EditorTextField
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.feature.workenv.R

private val PickerListMaxHeight = 260.dp

// 新建工作环境弹窗：名称 + 可选绑定宿主机真实目录（不选则使用默认应用私有目录）。
@Composable
internal fun WorkEnvCreateDialog(
    name: String,
    hostPath: String,
    error: String?,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onPickDirectoryClick: () -> Unit,
    onClearDirectory: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workenv_create_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                EditorTextField(
                    label = stringResource(R.string.workenv_name_label),
                    value = name,
                    onValueChange = onNameChange,
                )
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.workenv_dir_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                        if (hostPath.isNotBlank()) {
                            TextButton(onClick = onClearDirectory) {
                                Text(stringResource(R.string.workenv_dir_clear_default))
                            }
                        }
                    }
                    WideCapsule(
                        text = hostPath.ifBlank { null },
                        noneText = stringResource(R.string.workenv_dir_pick_hint),
                        leadingIcon = AppIcons.Workenv_Folder,
                        modifier = Modifier.clickable(onClick = onPickDirectoryClick),
                    )
                }
                if (!error.isNullOrBlank()) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.danger,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = canSubmit) {
                Text(stringResource(R.string.workenv_create_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.workenv_cancel))
            }
        },
    )
}

// 宿主机目录选择弹窗（供新建工作区选定真实目录）。
@Composable
internal fun WorkEnvDirectoryPickerDialog(
    roots: HostDirectoryRoots,
    listing: HostDirectoryListing?,
    loading: Boolean,
    onBrowse: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentPath = listing?.currentPath.orEmpty().ifBlank { roots.defaultPath }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workenv_dir_picker_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                if (roots.roots.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                    ) {
                        roots.roots.forEach { root ->
                            FilterChip(
                                selected = currentPath == root.path,
                                onClick = { onBrowse(root.path) },
                                label = { Text(root.label, maxLines = 1) },
                            )
                        }
                    }
                }
                Text(
                    text = currentPath.ifBlank { "-" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.secondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (loading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                listing?.error?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.danger)
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = PickerListMaxHeight),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                ) {
                    listing?.parentPath?.let { parent ->
                        item(key = "__parent__") {
                            DirectoryPickRow(
                                label = stringResource(R.string.workenv_dir_parent),
                                isParent = true,
                                onClick = { onBrowse(parent) },
                            )
                        }
                    }
                    items(listing?.entries.orEmpty(), key = { it.path }) { entry ->
                        DirectoryPickRow(
                            label = entry.name,
                            isParent = false,
                            onClick = { onBrowse(entry.path) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(currentPath) }, enabled = currentPath.isNotBlank()) {
                Text(stringResource(R.string.workenv_dir_use_current))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.workenv_cancel))
            }
        },
    )
}

@Composable
private fun DirectoryPickRow(
    label: String,
    isParent: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Dimens.spacingS, horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        Icon(
            imageVector = if (isParent) AppIcons.Back else AppIcons.Workenv_Folder,
            contentDescription = null,
            modifier = Modifier.size(Dimens.iconMedium),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun WorkEnvCreateDialogPreview() {
    MioTheme {
        WorkEnvCreateDialog(
            name = "",
            hostPath = "",
            error = null,
            canSubmit = false,
            onNameChange = {},
            onPickDirectoryClick = {},
            onClearDirectory = {},
            onDismiss = {},
            onConfirm = {},
        )
    }
}
