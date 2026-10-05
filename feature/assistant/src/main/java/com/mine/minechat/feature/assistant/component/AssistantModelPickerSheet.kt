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

/**
 * 聊天模型 / 压缩模型选择弹层宿主（2026-09-29 自 [AssistantModelConfigParts.kt] 拆出——
 * 加「长按取消选择 + 确认弹窗」后原文件贴近 300 行硬闸；拆法与同页两次拆包同例，只搬不改）。
 *
 * [show] 且 [currentModelId] 非空才弹——与拆前 `showModelPicker && a != null` 守卫语义逐字等价
 * （modelId 为非空 String，`a?.modelId == null` ⟺ `a == null`）。
 *
 * **长按取消选择**（2026-09-29 用户拍板）：「模型」这类选择题的取消一律走长按，先例 = 助手设定页背景图行。
 * 分工：[ModelSelectSheet] 只把长按转成一次 [onDeselect] 回调，**确认弹窗住在本件**——
 * 弹窗文案属本 feature，且本件是模型选择在本页的唯一入口（本页不需要为「哪个弹层挂着确认框」再加一枚状态）。
 * 确认后与「选中」同路：写库（空串 = 未配置）+ 关弹层，故取消一次的效果 = 回到「未选择」。
 */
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
        // 待确认态住弹层内：弹层不关（用户还能改用「取消」缩回），确认弹窗盖在它上面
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