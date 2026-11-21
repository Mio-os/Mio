package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Modality

// 模型元数据 → 中文标签映射（类型/模态），多处消费的公共件
@Composable
fun modelTypeLabel(type: ModelType): String = when (type) {
    ModelType.CHAT -> stringResource(R.string.model_type_chat)
    ModelType.EMBEDDING -> stringResource(R.string.model_type_embedding)
    ModelType.IMAGE -> stringResource(R.string.model_type_image)
    ModelType.RERANK -> stringResource(R.string.model_type_rerank)
    ModelType.TTS -> stringResource(R.string.model_type_tts)
    ModelType.ASR -> stringResource(R.string.model_type_asr)
}

@Composable
fun modalityLabel(modality: Modality): String = when (modality) {
    Modality.TEXT -> stringResource(R.string.model_modality_text)
    Modality.IMAGE -> stringResource(R.string.model_modality_image)
    Modality.AUDIO -> stringResource(R.string.model_modality_audio)
}