package com.mine.minechat.feature.assistant.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.assistant.R

// 模型选择弹层宿主：长按取消选择，确认弹窗住本件；确认后写库（空串 = 未配置）+ 关弹层。
@Composable
internal fun ModelPickerSheet(
    show: Boolean,
    models: List<ModelInfo>,
    currentModelId: String?,
    onSelect: (String) -> Unit,
    onDeselect: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (show && currentModelId != null) {
        // 待确认态住弹层内：弹层不关，确认弹窗盖在它上面
        var confirmingDeselect by remember { mutableStateOf(false) }

        ModelSelectSheet(
            models = models,
            currentModelId = currentModelId,
            onSelect = onSelect,
            onDismiss = onDismiss,
            onDeselect = { confirmingDeselect = true },
        )

        if (confirmingDeselect) {
            ConfirmDialog(
                title = stringResource(R.string.assistant_model_deselect),
                message = stringResource(R.string.assistant_model_deselect_confirm),
                confirmLabel = stringResource(R.string.assistant_model_deselect_action),
                onDismiss = { confirmingDeselect = false },
                onConfirm = {
                    confirmingDeselect = false
                    onDeselect()
                },
            )
        }
    }
}