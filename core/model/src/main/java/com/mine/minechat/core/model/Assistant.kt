package com.mine.minechat.core.model

// 内置默认助手 id：只能复制、不可删除
const val DEFAULT_ASSISTANT_ID = "a1"

// 系统代理 id（框架派发后台事务的公共锚，如全局记忆沉淀）：列表不显、不可删；其名下只挂 MEMORY 会话
const val SYSTEM_ASSISTANT_ID = "builtin_system"

// 自动压缩·触发比例的可选范围与档位；0 = 关闭自动压缩（各面共用口径，不得自写数字）
const val COMPRESS_TRIGGER_PERCENT_OFF = 0
const val COMPRESS_TRIGGER_PERCENT_MIN = 50
const val COMPRESS_TRIGGER_PERCENT_MAX = 95
const val COMPRESS_TRIGGER_PERCENT_STEP = 5

// 切到「自动」时的默认触发档（OFF=手动，>0=自动）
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
// 助手级「系统提示」已移除（2026-11-06 用户令）：提示工程载体只剩角色卡（system_prompt = 卡字段 mainPromptOverride）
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
    // ---- 角色卡：扩展项 ----
    val nickname: String = "",
    val groupOnlyGreetings: List<String> = emptyList(),
    val alternateGreetings: List<String> = emptyList(),
    // ---- 角色卡：系统指令 ----
    val mainPromptOverride: String = "",
    val postHistoryInstructions: String = "",
    // ---- 角色卡：附加信息 ----
    val creatorNotes: String = "",
    val creator: String = "",
    val characterVersion: String = "",
    val source: String = "",
    val cardTags: List<String> = emptyList(),
    // ---- 其余 ----
    val background: String = "",
    val useGradientBackground: Boolean = false,
    val backgroundOpacity: Float = 1.0f,
    val localTools: List<String> = emptyList(),
    val enabledMcpTools: List<String> = emptyList(),
    // 绑定的知识库 id（软引用，"" = 未绑定；查不到即报未绑定）
    val knowledgeBaseId: String = "",
    // 绑定的工作环境 id（软引用，"" = 未绑定；工具查不到即报可读错误）
    val workenvId: String = "",
    // 绑定的生图模型 id（软引用，"" = 未绑定；generate_image 工具据此解析）
    val imageModelId: String = "",
    // ---- 自动压缩 ----
    // 压缩模型 id 的新会话默认值（软引用，"" = 未配置 ⇒ 压缩整体不可用）；运行期读会话快照，禁止直读
    val compressModelId: String = "",
    // 自动压缩触发比例：越过「聊天模型窗口 × 本值%」动作一次（滞回）；0 = 关闭自动
    val compressTriggerPercent: Int = COMPRESS_TRIGGER_PERCENT_OFF,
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
    val referencedWorldBookIds: List<String> = emptyList(),
    // 引用的全局正则脚本 id（连接表，按 sort_order 升序）
    val referencedRegexScriptIds: List<String> = emptyList(),
    // ---- 流程编排绑定（runMode 永不从 flowId 推导，绑了图 ≠ 切流程模式） ----
    // 助手级执行模式出厂值（FREE = 保险丝默认；生效值 = 会话快照 → 本值 → RunMode.DEFAULT）
    val runMode: RunMode = RunMode.DEFAULT,
    // 绑定的流程图 id（软引用，"" = 未绑定；删图不动本字段）
    val flowId: String = "",
)
