package com.mine.minechat.feature.voice.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.feature.voice.R

// 删除确认弹窗（复用公共 ConfirmDeleteDialog）。
@Composable
internal fun VoiceDeleteDialog(
    name: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDeleteDialog(
        title = stringResource(R.string.voice_delete_title),
        message = stringResource(R.string.voice_delete_message, name),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}
