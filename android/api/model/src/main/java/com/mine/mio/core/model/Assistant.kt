package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 内置默认助手 id：只能复制、不可删除
const val DEFAULT_ASSISTANT_ID = "a1"

// 预压缩·触发比例的可选范围与档位（后台静默压；0 = 关闭，各面共用口径，不得自写数字）
const val COMPRESS_PRECOMPACT_PERCENT_OFF = 0
const val COMPRESS_PRECOMPACT_PERCENT_MIN = 30
const val COMPRESS_PRECOMPACT_PERCENT_MAX = 90
const val COMPRESS_PRECOMPACT_PERCENT_STEP = 5

// 预压缩默认档位（50%，对应三层上下文漏斗 L2 批量观察遮蔽，可在配置页动态调整）
const val DEFAULT_COMPRESS_PRECOMPACT_PERCENT = 50

// 触顶压缩·触发比例的可选范围与档位（前台同步阻塞压；0 = 关闭，各面共用口径，不得自写数字）
const val COMPRESS_TRIGGER_PERCENT_OFF = 0
const val COMPRESS_TRIGGER_PERCENT_MIN = 50
const val COMPRESS_TRIGGER_PERCENT_MAX = 95
const val COMPRESS_TRIGGER_PERCENT_STEP = 5

// 触顶压缩默认档位（75%）
const val DEFAULT_COMPRESS_TRIGGER_PERCENT = 75

// 自动压缩·保留比例的可选范围与默认档（各面共用口径，不得自写数字）
const val COMPRESS_KEEP_PERCENT_MIN = 5
const val COMPRESS_KEEP_PERCENT_MAX = 90
const val COMPRESS_KEEP_PERCENT_STEP = 5

// 保留比例默认档：留得厚、压得少是更安全的一侧
const val DEFAULT_COMPRESS_KEEP_PERCENT = 40

// 上下文压缩·压缩比的可选范围与默认档：折叠区 ÷ 压缩比 = 摘要目标（无量纲）；默认档与 SessionConfig 落库默认一致
const val COMPRESS_RATIO_MIN = 2
const val COMPRESS_RATIO_MAX = 100
const val COMPRESS_RATIO_STEP = 1

// 压缩比默认档（30:1）
const val DEFAULT_COMPRESS_RATIO = 30

// 采样参数取值区间（温度 / Top-p）：助手页滚轮与聊天面板「采样」弹窗共用同一口径；null = 关闭
const val SAMPLING_TEMPERATURE_MIN = 0f
const val SAMPLING_TEMPERATURE_MAX = 2f
const val SAMPLING_TOP_P_MIN = 0f
const val SAMPLING_TOP_P_MAX = 1f

// 助手（角色卡）：身份 + 头像 + 角色卡基础六项与备用开场白；name 同时是角色卡的角色名。
// 运行期配置全部归属二层配置体系（GLOBAL → SESSION），助手不再承载模型/工具/压缩/预设等任何运行参数。
@Serializable
data class Assistant(
    val id: String = "",
    val name: String,
    val avatar: String = "",
    // ---- 角色卡：基础六项（name 即角色名，不重复存） ----
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val mesExamples: String = "",
    // ---- 角色卡：备用开场白 ----
    val alternateGreetings: List<String> = emptyList(),
) {
    companion object {
        // 未挂载角色卡时的空角色占位（所有卡字段与 id 均为空串，零提示词注入、零私有正则）。
        val NONE = Assistant(id = "", name = "", avatar = "")
    }
}
