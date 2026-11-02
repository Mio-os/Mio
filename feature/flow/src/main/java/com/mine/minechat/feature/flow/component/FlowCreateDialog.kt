package com.mine.minechat.feature.flow.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.flow.R

/** 新建流程图弹窗：单字段（名称），空名禁确认（知识库新建弹窗同款纪律）。 */
@Composable
fun FlowCreateDialog(
    name: String,
    onNameChange: (String) -> Unit,
    canConfirm: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flow_create_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(
                    label = stringResource(R.string.flow_field_name),
                    value = name,
                    onValueChange = onNameChange,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = canConfirm, onClick = onConfirm) {
                Text(stringResource(R.string.flow_create_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.flow_cancel)) }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun FlowCreateDialogPreview() {
    MineChatTheme { FlowCreateDialog("整理流程", {}, true, {}, {}) }
}
