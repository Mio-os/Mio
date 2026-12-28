package com.mine.mio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 声明式风格微调参数强类型值（持久化键 `style_tuning_v1`）。
 * `FloatVal` 在编解码与老存档迁移阶段须过滤 `NaN` / `Infinity`，避免非有限浮点破坏序列化或布局计算。
 */
@Serializable
sealed interface StyleTuningValue {
    @Serializable
    @SerialName("float")
    data class FloatVal(val value: Float) : StyleTuningValue

    @Serializable
    @SerialName("bool")
    data class BoolVal(val value: Boolean) : StyleTuningValue

    @Serializable
    @SerialName("text")
    data class TextVal(val value: String) : StyleTuningValue
}
