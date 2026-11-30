package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 内置默认助手 id：只能复制、不可删除
const val DEFAULT_ASSISTANT_ID = "a1"

// 旧版后台任务的持久化归属，仅供已有数据兼容。
const val SYSTEM_ASSISTANT_ID = "builtin_system"

// 自动压缩·触发比例的可选范围与档位；0 = 关闭自动压缩（各面共用口径，不得自写数字）
const val COMPRESS_TRIGGER_PERCENT_OFF = 0
const val COMPRESS_TRIGGER_PERCENT_MIN = 50
const val COMPRESS_TRIGGER_PERCENT_MAX = 95
const val COMPRESS_TRIGGER_PERCENT_STEP = 5

// 默认触发比例档位（75%）；兼容旧库落盘 0 时统一回落本默认档。
const val DEFAULT_COMPRESS_TRIGGER_PERCENT = 75

fun effectiveCompressTriggerPercent(configured: Int): Int =
    if (configured <= COMPRESS_TRIGGER_PERCENT_OFF) DEFAULT_COMPRESS_TRIGGER_PERCENT else configured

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
    // 压缩方式：true = 后台预压缩（预热区静默预热、到线秒切）；false = 触顶压缩（到线同步压缩）
    val compressPrecompact: Boolean = true,
    // 触发比例：越过「聊天模型窗口 × 本值%」动作一次（滞回）
    val compressTriggerPercent: Int = DEFAULT_COMPRESS_TRIGGER_PERCENT,
    // 折叠策略：压完保留本次实际上下文的百分之几作为原文（手动/自动共用）
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    // 压缩比：折叠区 ÷ 本值 = 摘要目标；越界由 CompressionPlanner 夹取
    val compressRatio: Int = DEFAULT_COMPRESS_RATIO,
    // ---- ST 组装管线绑定 ----
    // 助手级注入模式（路线唯一权威）：SIMPLE = 零注入，PRESET = 预设路线；生效值 = 会话覆盖 → 本值 → DEFAULT
    // 绑定的预设 id（软引用，"" = 回落内置默认预设；SIMPLE 模式绑定不消费）
    val presetId: String = "",
    // 助手级世界书总开关（管整坨私有世界书；全局引用项另由各自 enabled 决定）
    val worldBookEnabled: Boolean = true,
    // 助手级正则总开关（管整坨助手私有正则）
    val regexEnabled: Boolean = true,
    // 引用的全局世界书 id（连接表，按 sort_order 升序；私有书不在此列）
    val worldBookGroupIds: List<String> = emptyList(),
    // 引用的全局正则脚本 id（连接表，按 sort_order 升序）
    val regexGroupIds: List<String> = emptyList(),
    // ---- 流程编排绑定（runMode 永不从 flowId 推导，绑了图 ≠ 切流程模式） ----
    // 助手级执行模式出厂值（FREE = 保险丝默认；生效值 = 会话快照 → 本值 → RunMode.DEFAULT）
    val runMode: RunMode = RunMode.DEFAULT,
    // 绑定的流程图 id（软引用，"" = 未绑定；删图不动本字段）
    val flowId: String = "",
    val runInterventions: List<RunIntervention> = emptyList(),
    val videoProfileId: String = "",
)
