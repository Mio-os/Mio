package com.mine.minechat.core.model

/** 内置默认助手 id：只能复制、不可删除（助手列表三点操作里不显示「删除」）。 */
const val DEFAULT_ASSISTANT_ID = "a1"

/**
 * 自动压缩·触发比例的可选范围与档位。
 *
 * 0 = 关闭自动压缩（[COMPRESS_TRIGGER_PERCENT_OFF]，也是库默认值）；开启后档位 = MIN..MAX step STEP。
 * 跨面共用口径落在 `core:model`，各面不得自写数字。
 */
const val COMPRESS_TRIGGER_PERCENT_OFF = 0
const val COMPRESS_TRIGGER_PERCENT_MIN = 50
const val COMPRESS_TRIGGER_PERCENT_MAX = 95
const val COMPRESS_TRIGGER_PERCENT_STEP = 5

/**
 * 切到「自动」时的默认触发档。`OFF ⇔ 手动`、`> 0 ⇔ 自动`——枚举是存储派生值，不新增键。
 */
const val DEFAULT_COMPRESS_TRIGGER_PERCENT = 75

/**
 * 自动压缩·保留比例的可选范围与默认档。
 *
 * 保留 = 本次实际上下文的百分之几，逐字原封不动。保留段自链尾按 token 累加，
 * 边界取离目标最近的一侧（条数是算出来的结果，不是配置项）。
 * 跨面共用口径落在 `core:model`，各面不得自写数字。下限 5%：再小则只剩链尾一两条。
 */
const val COMPRESS_KEEP_PERCENT_MIN = 5
const val COMPRESS_KEEP_PERCENT_MAX = 90
const val COMPRESS_KEEP_PERCENT_STEP = 5

/** 保留比例默认档：留得厚、压得少是更安全的一侧（丢多了掉分远大于腾不出空间）。 */
const val DEFAULT_COMPRESS_KEEP_PERCENT = 40

/**
 * 上下文压缩·压缩比的可选范围与默认档。
 *
 * 语义：折叠区 ÷ 压缩比 = 摘要目标。配 30 = 30:1（30 万压成 1 万、3 万压成 1000）。
 * 无量纲比值，与窗口大小无关——这正是它取代绝对 token 的原因。
 *
 * 下限 2：压成一半已接近「没压」。上限 100：再高已近乎「只留标题」，摘要失去续聊价值。
 * 默认 30 落在业界区间中低位（更保守、丢得更少）。
 * 默认档 = `SessionConfig.compressRatio` 的落库默认值，二者必须一致。
 */
const val COMPRESS_RATIO_MIN = 2
const val COMPRESS_RATIO_MAX = 100
const val COMPRESS_RATIO_STEP = 1

/** 压缩比默认档（30:1）。 */
const val DEFAULT_COMPRESS_RATIO = 30

/**
 * 采样参数取值区间（温度 / Top-p）：**助手页滚轮与聊天面板「采样」弹窗共用同一口径**，
 * 各面**不得自写数字**（同 COMPRESS_* 先例——同一参数两面可取值范围不同 = 静默不一致）。
 * `null` 不在此区间语义内：null = 关闭 = 该键不进请求体。
 */
const val SAMPLING_TEMPERATURE_MIN = 0f
const val SAMPLING_TEMPERATURE_MAX = 2f
const val SAMPLING_TOP_P_MIN = 0f
const val SAMPLING_TOP_P_MAX = 1f

/**
 * 助手（角色）：身份 + 角色卡 + 绑定模型 + ST 绑定 + 压缩配置。
 * [name] 同时是角色卡的角色名（助手列表展示名 = 角色名）。
 * 各字段语义见下方逐项 KDoc；跨面共用口径见 `core:model` 顶部常量。
 */
