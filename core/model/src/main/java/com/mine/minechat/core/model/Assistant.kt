package com.mine.minechat.core.model

/** 内置默认助手 id：只能复制、不可删除（助手列表三点操作里不显示「删除」）。 */
const val DEFAULT_ASSISTANT_ID = "a1"

/**
 * 自动压缩·**触发比例**的可选范围与档位（方案 §1 档位表 / §3.5）。
 *
 * ⚠ 跨面共用口径的落点理由同 [COMPRESS_KEEP_PERCENT_MIN]（两个 feature 与引擎都依赖 `core:model`，
 * 各面**不得自写数字**）。
 * - [COMPRESS_TRIGGER_PERCENT_OFF] = 0 = **关闭自动压缩**（沿用旧 `compress_threshold == 0` 的开关语义），
 *   也是 `assistant.compress_trigger_percent` 的库默认值；
 * - 开启后档位 = `MIN..MAX` step `STEP`（`0` 不在 step 序列内，是「关闭」这一档本身）。
 */
const val COMPRESS_TRIGGER_PERCENT_OFF = 0
const val COMPRESS_TRIGGER_PERCENT_MIN = 50
const val COMPRESS_TRIGGER_PERCENT_MAX = 95
const val COMPRESS_TRIGGER_PERCENT_STEP = 5

/**
 * 自动压缩·**保留比例**的可选范围与默认档（方案 §1 档位表 / §3.5）。
 *
 * 保留 = **聊天模型上下文窗口的百分之几**（绝对 token 预算，不是「现有历史的 Y%」——后者在历史已超窗时
 * 保留 60% 仍超 ⇒ 每轮压，旧病复发）；保留段自链尾**按 token 累加**攒够为止 ⇒ **条数是算出来的结果**，
 * 不再是配置项（`compress_keep_count` 与「保留 N 条」概念一起退役）。
 *
 * ⚠ 三个常量是**跨面共用口径**：助手页滚轮与聊天页弹窗输入框各在一个 feature 里（feature 间禁止互相依赖），
 * 口径只能落在两者都依赖的 `core:model`；各面**不得自写数字**，否则同一条助手级参数会在两个面上
 * 可取值范围不同（静默不一致）。下限 5%：再小则保留段只剩链尾一两条（引擎另有「链尾那条无条件保留」
 * 护栏，但配到 0 等于每轮重压，无意义）。
 */
const val COMPRESS_KEEP_PERCENT_MIN = 5
const val COMPRESS_KEEP_PERCENT_MAX = 90
const val COMPRESS_KEEP_PERCENT_STEP = 5

/** 保留比例默认档（`assistant.compress_keep_percent` 的库默认值必须与之一致，见 `MIGRATION_22_23`）。 */
const val DEFAULT_COMPRESS_KEEP_PERCENT = 30

/**
 * 上下文压缩·摘要目标 token 的**可选范围与默认档**（方案 §7.1）。
 *
 * 一期本是「内置固定 1000」的代码常量（`TaskDefinitions.SUMMARY_TARGET_TOKENS`），
 * 2026-09-28 拍板改成**助手级可配**（向 MR 的 `{target_tokens}` 可调靠齐），常量随之落到 `core:model`
 * 供两个 feature（assistant / chat）与 `core:domain` 共用，口径同上（各面不得自写数字）。
 *
 * - 下限 200：与「每块摘要目标下限」`COMPRESS_CHUNK_MIN_TARGET_TOKENS` 同量级——再小则摘要无信息量，
 *   且分块时按块均分还会被那个下限夹住，配得比它小等于白配。
 * - 上限 8000：超过这个量级已不是「摘要」而是「转写」，且与触发线同量级 ⇒ 压完窗口几乎没瘦。
 *
 * ⚠ 默认档 = `assistant.compress_target_tokens` 的库默认值，二者必须一致（见 `MIGRATION_20_21`）。
 */
const val COMPRESS_TARGET_TOKENS_MIN = 200
const val COMPRESS_TARGET_TOKENS_MAX = 8000

