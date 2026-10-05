package com.mine.minechat.feature.assistant.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.feature.assistant.R
import com.mine.minechat.feature.assistant.TavernBindingDialog
import com.mine.minechat.feature.assistant.TavernBindingOption

/** 绑定气泡种类（决定弹层候选与回调走向）。原 AssistantTavernBindingScreen.kt 私有件，2026-09-26 ④ B批拆包随弹层宿主迁来（private→internal）。 */
internal enum class BindingKind { PRESET, WORLD_BOOK, REGEX }

/**
 * 三类绑定选择弹层宿主（2026-09-26 ④ B批拆包自 AssistantTavernBindingScreen 主件，避破 Screen 200 行门）：
 * 按 [pickerFor] 弹对应 TavernBindingDialog（点行暂选、「确定」提交换绑，VM 即时 upsert 无保存按钮）；
 * options 由调用方预造（无名回落「未命名」，派生式与拆前逐字相同）；无状态回调上抛。
 */
@Composable
internal fun TavernBindingPickerDialogs(
    pickerFor: BindingKind?,
    presetOptions: List<TavernBindingOption>,
    worldBookOptions: List<TavernBindingOption>,
    regexOptions: List<TavernBindingOption>,
    boundPresetId: String?,
    boundBookId: String?,
    boundRegexId: String?,
    onSelectPreset: (String) -> Unit,
    onSelectWorldBook: (String) -> Unit,
    onSelectRegex: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (pickerFor) {
        BindingKind.PRESET -> TavernBindingDialog(
            title = stringResource(R.string.assistant_binding_preset),
            options = presetOptions,
            selectedId = boundPresetId,
            onConfirm = { id ->
                onSelectPreset(id)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        BindingKind.WORLD_BOOK -> TavernBindingDialog(
            title = stringResource(R.string.assistant_binding_worldbook),
            options = worldBookOptions,
            selectedId = boundBookId,
            onConfirm = { id ->
                onSelectWorldBook(id)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        BindingKind.REGEX -> TavernBindingDialog(
            title = stringResource(R.string.assistant_binding_regex),
            options = regexOptions,
            selectedId = boundRegexId,
            onConfirm = { id ->
                onSelectRegex(id)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        null -> Unit
    }
}

/** 长按解绑确认（与背景图长按移除同款公共弹窗）：标题「解除绑定」+ 带种类名 message；确认即按种类清绑并关闭。 */
@Composable
internal fun TavernBindingClearDialog(
    kind: BindingKind?,
    onClearPreset: () -> Unit,
    onClearWorldBook: () -> Unit,
    onClearRegex: () -> Unit,
    onDismiss: () -> Unit,
) {
    kind?.let { k ->
        val kindName = when (k) {
            BindingKind.PRESET -> stringResource(R.string.assistant_binding_preset)
            BindingKind.WORLD_BOOK -> stringResource(R.string.assistant_binding_worldbook)
            BindingKind.REGEX -> stringResource(R.string.assistant_binding_regex)
        }
        ConfirmDeleteDialog(
            title = stringResource(R.string.assistant_binding_clear),
            message = stringResource(R.string.assistant_binding_clear_message, kindName),
            onDismiss = onDismiss,
            onConfirm = {
                when (k) {
                    BindingKind.PRESET -> onClearPreset()
                    BindingKind.WORLD_BOOK -> onClearWorldBook()
                    BindingKind.REGEX -> onClearRegex()
                }
                onDismiss()
            },
        )
    }
}