data class Assistant(
    val id: String,
    val name: String,
    val avatar: String,
    val systemPrompt: String,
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
    val temperature: Float? = null,
    val topP: Float? = null,
    /**
     * 助手级「思考」配置，按 API 协议各一份（键 = [ProviderType]）。空 Map = 三家全未配置。
     *
     * 读取口径（唯一）：`thinking[provider.type] ?: provider.type.defaultThinking()`，
     * 请求侧与页面侧都必须经此回退。**不要把默认写进这里**——存了默认值会让后续修正架构对存量助手失效。
     * 页面「当前协议」由 `assistant.modelId → model.providerId → provider.type` 解析。
     */
    val thinking: Map<ProviderType, ThinkingConfig> = emptyMap(),
    val localTools: List<String> = emptyList(),
    val enabledMcpTools: List<String> = emptyList(),
    /** 绑定的知识库 id（软引用，"" = 未绑定；删库不动此列，search_knowledge 查不到即报未绑定，对齐 [presetId] 先例）。 */
    val knowledgeBaseId: String = "",
    /** 绑定的工作环境 id（软引用，"" = 未绑定；删工作区不动此列，workenv_* 工具查不到即报可读错误，对齐 [knowledgeBaseId] 先例）。 */
    val workenvId: String = "",
    /**
     * 绑定的生图模型 id（软引用，"" = 未绑定；`generate_image` 工具据此解析生图模型与 provider）。
     * 删模型 / 提供商时由 `AssistantDao.clearOrphanModelRefs` 清空；悬空由工具报可读错误。
     */
    val imageModelId: String = "",
    // ---- 自动压缩（详见 design/功能/自动压缩/方案.md §1/§3） ----
    /**
     * 压缩模型 id 的新会话默认值（软引用，"" = 未配置 ⇒ 压缩整体不可用）。
     * 运行期取值必须经 `TaskModelResolver.compressModelId(sessionConfig)` 读会话快照，禁止直读本字段。
     */
    val compressModelId: String = "",
    /**
     * 自动压缩的触发比例：已用 token 越过「窗口 × 本值%」才动作一次，压完静止直到再次越线（滞回）。
     * 0 = 关闭自动（[COMPRESS_TRIGGER_PERCENT_OFF]，也是库列默认值）。
     *
     * 分母是**聊天模型**的窗口（不是压缩模型，二者常差十倍），一律经 `TaskModelResolver.chatWindowTokens` 取。
     */
    val compressTriggerPercent: Int = COMPRESS_TRIGGER_PERCENT_OFF,
    /** 折叠策略：压完保留**本次实际上下文**的百分之几作为原文（逐字不动），手动/自动共用同一口径。 */
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    /**
     * **压缩比**：`折叠区 ÷ 本值 = 摘要目标`。配 30 = 30:1（30 万压成 1 万）。
     * 无量纲，与窗口无关。同时是门禁 ④ 的加数与分块时每块目标的分子。
     * 越界由 `CompressionPlanner.effectiveRatio` 夹取，取值范围见 [COMPRESS_RATIO_MIN]。
     */
    val compressRatio: Int = DEFAULT_COMPRESS_RATIO,
    // ---- ST 组装管线绑定（详见 design/功能/ST组装管线/方案.md §3） ----
    /**
     * 助手级注入模式（路线唯一权威）：SIMPLE = 零注入、绑定不消费；PRESET = 预设路线
     * （载荷按 会话绑定 → 本绑定 → 内置默认预设 解析）。
     * 生效值 = 会话覆盖 → 本值 → [PromptMode.DEFAULT]。
     */
    val promptMode: PromptMode = PromptMode.DEFAULT,
    /** 绑定的预设 id（软引用，"" = 未显式绑定 ⇒ PRESET 模式下回落内置默认预设 [BUILTIN_PRESET_ID]；SIMPLE 模式绑定不消费）。 */
    val presetId: String = "",
    /** 助手级世界书总开关（管整坨私有世界书；全局引用项另由各自 enabled 决定）。 */
    val worldBookEnabled: Boolean = true,
    /** 助手级正则总开关（管整坨助手私有正则）。 */
    val regexEnabled: Boolean = true,
    /** 引用的全局世界书 id（连接表 assistant_world_book，按 sort_order 升序；私有书不在此列）。 */
    val referencedWorldBookIds: List<String> = emptyList(),
    /** 引用的全局正则脚本 id（连接表 assistant_regex_script，按 sort_order 升序）。 */
    val referencedRegexScriptIds: List<String> = emptyList(),
)