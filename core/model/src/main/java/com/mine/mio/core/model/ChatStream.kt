package com.mine.mio.core.model

import kotlinx.serialization.json.JsonObject

// 已组装好的提示消息（prompt 管线拼装，data 侧映射为 HTTP 报文）；三协议通用扁平表：
// 通用列承载三家共有语义，nativeBlocks 承载某一家专有且必须原样回传的块（各 wire 格式只发自己 protocol 那一份）
data class PromptMessage(
    val role: String,
    // 多个文本块（按序），发送时并列成多个 text 槽
    val texts: List<String>,
    val images: List<PromptImage> = emptyList(),
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    // 工具结果消息（role == "tool"）对应的函数名（Gemini 的 functionResponse.name 要函数名而非调用 id）
    val toolName: String? = null,
    // 协议专有块（原样透传）；默认空 = 该消息无专有块
    val nativeBlocks: List<NativeBlock> = emptyList(),
    // assistant 回合内容块的原始顺序（Claude 明令不得重排；由格式侧产出，发送侧原样回放）
    val blockOrder: List<BlockKind> = emptyList(),
    // 历史轮思考原文（回传专用）：OpenAI 格式映射 reasoning_content，其余格式不消费；空 = 无思考或不回传
    val reasoning: String = "",
    val videos: List<PromptVideo> = emptyList(),
)

// 协议原生内容块 = 原样透传格子：payload 是未解析的原始 JSON（签名是加密串，改写即坏）；
// 生命周期只在一次生成的内存工具回环内，不落库
data class NativeBlock(
    val protocol: ProviderType,
    val payload: JsonObject,
)

// 提示消息携带的图片引用，网络适配器按协议解析为内联内容或 HTTPS 地址。
data class PromptImage(val url: String)

data class PromptVideo(val url: String, val mime: String)

// 一次工具调用（归一 tool_calls 条目）；thoughtSignature = Gemini 专有 part 级签名（不回传即 400），仅内存回环内、不落库
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject,
    val thoughtSignature: String? = null,
)

// 服务端状态链续传锚点（OpenAI Responses `previous_response_id` / Gemini Interactions `previous_interaction_id`）
data class ServerStateResume(
    val previousId: String,
    val ancestorHash: String,
)

// 一次流式补全请求（不含 HTTP 细节）；modelId = 请求用模型名（wire id，非库主键）
data class ChatStreamRequest(
    val messages: List<PromptMessage>,
    val modelId: String,
    val provider: Provider,
    // null = 调用方未指定，该键不进请求体（例外：Claude 格式补必填默认值）
    val maxTokens: Int? = null,
    // 本轮可用的工具声明（非空时 data 层才写进请求体的 tools 字段；仅 OpenAI 兼容实现）
    val tools: List<ToolDefinition> = emptyList(),
    val temperature: Float? = null,
    val topP: Float? = null,
    // 附加请求体片段（JsonNull 键 = 从请求体摘除该键，嵌套递归摘除；null 片段 = 不注入）
    // 现唯一来源：模型级思考配置
    val extraBody: JsonObject? = null,
    val inputModalities: Set<Modality>? = null,
    val videoInputFormat: VideoInputFormat? = null,
    val nativeWebSearch: NativeWebSearch? = null,
    val modelKey: String = "",
    // 请求级钩子附加的自定义 HTTP 头（由四个流式格式化器透传）。
    val extraHeaders: Map<String, String> = emptyMap(),
    // 软着陆禁调标志：保留 tools 声明以保护 KV-Cache 且满足 Claude 历史 tool_use 校验，改由协议下发 tool_choice=none。
    val disableToolCalls: Boolean = false,
    // 是否启用流式传输（默认 true；保留给非流式探测/压缩路径）。
    val stream: Boolean = true,
    // 4 级方言合并产物（L1 协议默认 <- L2 Preset <- L3 provider.protocolConfig <- L4 model.capabilityConfig.dialect）。
    val resolvedProfile: DialectProfile? = null,
    // 可选服务端状态链续传锚点。
    val serverStateResume: ServerStateResume? = null,
) {
    // 返回生效的协议方言配置：优先使用调用方预解析的 4 级结果，缺失时回落提供商级解析。
    fun effectiveProfile(): DialectProfile = resolvedProfile ?: DialectProfile.resolve(provider)
}

fun ModelInfo.chatRequest(
    provider: Provider,
    messages: List<PromptMessage>,
    tools: List<ToolDefinition> = emptyList(),
    disableToolCalls: Boolean = false,
): ChatStreamRequest = ChatStreamRequest(
    messages = messages,
    modelId = wireId,
    provider = provider,
    maxTokens = maxOutputTokens,
    tools = tools,
    temperature = temperature,
    topP = topP,
    extraBody = (thinking ?: provider.type.defaultThinking()).buildExtraBody(),
    inputModalities = inputModalities,
    videoInputFormat = if (messages.any { it.videos.isNotEmpty() }) provider.resolveVideoInput(this) else null,
    nativeWebSearch = resolveNativeWebSearch(provider),
    modelKey = id,
    disableToolCalls = disableToolCalls,
    resolvedProfile = DialectProfile.resolve(provider, capabilityConfig),
)

// 流式事件（累积器据此逐字拼装正文/思考/工具调用）
sealed interface ChatStreamEvent {
    data class TextDelta(val text: String) : ChatStreamEvent
    data class ThinkingDelta(val text: String) : ChatStreamEvent

    // 模型刚发起一个工具调用（名字一到就发）：供 UI 立即渲染「工具进行中」行
    data class ToolCallStart(val name: String) : ChatStreamEvent

    // 本轮收到的一次/多个工具调用（流尾收齐后发出，供编排侧决定是否执行工具再发下一轮）
    data class ToolCalls(val calls: List<ToolCall>) : ChatStreamEvent

    // 本轮内容块的原始顺序（流尾发出），编排侧据此填 blockOrder 原样回放——Claude 明令不得重排
    data class ContentOrder(val kinds: List<BlockKind>) : ChatStreamEvent

    // 流结束：携带本次补全的 token 用量（服务端不回则为 null）
    data class Done(val usage: TokenUsage? = null, val paused: Boolean = false) : ChatStreamEvent

    // 协议专有块完整到达（流尾收齐后发出，供编排侧原样回传）；只驱动回传、不参与渲染
    data class NativeBlockReceived(val block: NativeBlock) : ChatStreamEvent

    data class SearchReport(val report: NativeSearchReport) : ChatStreamEvent

    // statusCode = HTTP 非 2xx 的状态码（无码 = null）；retryAfterMs = Retry-After 头（毫秒）；
    // shouldRetry = 服务端 x-should-retry 头（true/false/null）；errorBody = 非 2xx 有界错误响应体（供细粒度重试判定）
    data class Failed(
        val message: String,
        val statusCode: Int? = null,
        val retryAfterMs: Long? = null,
        val shouldRetry: Boolean? = null,
        val errorBody: String? = null,
    ) : ChatStreamEvent
}

// PromptMessage.blockOrder 的槽位类型（协议无关的粗分类；具体块由各 wire 格式还原）
enum class BlockKind { TEXT, TOOL, NATIVE }
