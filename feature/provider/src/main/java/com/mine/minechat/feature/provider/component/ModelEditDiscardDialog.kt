package com.mine.minechat.feature.provider.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.feature.provider.R

/** 模型编辑页返回脏确认：只提示「未保存将丢弃」，不做自动保存。 */
@Composable
internal fun ModelEditDiscardDialog(
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.model_discard_title)) },
        text = { Text(stringResource(R.string.model_discard_message)) },
        confirmButton = {
            TextButton(onClick = onDiscard) {
                Text(stringResource(R.string.model_discard_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.provider_create_cancel))
            }
        },
    )
}
