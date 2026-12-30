package com.mine.mio.feature.provider.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.ConfirmDialog
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.provider.R

// 模型编辑页返回脏确认：统一复用公共 ConfirmDialog，警示放弃改动。
@Composable
internal fun ModelEditDiscardDialog(
    onDismiss: () -> Unit,
    onDiscard: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.model_discard_title),
        message = stringResource(R.string.model_discard_message),
        confirmLabel = stringResource(R.string.model_discard_confirm),
        confirmColor = MaterialTheme.styleColors.colorScheme.error,
        onDismiss = onDismiss,
        onConfirm = onDiscard,
    )
}
