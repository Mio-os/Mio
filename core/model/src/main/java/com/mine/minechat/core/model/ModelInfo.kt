package com.mine.minechat.core.model

/**
 * 模型类型（对齐 MR ModelType，M5 起扩语音两档）。
 *
 * 类型是「能力」而不是「服务」：同一个 provider（连接+密钥）下可以并存 CHAT / EMBEDDING /
 * RERANK / IMAGE / TTS / ASR 多行；`provider` 表不再按能力分家。
 */
enum class ModelType { CHAT, EMBEDDING, IMAGE, RERANK, TTS, ASR }

/**
 * 模型**未手填**上下文窗口（[ModelInfo.contextTokens] == 0）时的生效默认值（用户令：
 * 「所有模型统一 262000，个别想用别的自己去配」）。
 *
 * 只是**消费侧兜底**：不落库、不改写用户已填的值；模型行查不到时仍是 0（= 压缩不可用，见
 * `TaskModelResolver.chatWindowTokens`）。消费点 = 自动压缩分母 + 工具循环预算。
 */
const val DEFAULT_CONTEXT_TOKENS = 262_000

/** 输入 / 输出模态。AUDIO = 语音（TTS 输出 / ASR 输入）。 */
enum class Modality { TEXT, IMAGE, AUDIO }

/** 模型能力。 */
enum class ModelAbility { TOOL, REASONING }

/**
 * 模型信息：所属提供商 + 类型 / 输入输出模态 / 能力。
 *
 * 身份三键：
 *  - [id]：主键/身份 = 随机 UUID（存量行为旧 wire 名，v17 迁移原样保留，永远可当主键用）；
 *    全项目一切引用（选中态 / 助手默认模型 / 会话·消息记录 / 知识库嵌入·精排绑定）只存它。
 *  - [wireId]：请求用模型名（wire id，如 "gpt-4o"），只进 API 请求体与 {{model}} 宏，**绝不当身份**；
 *    同一提供商下 (providerId, wireId) 唯一（仓库层 upsert 判重）。
 *  - [providerId]：归属提供商主键（对齐 model 表 FK）；[providerName] 仅为展示/品牌图标匹配
 *    由仓库 join 填充，**禁止拿它定位提供商**（历史缺陷：getByName 重名坍缩，已铲除）。
 *
 * [name] 为显示名。
 */
data class ModelInfo(
    val id: String,
    val wireId: String,
    val name: String,
    val providerId: String,
    val providerName: String = "",
    val type: ModelType = ModelType.CHAT,
    val inputModalities: Set<Modality> = setOf(Modality.TEXT),
    val outputModalities: Set<Modality> = setOf(Modality.TEXT),
    val abilities: Set<ModelAbility> = emptySet(),
    /**
     * 模型级上下文窗口（token 数，用户手填的纯数字）；**0 = 未手填** ⇒ 消费侧按
     * [DEFAULT_CONTEXT_TOKENS]（262000）生效，填了正数则用户值优先。
     *
     * 消费点 = 自动压缩分母（`TaskModelResolver.chatWindowTokens`）+ 工具循环预算；
     * 模型行查不到（未选 / 已删）时窗口仍是 0，压缩整体不可用。
     * 见 `design/docs/上下文压缩实现.md`。
     */
    val contextTokens: Int = 0,
    /**
     * 模型级思考配置（请求体模板 / 档位表 / 选中档）；**null = 跟随该模型所属提供商类型的默认**
     * （[ProviderType.defaultThinking]）。协议由模型归属的提供商决定，故一个模型只需一份。
     *
     * 消费点 = 请求体 `extraBody`（见 `ChatGenerationRunner`）；改动对使用该模型的所有会话**实时生效**，
     * 不进入会话快照。非 CHAT 模型不使用本字段。
     */
    val thinking: ThinkingConfig? = null,
    /**
     * 能力私有参数 JSON（非 CHAT 用；空串 = 无）。
     *
     * 形状由 [type] 决定：TTS = `{protocol,path,voice,format,maxCharsPerSegment}`；
     * ASR = `{protocol,path,language,prompt}`；未来 IMAGE/VIDEO 各放各的（size/steps/duration…）。
     * **禁止放任何密钥/token**——秘密只准住 `provider.api_key`。
     */
    val capabilityConfig: String = "",
) {
    /**
     * 显示名唯一口径：[name] 空白回落 [wireId]。全项目模型名解析只准用本属性（消费点不得再各写回退链）；
     * 「模型已删回退裸 id」等更外层回落由调用点自定。{{model}} 宏与请求体仍用 [wireId]，与此无关。
     */
    val displayName: String get() = name.takeIf { it.isNotBlank() } ?: wireId
}

/**
 * 聊天侧可选模型清单：只留 CHAT 类型。
 * 主聊天页模型弹层 / 助手「聊天模型」/「压缩模型」三处消费同一判据（两次法则上提到本纯 Kotlin 层）；
 * 嵌入/重排归知识库弹层自过滤（EMBEDDING/RERANK），生图暂无技术消费。
 * ⚠ 只用于「可挑选清单」；已绑定模型的**名字解析**必须仍用全量清单（绑到非聊天模型也要能显名）。
 */
fun List<ModelInfo>.chatSelectable(): List<ModelInfo> = filter { it.type == ModelType.CHAT }