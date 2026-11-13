package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ConfirmDialog
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.assistant.R

// 模型行菜单态（行内锚定，同一时刻至多一张开）：聊天 / 压缩。
private enum class ModelMenu { CHAT, COMPRESS }

// 「模型设置」分区：聊天模型 + 压缩模型两行，行内锚定平铺模型菜单（长按当前项 = 解绑，确认弹窗住本件）；
// 名字由调用方解析（null → 胶囊占位），写口 = onModelSelect / onCompressModelSelect（空串 = 未配置）。
@Composable
internal fun ModelSettingSection(
    models: List<ModelInfo>,
    modelName: String?,
    currentModelId: String,
    compressModelName: String?,
    currentCompressModelId: String,
    onModelSelect: (String) -> Unit,
    onCompressModelSelect: (String) -> Unit,
) {
    // 胶囊走公共件 ModelCapsule
    val noneSelected = stringResource(R.string.assistant_chat_model_none)
    var menu by remember { mutableStateOf<ModelMenu?>(null) }
    // 待确认解绑目标：长按当前项挂起，确认弹窗盖在菜单上，取消 = 缩回菜单
    var confirmingClear by remember { mutableStateOf<ModelMenu?>(null) }

    CardGroup(title = { Text(stringResource(R.string.assistant_model_setting_section)) }) {
        item(
            onClick = { menu = if (menu == ModelMenu.CHAT) null else ModelMenu.CHAT },
            headlineContent = {
                ModelMenuHeadline(
                    titleRes = R.string.assistant_chat_model,
                    models = models,
                    currentModelId = currentModelId,
                    expanded = menu == ModelMenu.CHAT,
                    onSelect = { onModelSelect(it); menu = null },
                    onDeselect = { confirmingClear = ModelMenu.CHAT },
                    onDismiss = { menu = null },
                )
            },
            supportingContent = {
                ModelRowSupport(
                    descRes = R.string.assistant_chat_model_desc,
                    capsuleName = modelName,
                    noneSelected = noneSelected,
                )
            },
        )
        item(
            onClick = { menu = if (menu == ModelMenu.COMPRESS) null else ModelMenu.COMPRESS },
            headlineContent = {
                ModelMenuHeadline(
                    titleRes = R.string.assistant_compress_model,
                    models = models,
                    currentModelId = currentCompressModelId,
                    expanded = menu == ModelMenu.COMPRESS,
                    onSelect = { onCompressModelSelect(it); menu = null },
                    onDeselect = { confirmingClear = ModelMenu.COMPRESS },
                    onDismiss = { menu = null },
                )
            },
            supportingContent = {
                ModelRowSupport(
                    descRes = R.string.assistant_compress_model_desc,
                    capsuleName = compressModelName,
                    noneSelected = noneSelected,
                )
            },
        )
    }

    if (confirmingClear != null) {
        ConfirmDialog(
            title = stringResource(R.string.assistant_model_deselect),
            message = stringResource(R.string.assistant_model_deselect_confirm),
            confirmLabel = stringResource(R.string.assistant_model_deselect_action),
            onDismiss = { confirmingClear = null },
            onConfirm = {
                val target = confirmingClear
                confirmingClear = null
                menu = null
                if (target == ModelMenu.CHAT) onModelSelect("") else onCompressModelSelect("")
            },
        )
    }
}

// 模型行头：标题 + 行内锚定的平铺模型菜单（开合/拦截层/返回键归 AppPopover）。
@Composable
private fun ModelMenuHeadline(
    titleRes: Int,
    models: List<ModelInfo>,
    currentModelId: String,
    expanded: Boolean,
    onSelect: (String) -> Unit,
    onDeselect: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppPopover(expanded = expanded, onDismiss = onDismiss) {
        Text(text = stringResource(titleRes))
        ModelSelectMenu(
            models = models,
            currentModelId = currentModelId,
            onSelect = onSelect,
            onDismissRequest = onDismiss,
            expanded = expanded,
            onDeselect = onDeselect,
        )
    }
}

// 模型行副内容：副标题 + 模型胶囊气泡。
@Composable
private fun ModelRowSupport(descRes: Int, capsuleName: String?, noneSelected: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        ModelCapsule(modelName = capsuleName, noneText = noneSelected)
    }
}

// 采样参数滚轮宿主与「参数设置」分区已随采样归模型级退役（#70 D11：编辑在 provider 模型页）。
