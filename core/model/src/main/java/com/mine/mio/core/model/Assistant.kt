package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 内置默认助手 id：只能复制、不可删除
const val DEFAULT_ASSISTANT_ID = "a1"

// 预压缩·触发比例的可选范围与档位（后台静默压；0 = 关闭，各面共用口径，不得自写数字）
const val COMPRESS_PRECOMPACT_PERCENT_OFF = 0
const val COMPRESS_PRECOMPACT_PERCENT_MIN = 30
const val COMPRESS_PRECOMPACT_PERCENT_MAX = 90
const val COMPRESS_PRECOMPACT_PERCENT_STEP = 5

// 预压缩默认档位（50%）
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

// 助手（角色）：身份 + 角色卡 + 绑定模型 + ST 绑定 + 压缩配置；name 同时是角色卡的角色名
// 提示工程载体只剩预设（2026-11-11 用户令）：卡字段 mainPromptOverride/postHistoryInstructions 等九项已删，
// 系统提示由用户在预设里自己写；流程节点同律绑预设（不经助手），分支路由指令走管线级 systemPromptOverride 通道
@Serializable
data class Assistant(
    val id: String,
    val name: String,
    val avatar: String,
    val modelId: String,
    // ---- 角色卡：基础六项（name 即角色名，不重复存） ----
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "",
    val mesExamples: String = "",
    // ---- 角色卡：备用开场白 ----
    val alternateGreetings: List<String> = emptyList(),
    // ---- 其余 ----
    val background: String = "",
    val useGradientBackground: Boolean = false,
    val backgroundOpacity: Float = 1.0f,
    val localTools: List<String> = emptyList(),
    // 绑定的知识库 id（软引用，"" = 未绑定；查不到即报未绑定）
    val knowledgeBaseId: String = "",
    // 绑定的工作环境 id（软引用，"" = 未绑定；工具查不到即报可读错误）
    val workenvId: String = "",
    // 绑定的生图模型 id（软引用，"" = 未绑定；generate_image 工具据此解析）
    val imageModelId: String = "",
    val advancedImageProfileId: String = "",
    // ---- 上下文压缩 ----
    // 压缩模型 id（软引用，"" = 留空默认复用当前聊天模型；指定后优先使用该模型）；运行期读会话快照
    val compressModelId: String = "",
    // 预压缩比例：回复结束后越过「聊天模型窗口 × 本值%」即在后台静默压缩并直接落摘要行；0 = 关闭预压缩
    val compressPrecompactPercent: Int = DEFAULT_COMPRESS_PRECOMPACT_PERCENT,
    // 触顶压缩比例：发消息前越过「聊天模型窗口 × 本值%」时占用前台 UI 同步阻塞压缩；0 = 关闭触顶压缩
    val compressTriggerPercent: Int = DEFAULT_COMPRESS_TRIGGER_PERCENT,
    // 折叠策略：压完保留本次实际上下文的百分之几作为原文（手动/自动共用）
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    // 压缩比：折叠区 ÷ 本值 = 摘要目标；越界由 CompressionPlanner 夹取
    val compressRatio: Int = DEFAULT_COMPRESS_RATIO,
    // ---- 提示词与显示正则绑定 ----
    // 绑定的预设 id（软引用，"" = 回落内置默认预设）
    val presetId: String = "",
    // 助手级显示正则总开关
    val regexEnabled: Boolean = true,
    // 引用的全局显示正则组 id（按 sort_order 升序）
    val regexGroupIds: List<String> = emptyList(),
    val videoProfileId: String = "",
    // 按需挂载的 opt_in 钩子有序列表（元素为 "pluginId:handler" 或 "pluginId"，顺序即执行顺序）。
    val enabledHooks: List<String> = emptyList(),
)
