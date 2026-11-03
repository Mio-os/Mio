package com.mine.minechat.core.model

/**
 * 提供商 API 格式（新建弹窗四档）：OpenAI Chat Completions / OpenAI Responses / Google / Claude。
 * [defaultBaseUrl] / [defaultPath] 是该类型的默认连接地址与路径（对齐 MR `ProviderSetting`），
 * 创建时按所选格式各回填一份（见 `ProviderViewModel.onCreateConfirm`）。
 *
 * **两种 OpenAI 为什么分开**：`/chat/completions` 与 `/responses` 是**两套协议**——
 * 前者 `messages` + `choices[].delta`，后者 `input[]` + `response.output_text.delta` 语义事件；
 * 报文、流式事件、工具调用结构、思考字段全不同（详见 `OpenAiResponsesStreamFormat` KDoc）。
 * 同一个 baseUrl / key 可以指两套端点，故它们只差在「格式」这一档。
 *
 * **格式创建即定型**：它是提供商身份的一部分（决定端点、报文形态、模型目录口径），
 * 创建后不可更改——改格式 = 换协议 = 另一个提供商，只能删除重建。
 */
enum class ProviderType(val defaultBaseUrl: String, val defaultPath: String) {
    OpenAI("https://api.openai.com/v1", "/chat/completions"),
    OpenAIResponses("https://api.openai.com/v1", "/responses"),
    Google("https://generativelanguage.googleapis.com/v1beta", "/models"),
    Claude("https://api.anthropic.com/v1", "/messages"),
}

/**
 * 提供商**种类**：同一张 `provider` 表里区分「通用模型提供商」与「语音专用渠道」的唯一判据。
 *
 * - [MODEL]：对话 / 图像 / 嵌入 / 重排 共用的通用提供商（提供商页只管这一类）；
 * - [VOICE]：TTS / ASR 的专用连接（语音页创建与维护，与聊天提供商各自 UID、各自 key，
 *   永不互相匹配、永不出现在提供商页）。
 *
 * **必须显式落库**（`provider.provider_kind`）：不许用「挂了什么模型」反推——那正是历史上
 * 语音配置与聊天配置混在一起的根因。
 */
enum class ProviderKind {
    MODEL,
    VOICE;

    /** 该类提供商允许挂载的模型类型（仓库层守卫 + 模型编辑页类型候选共用）。 */
    fun allows(type: ModelType): Boolean = when (this) {
        MODEL -> type == ModelType.CHAT || type == ModelType.EMBEDDING ||
            type == ModelType.IMAGE || type == ModelType.RERANK
        VOICE -> type == ModelType.TTS || type == ModelType.ASR
    }

    /** 该类提供商可选的模型类型清单（顺序 = [ModelType] 声明序）。 */
    fun modelTypes(): List<ModelType> = ModelType.entries.filter { allows(it) }
}

/**
 * 提供商：名称 + 种类 + API 格式 + 连接配置 + 启用开关。
 *
 * 连接配置只有一份（[baseUrl] / [path] / [apiKey]）：[type] 在创建时选定后不再切换，
 * 旧设计里「按三种格式各存一份地址/路径、详情页切换」的三份缓存已随格式定型一并铲除。
 * 改格式的唯一路径 = 删除该提供商后重建。
 * [name] 只用于展示与**精确 slug/别名**图标匹配（不做模糊）；身份定位一律走 [id]
 * （模型归属 = `ModelInfo.providerId`，不按名查找）。
 *
 * [kind] 是**身份的一部分**（与 [type] 平级）：它决定这个连接归哪个页面管、能挂哪些模型；
 * 默认 [ProviderKind.MODEL] 只服务新建便捷，语音仓库必须显式写 [ProviderKind.VOICE]。
 */
data class Provider(
    val id: String,
    val name: String,
    val type: ProviderType,
    val baseUrl: String = "",
    val apiKey: String = "",
    val path: String = "",
    val enabled: Boolean = true,
    val kind: ProviderKind = ProviderKind.MODEL,
)