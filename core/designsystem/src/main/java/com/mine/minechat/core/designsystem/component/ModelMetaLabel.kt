package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.model.ModelAbility
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality

/**
 * 模型元数据 → 中文标签映射（类型/模态/能力）。
 * 提供商详情（表单/卡片/挑选器）、模型列表、聊天模型弹层共用，故上提至公共 ui/component（design/claude/ui-rules.md §1）。
 */
@Composable
fun modelTypeLabel(type: ModelType): String = when (type) {
    ModelType.CHAT -> stringResource(R.string.model_type_chat)
    ModelType.EMBEDDING -> stringResource(R.string.model_type_embedding)
    ModelType.IMAGE -> stringResource(R.string.model_type_image)
    ModelType.RERANK -> stringResource(R.string.model_type_rerank)
}

@Composable
fun modalityLabel(modality: Modality): String = when (modality) {
    Modality.TEXT -> stringResource(R.string.model_modality_text)
    Modality.IMAGE -> stringResource(R.string.model_modality_image)
}

@Composable
fun abilityLabel(ability: ModelAbility): String = when (ability) {
    ModelAbility.TOOL -> stringResource(R.string.model_ability_tool)
    ModelAbility.REASONING -> stringResource(R.string.model_ability_reasoning)
}

/** 模型类型 → 标签短标（Chat/Embed/Image/Rerank，英文短标）：[ModelMetaTags] 首位「类型」标签专用。 */
@Composable
fun modelTypeTagText(type: ModelType): String = when (type) {
    ModelType.CHAT -> stringResource(R.string.model_tag_chat)
    ModelType.EMBEDDING -> stringResource(R.string.model_tag_embed)
    ModelType.IMAGE -> stringResource(R.string.model_tag_image)
    ModelType.RERANK -> stringResource(R.string.model_tag_rerank)
}

/** 模型除「类型」外是否还有语义标签（视觉/出图/工具/推理/上下文窗口）；当前无消费方
 *  （标签行已不渲染上下文窗口标，本函数保留旧判据集不跟进）。 */
fun ModelInfo.hasExtraTags(): Boolean =
    type == ModelType.CHAT && (
        Modality.IMAGE in inputModalities ||
        Modality.IMAGE in outputModalities ||
        ModelAbility.TOOL in abilities ||
        ModelAbility.REASONING in abilities ||
        contextTokens > 0
    )