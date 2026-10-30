package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/*
 * 全局配置页三页签内容：
 *  - **模型配置**：模型选择分区（聊天 / 压缩 / 生图三个模型行）+ 模型参数分区（温度 / Top-p）
 * + 上下文压缩分区；
 *  - **注入绑定**：提示词注入分区（注入方式 / 预设 / 世界书 / 正则——**助手「Tavern 绑定」同款行**：
 * 标题 + 宽胶囊 + 长按解绑，用户令照写）；
 * - **功能绑定**：功能绑定分区。
 *
 * **形状一律复用现成件**（CardGroup 分区；模型行 = ModelCapsule 气泡、绑定行 = WideCapsule 宽胶囊、
 * 参数行 = ValuePill 值胶囊；长按已绑定项 = 解绑——世界书 / 正则 / 知识库 / 工作环境；预设永远有
 * 一份不设解绑；模型行走公共 ModelSelectSheet，长按当前项 = 解绑写空串）。
 * **说明/提示文字一律不加**（用户令「这些提示全都不要」——只有行本身与胶囊，模型行副标题除外
 * 〔助手「模型设置」同款结构的第 2 项，用户明令〕）。
 */
/** 页签 ①：模型选择分区（三个模型行）+ 模型参数分区（温度 / Top-p / 上下文压缩）。
 * 模型行 = **助手「模型设置」同款**：标题 + 副标题 + 模型宽胶囊气泡
 *  （[ModelCapsule] 公共件）；页签体**自持 Column**（spacedBy）：两分区间距由自己的 Column 给。 */
@Composable
internal fun GlobalModelTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val config = state.config
    val noneSelected = stringResource(R.string.global_config_none_selected)
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup(title = { Text(stringResource(R.string.global_config_section_model_select)) }) {
            item(
                onClick = { actions.openPicker(GlobalConfigPicker.ChatModel) },
                headlineContent = { Text(stringResource(R.string.global_config_chat_model)) },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_chat_model_desc,
                        modelName = state.chatModelName,
                        noneSelected = noneSelected,
                    )
                },
            )
            item(
                onClick = { actions.openPicker(GlobalConfigPicker.CompressModel) },
                headlineContent = { Text(stringResource(R.string.global_config_compress_model)) },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_compress_model_desc,
                        modelName = state.compressModelName,
                        noneSelected = noneSelected,
                    )
                },
            )
            item(
                onClick = { actions.openPicker(GlobalConfigPicker.ImageModel) },
                headlineContent = { Text(stringResource(R.string.global_config_image_model)) },
                supportingContent = {
                    ModelRowSupport(
                        descRes = R.string.global_config_image_model_desc,
                        modelName = state.imageModelName,
                        noneSelected = noneSelected,
                    )
                },
            )
        }
        GlobalModelParamsSection(config = config, actions = actions)
        GlobalCompressSection(config = config, actions = actions)
    }
}

/** 模型行副内容（助手「模型设置」同款）：副标题（labelMedium 次色）+ 模型宽胶囊气泡。 */
@Composable
private fun ModelRowSupport(descRes: Int, modelName: String?, noneSelected: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModelCapsule(modelName = modelName, noneText = noneSelected)
    }
}

/** 模型参数分区：温度 / Top-p（行尾值胶囊 + 密码锁滚轮，首档「关闭」）。 */
@Composable
private fun GlobalModelParamsSection(config: SessionConfig, actions: GlobalConfigActions) {
    val offLabel = stringResource(R.string.global_config_off)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_model_params)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.Temperature) },
            headlineContent = { Text(stringResource(R.string.global_config_temperature)) },
            trailingContent = { ValuePill(text = paramDisplay(config.temperature, offLabel)) },
        )
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.TopP) },
            headlineContent = { Text(stringResource(R.string.global_config_top_p)) },
            trailingContent = { ValuePill(text = paramDisplay(config.topP, offLabel)) },
        )
    }
}

/**
 * 「上下文压缩」分区：
 * ①压缩方式枚举居首（**存储派生，不新增键**：`trigger == OFF ⇔ 手动`、`> 0 ⇔ 自动`）；
 * ②触发比例（自动可改；手动模式下停用：整行不可点、胶囊「—」）；
 * ③保留比例（手动/自动共用——聊天页「立即压缩」同一把尺子）。
 */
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

/** 页签 ②：提示词注入分区（注入方式 / 预设 / 世界书 / 正则）——行样式 = 助手「Tavern 绑定」同款
 * （用户令：标题 + 宽胶囊〔绑定名或「未绑定」〕；点行开弹层、**长按 = 解绑**；
 *  预设永远有一份不设解绑，注入方式为二选一枚举）。 */
@Composable
internal fun GlobalInjectTab(state: GlobalConfigUiState, actions: GlobalConfigActions) {
    val noneBound = stringResource(R.string.global_config_none_binding)
    CardGroup(title = { Text(stringResource(R.string.global_config_section_inject)) }) {
        item(
            onClick = { actions.openPicker(GlobalConfigPicker.PromptMode) },
            headlineContent = { Text(stringResource(R.string.global_config_inject_mode)) },
            supportingContent = {
                WideCapsule(
                    text = stringResource(
                        if (state.config.promptMode == PromptMode.PRESET) R.string.global_config_prompt_mode_preset
                        else R.string.global_config_prompt_mode_simple,
                    ),
                    noneText = noneBound,
                )
            },
        )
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

/** 页签 ③：功能绑定分区。 */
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
