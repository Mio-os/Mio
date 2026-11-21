package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

// 本文件私有尺寸（组件级不进 theme/Dimens）
private val choiceIconSize = 18.dp

// 新建条目弹窗（工作区/技能文件树共用，2026-11-11 两次法则上提）：名称输入 + 文件/文件夹
// 二选一——两 FilterChip 各占半宽（weight(1f)）两端对齐贴满弹窗左右缘；草稿住本件关闭即弃，
// 确认上抛 (name, isDirectory) 由调用方落位各自当前目录。
@Composable
fun NewEntryDialog(
    onConfirm: (name: String, isDirectory: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.common_new_entry_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                EditorTextField(
                    label = stringResource(R.string.common_name_label),
                    value = name,
                    onValueChange = { name = it },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    FilterChip(
                        selected = !folder,
                        onClick = { folder = false },
                        label = { Text(stringResource(R.string.common_new_choice_file)) },
                        leadingIcon = {
                            Icon(
                                imageVector = AppIcons.Workenv_File,
                                contentDescription = null,
                                modifier = Modifier.size(choiceIconSize),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = folder,
                        onClick = { folder = true },
                        label = { Text(stringResource(R.string.common_new_choice_folder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = AppIcons.Workenv_Folder,
                                contentDescription = null,
                                modifier = Modifier.size(choiceIconSize),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim(), folder) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.common_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun NewEntryDialogPreview() {
    MineChatTheme {
        NewEntryDialog(
            onConfirm = { _, _ -> },
            onDismiss = {},
        )
    }
}
