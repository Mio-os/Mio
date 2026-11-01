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
 * 提供商：名称 + API 格式 + 连接配置 + 启用开关。
 *
 * 连接配置只有一份（[baseUrl] / [path] / [apiKey]）：[type] 在创建时选定后不再切换，
 * 旧设计里「按三种格式各存一份地址/路径、详情页切换」的三份缓存已随格式定型一并铲除。
 * 改格式的唯一路径 = 删除该提供商后重建。
 * [name] 只用于展示与**精确 slug/别名**图标匹配（不做模糊）；身份定位一律走 [id]
 * （模型归属 = `ModelInfo.providerId`，不按名查找）。
 */
data class Provider(
    val id: String,
    val name: String,
    val type: ProviderType,
    val baseUrl: String = "",
    val apiKey: String = "",
    val path: String = "",
    val enabled: Boolean = true,
)