package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme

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
    MioAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.common_new_entry_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
                EditorTextField(
                    label = stringResource(R.string.common_name_label),
                    value = name,
                    onValueChange = { name = it },
                )
                val iconPack = LocalMioIconPack.current
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    MioChip(
                        selected = !folder,
                        onClick = { folder = false },
                        label = { Text(stringResource(R.string.common_new_choice_file)) },
                        leadingIcon = {
                            Icon(
                                imageVector = iconPack.resolve(MioIconKey.File),
                                contentDescription = null,
                                modifier = Modifier.size(choiceIconSize),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    MioChip(
                        selected = folder,
                        onClick = { folder = true },
                        label = { Text(stringResource(R.string.common_new_choice_folder)) },
                        leadingIcon = {
                            Icon(
                                imageVector = iconPack.resolve(MioIconKey.Folder),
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
            MioTextButton(onClick = { onConfirm(name.trim(), folder) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.common_create))
            }
        },
        dismissButton = {
            MioTextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun NewEntryDialogPreview() {
    MioTheme {
        NewEntryDialog(
            onConfirm = { _, _ -> },
            onDismiss = {},
        )
    }
}
