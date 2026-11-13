package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ModelSelectMenu
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

// 全局配置页三页签内容：模型配置（模型选择/参数/压缩）+ 注入绑定（注入方式/预设/世界书/正则）+ 功能绑定。
// 形状一律复用现成公共件（CardGroup/ModelCapsule/WideCapsule/ValuePill），不加说明提示文字。

// 模型行菜单态（行内锚定，同一时刻至多一张开）：聊天 / 压缩 / 生图。
private enum class ModelMenu { CHAT, COMPRESS, IMAGE }

// 页签 ①：模型选择分区（三个模型行）+ 模型参数分区（温度 / Top-p / 上下文压缩）。
@Composable
internal fun GlobalModelTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val noneSelected = stringResource(R.string.global_config_none_selected)
    var menu by remember { mutableStateOf<ModelMenu?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup(title = { Text(stringResource(R.string.global_config_section_model_select)) }) {
            item(
                onClick = { menu = if (menu == ModelMenu.CHAT) null else ModelMenu.CHAT },
                headlineContent = {
                    ModelMenuHeadline(
                        titleRes = R.string.global_config_chat_model,
                        models = state.chatModels,
                        currentModelId = config.chatModelId,
                        expanded = menu == ModelMenu.CHAT,
                        onSelect = { actions.writeChatModel(it); menu = null },
                        onDismiss = { menu = null },
                    )
                },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_chat_model_desc,
                        modelName = state.chatModelName,
                        noneSelected = noneSelected,
                    )
                },
            )
            item(
                onClick = { menu = if (menu == ModelMenu.COMPRESS) null else ModelMenu.COMPRESS },
                headlineContent = {
                    ModelMenuHeadline(
                        titleRes = R.string.global_config_compress_model,
                        models = state.chatModels,
                        currentModelId = config.compressModelId,
                        expanded = menu == ModelMenu.COMPRESS,
                        onSelect = { actions.writeCompressModel(it); menu = null },
                        onDismiss = { menu = null },
                    )
                },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_compress_model_desc,
                        modelName = state.compressModelName,
                        noneSelected = noneSelected,
                    )
                },
            )
            item(
                onClick = { menu = if (menu == ModelMenu.IMAGE) null else ModelMenu.IMAGE },
                headlineContent = {
                    ModelMenuHeadline(
                        titleRes = R.string.global_config_image_model,
                        models = state.imageModels,
                        currentModelId = config.imageModelId,
                        expanded = menu == ModelMenu.IMAGE,
                        onSelect = { actions.writeImageModel(it); menu = null },
                        onDismiss = { menu = null },
                    )
                },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_image_model_desc,
                        modelName = state.imageModelName,
                        noneSelected = noneSelected,
                    )
                },
            )
        }
        GlobalCompressSection(config = config, actions = actions)
    }
}

// 模型行头：标题 + 行内锚定的平铺模型菜单（长按当前项 = 解绑写空串）。
// 开合收口在 AppPopover：开着时二次点本行 = 收（点击落在拦截层，不穿透到行）。
@Composable
private fun ModelMenuHeadline(
    titleRes: Int,
    models: List<ModelInfo>,
    currentModelId: String,
    expanded: Boolean,
    onSelect: (String) -> Unit,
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
            onDeselect = { onSelect(""); onDismiss() },
        )
    }
}

// 模型行副内容：副标题 + 模型宽胶囊气泡。
@Composable
private fun ModelRowSupport(descRes: Int, modelName: String?, noneSelected: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        ModelCapsule(modelName = modelName, noneText = noneSelected)
    }
}

// 「上下文压缩」分区：方式枚举（存储派生，不新增键）+ 触发/保留/压缩比三行。
@Composable
private fun GlobalCompressSection(config: SessionConfig, actions: GlobalConfigActions) {
    val auto = config.compressTriggerPercent > 0
    CardGroup(title = { Text(stringResource(R.string.global_config_compress)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressMode) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_mode)) },
            trailingContent = {
                ValuePill(
                    text = stringResource(
                        if (auto) R.string.global_config_compress_mode_auto
                        else R.string.global_config_compress_mode_manual,
                    ),
                )
            },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressTrigger) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_trigger)) },
            trailingContent = { ValuePill(text = "${config.compressTriggerPercent}%") },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressKeep) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_keep)) },
            trailingContent = { ValuePill(text = "${config.compressKeepPercent}%") },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.CompressRatio) },
            headlineContent = { Text(stringResource(R.string.global_config_compress_ratio)) },
            trailingContent = { ValuePill(text = "${config.compressRatio}") },
        )
    }
}

// 页签 ②：提示词注入分区（预设 / 世界书 / 正则），点行开弹层、长按 = 解绑；预设不设解绑。
@Composable
internal fun GlobalInjectTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_inject)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Preset) },
            headlineContent = { Text(stringResource(R.string.global_config_preset)) },
            supportingContent = { WideCapsule(text = state.presetName, noneText = noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.WorldBook) },
            onLongClick = if (state.worldBookName != null) actions.clearWorldBook else null,
            headlineContent = { Text(stringResource(R.string.global_config_world_book)) },
            supportingContent = { WideCapsule(text = state.worldBookName, noneText = noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Regex) },
            onLongClick = if (state.regexName != null) actions.clearRegex else null,
            headlineContent = { Text(stringResource(R.string.global_config_regex)) },
            supportingContent = { WideCapsule(text = state.regexName, noneText = noneBound) },
        )
    }
}

// 页签 ③：功能绑定分区。
@Composable
internal fun GlobalFeatureTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_feature)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.KnowledgeBase) },
            onLongClick = if (state.knowledgeBaseName != null) { { actions.writeKnowledgeBase("") } } else null,
            headlineContent = { Text(stringResource(R.string.global_config_knowledge)) },
            supportingContent = { WideCapsule(text = state.knowledgeBaseName, noneText = noneBound) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.WorkEnv) },
            onLongClick = if (state.workEnvName != null) { { actions.writeWorkEnv("") } } else null,
            headlineContent = { Text(stringResource(R.string.global_config_workenv)) },
            supportingContent = { WideCapsule(text = state.workEnvName, noneText = noneBound) },
        )
    }
}