/** 摘要目标 token 默认档。 */
const val DEFAULT_COMPRESS_TARGET_TOKENS = 1000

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
 * 助手（角色）：名称 + 头像标识 + 系统提示词 + 绑定模型。
 * [name] 同时是**角色卡的角色名称**（两者同源：助手列表展示名 = 角色名）。
 * 角色卡字段（对齐 MR 角色卡）：
 *  - 基础六项：[name] / [description] 角色描述 / [personality] 性格设定 / [scenario] 背景故事 /
 *    [firstMessage] 开场白 / [mesExamples] 对话示例；
 *  - 扩展项：[nickname] 昵称（替代 {{char}}）/ [groupOnlyGreetings] 群聊开场白 / [alternateGreetings] 备用开场白；
 *  - 系统指令：[mainPromptOverride]（覆盖预设 main prompt，简单模式下不生效）/ [postHistoryInstructions] 后置指令；
 *  - 附加信息：[creatorNotes] 备注 / [creator] 作者 / [characterVersion] 版本号 / [source] 来源 / [cardTags] 标签。
 * 其余字段：
 *  - [background] 是聊天页的背景图引用（不是人设，默认空 = 无背景）；
 *  - [useGradientBackground] 开启后聊天页用动态渐变背景（优先于 [background]）；
 *  - [backgroundOpacity] 背景图不透明度（0..1，仅 [background] 非空时生效）；
 *  - [temperature] / [topP] 采样参数（`null` = 关闭，不写进请求体；否则在各自取值区间内生效）。
 *  - [thinking] 助手级「思考」配置，**按 API 协议各一份**（OpenAI / Google / Claude 的请求体模板 + 档位表
 *    互不兼容，见 [ThinkingConfig]）；缺键 = 该协议未配置 ⇒ 请求时回退 [ProviderType.defaultThinking]。
 *    **绝不把默认写进这里**——存默认值会让后续修正默认模板对存量助手失效（2026-10-13 的 Gemini 400 即此类）。
 *  - [localTools] 开启的本地工具名列表（如 "moegirl"）；[enabledMcpTools] 开启的 MCP server id（server 级，勾选后其全部工具可用）。
 *  - [avatar] 头像图片引用（本地绝对路径或 URL），空 = 无头像、回落名称首字。
 *
 * ST 组装管线绑定（见 design/功能/ST组装管线/方案.md §3）：
 *  - [promptMode] 注入模式（**路线唯一权威**，见 [PromptMode]；SIMPLE = 零注入、绑定不消费）；
 *  - [presetId] 绑定的预设 id（软引用，"" = 回落内置默认预设；删预设不动此列，组装时跳过）；
 *  - [worldBookEnabled] / [regexEnabled] 助手级世界书 / 正则**总开关**（一个开关管整坨私有项，条目级开关在各明细表）；
 *  - [referencedWorldBookIds] / [referencedRegexScriptIds] 引用的**全局**世界书 / 正则 id（连接表
 *    assistant_world_book / assistant_regex_script 维护；私有项靠 owner_assistant_id 直接归属，不在此列）。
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
     * 助手级「思考」配置，**按 API 协议各一份**（键 = [ProviderType]）。空 Map = 三家全未配置。
     *
     * 读取口径（唯一）：`thinking[provider.type] ?: provider.type.defaultThinking()`——
     * 请求侧与页面侧**都必须**经此回退，不得各自造默认（两处不一致 = 页面显示的档位与实际发出的请求不符）。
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
     * 删模型/删提供商时由 `AssistantDao.clearOrphanModelRefs` 主动清空；查到悬空由工具报可读错误（对齐 [compressModelId] 清理先例）。
     */
    val imageModelId: String = "",
    // ---- 自动压缩（详见 design/功能/自动压缩/方案.md §1/§3） ----
    /**
     * 压缩用的模型 id 的**新会话默认值**（软引用，"" = 未配置 ⇒ 压缩整体不可用：手动入口置灰、自动不触发）。
     * ⚠ 运行期取值经 `TaskModelResolver.compressModelId(sessionConfig)` 读会话快照（无会话才回退本字段）；
     * 禁止在引擎/调用点直读本字段——二期落全局默认层时，只喂 `globalDefault` + 加设置 UI 即可零改动。
     */
    val compressModelId: String = "",
    /**
     * 自动压缩的**触发比例**：窗口内已用 token 越过「分母 × 本值%」才动作一次，压完静止直到再次越线（滞回，方案 §5.1）。
     * **0 = 关闭自动**（[COMPRESS_TRIGGER_PERCENT_OFF]，也是库列默认值）。
     *
     * ⚠ 分母是**聊天模型**（[modelId] 指向那行的窗口）——**不是**压缩模型：二者常差十倍
     * （200k 聊天 + 4k 压缩是最常见组合，方案 D1）。分母一律经 `TaskModelResolver.chatWindowTokens` 取。
     */
    val compressTriggerPercent: Int = COMPRESS_TRIGGER_PERCENT_OFF,
    /** 折叠策略：压完**保留窗口的百分之几**作为原文（token 预算，手动/自动共用同一口径，算术见方案 §3.3）。 */
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    /**
     * 摘要目标 token（提示词里的 `{{target_tokens}}`）：压出来的那一段摘要控制在多大，
     * 同时是**门禁④**的加数（`压后 = 压前估算 − 折叠区 + 本值 ≤ 上限`，方案 §3.3）与分块时每块目标的分子（§7.3）。
     * ≤0 或越界一律由 `CompressionPlanner` 回落 [DEFAULT_COMPRESS_TARGET_TOKENS]，取值范围见 [COMPRESS_TARGET_TOKENS_MIN]。
     */
    val compressTargetTokens: Int = DEFAULT_COMPRESS_TARGET_TOKENS,
    // ---- ST 组装管线绑定（详见 design/功能/ST组装管线/方案.md §3） ----
    /**
     * 助手级注入模式（路线唯一权威，铁律 → st-boundary.md §1 第 5 条）：SIMPLE = 简单路线（零注入，
     * 绑定不消费）；PRESET = 预设路线（载荷按 会话绑定 → 本绑定 → 内置默认预设 解析）。
     * 生效值 = 会话覆盖 → 本值 → [PromptMode.DEFAULT]（SIMPLE，永久默认 = 保险丝）。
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
