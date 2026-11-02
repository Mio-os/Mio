package com.mine.minechat.core.model

import kotlinx.serialization.json.JsonObject

/**
 * 已组装好的提示消息（由 prompt 管线拼装，data 侧直接映射为 HTTP 报文）。
 * [role] 用 OpenAI 兼容约定：`system` / `user` / `assistant` / `tool`（工具结果回填）。
 * [toolCalls] 仅在 assistant 消息上非空（上轮模型发起的工具调用，回传下一轮）；[toolCallId] 仅在 `role == "tool"` 的结果消息上非空（对齐调用 id）。
 *
 * **三协议通用扁平表**：
 * 通用列（[role]/[texts]/[images]/[toolCalls]/[toolCallId]）承载三家**共有**的语义，任何一家都用得上；
 * [nativeBlocks] 承载**某一家专有、且必须原样回传**的块（如 Claude 的 thinking+signature）。
 * 两家分开的理由：专有块塞进通用列会污染语义（Claude 的 thinking 不是「文本」，也不是「工具调用」）；
 * 而并集口径要求**不丢信息**——公约数口径会把 Claude 的签名直接切掉，等于没修。
 * 各 wire 格式**只取自己 [NativeBlock.protocol] 那一份**，故 Claude 的块绝不会串进 Gemini 请求体。
 */
data class PromptMessage(
    val role: String,
    /** 多个文本块（按序：文件内容各一块、手打文字一块），发送时并列成多个 text 槽，不再提前拼成一个字符串。 */
    val texts: List<String>,
    val images: List<PromptImage> = emptyList(),
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    /**
     * 工具结果消息（`role == "tool"`）对应的**函数名**。
     *
     * 为什么单列：[toolCallId] 是**调用 id**（如 `call_43493`），而 Gemini 的 `functionResponse.name`
     * 要的是**函数名**（如 `get_weather`）——真机实证拿 id 充数即 400
     * （`function_response.name: Name cannot be empty.`）。两者语义不同，不可互替。
     */
    val toolName: String? = null,
    /** 协议专有块（原样透传）；见类 KDoc。默认空 = 该消息无专有块。 */
    val nativeBlocks: List<NativeBlock> = emptyList(),
    /**
     * assistant 回合内容块的**原始顺序**。
     *
     * 为什么必须存顺序：官方明令「最新 assistant 消息内 thinking 块的序列必须与模型生成时一致，
     * **不得重排**、编辑或部分丢弃」，且思考块要**与它当初伴随的 tool_use 块一起**回传。
     * 只按类型分组输出（natives → texts → toolCalls）在 `text, thinking, tool_use` 这类交错回合下
     * 会**改写序列** ⇒ 400。故顺序单独成列，由发送侧原样回放。
     *
     * 取值来源：Claude 的 `content_block_start` 自带 `index`（协议原始块位次），最精确；
     * 故顺序由**格式侧**产出（见 [ChatStreamEvent.ContentOrder]），编排侧只搬运。
     * 粗粒度三元组够用：同一类块之间的相对顺序天然由各自列表的追加顺序保序，回放时按类游标推进即可。
     */
    val blockOrder: List<BlockKind> = emptyList(),
)

/**
 * 协议原生内容块 = 扁平表里的「**原样透传格子**」。
 *
 * [payload] 是**未经解析的原始 JSON**，落表与出表都不改写：签名是加密串，任何再序列化/字段重排都可能破坏它，
 * 故本类型只做搬运、不做理解（对齐官方 SDK 的 `content: response.content` 原样 echo 思路）。
 *
 * [protocol] = 该块由哪家产出；各 wire 格式**只发自己那一份**（Claude 格式只发 `protocol == Claude`），
 * 从而专有块永不串味到别家请求体（否则即 proto-JSON 未知字段 400）。
 *
 * 生命周期：只在**一次生成的内存工具回环**内。官方只校验当前 turn，历史 turn 允许省略 ⇒ **不落库**。
 */
data class NativeBlock(
    val protocol: ProviderType,
    val payload: JsonObject,
)

/** 一条提示消息携带的图片：仅存 `file://` 地址，base64 压缩编码由 network 层完成。 */
data class PromptImage(val url: String)

/**
 * 一次工具调用（归一当前模型返回的 `tool_calls` 条目）；[arguments] 用 JsonObject 承载，各 provider 序列化时自行转字符串/对象。
 *
 * [thoughtSignature] = **Gemini 专有**的 part 级签名（响应里与 `functionCall` 同级的 `thoughtSignature` 字段）：
 * Gemini 3 对**当前 turn 内**每个 functionCall 强制校验，不回传即 400（并行调用时只有第一个 FC part 带签名，
 * 其余为 null = 不写该键）；Gemini 2.5 可选。OpenAI/Claude 恒 null（两家无此字段）。
 * 生命周期只在**一次生成的内存工具回环**内——官方只校验当前 turn，历史 turn 不校验，故**不落库**。
 */
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject,
    val thoughtSignature: String? = null,
)

/** 一次流式补全请求（不含 HTTP 细节；data 层解析 [provider] 的格式/地址/密钥）。[modelId] = 请求用模型名（wire id，如 "gpt-4o"，非库主键）。 */
data class ChatStreamRequest(
    val messages: List<PromptMessage>,
    val modelId: String,
    val provider: Provider,
    /** null = 调用方未指定，该键不进请求体（唯一例外：Claude 格式补必填默认值，见 ClaudeStreamFormat）。 */
    val maxTokens: Int? = null,
    /** 本轮可用的工具声明（非空时 data 层才写进请求体的 tools 字段；仅 OpenAI 兼容实现）。 */
    val tools: List<ToolDefinition> = emptyList(),
    val temperature: Float? = null,
    val topP: Float? = null,
    /**
     * 附加请求体片段（三种 wire 格式统一深度合并顶层键；片段内 JsonNull 键 = **从请求体摘除该键**，
     * 嵌套对象里的 null 同样递归摘除；null 片段 = 不注入）。
     * 现唯一来源：**模型级思考配置**（`model.thinking ?: provider.type.defaultThinking()`），
     * 见 [ThinkingConfig]；改动对使用该模型的所有会话实时生效。
     */
    val extraBody: JsonObject? = null,
)

/** 流式事件（累积器据此逐字拼装正文/思考/工具调用）。 */
sealed interface ChatStreamEvent {
    data class TextDelta(val text: String) : ChatStreamEvent
    data class ThinkingDelta(val text: String) : ChatStreamEvent

    /** 模型刚发起一个工具调用（名字一到就发，参数可能仍在流式传输）：供 UI 立即渲染「工具进行中」行，不等流尾收齐。 */
    data class ToolCallStart(val name: String) : ChatStreamEvent

    /** 本轮收到的一次/多个工具调用（流尾收齐后发出，供编排侧决定是否执行工具再发下一轮）。 */
    data class ToolCalls(val calls: List<ToolCall>) : ChatStreamEvent

    /**
     * 本轮内容块的**原始顺序**（流尾发出；Claude 由 `content_block_start` 的到达序产出）。
     * 编排侧据此填 [PromptMessage.blockOrder]，使回传时能原样回放序列——Claude 明令不得重排。
     * 无顺序语义的协议（OpenAI/Gemini）不发本事件，编排侧 blockOrder 留空即走各格式既有顺序。
     */
    data class ContentOrder(val kinds: List<BlockKind>) : ChatStreamEvent

    /** 流结束：携带本次补全的 token 用量（各 provider 归一，服务端不回则为 null）。 */
    data class Done(val usage: TokenUsage? = null) : ChatStreamEvent

    /**
     * 协议专有块**完整到达**（流尾收齐后发出，供编排侧原样回传；见 [NativeBlock]）。
     * Claude：`content_block_start`(thinking) + `thinking_delta`(文本) + `signature_delta`(签名) 三段拼成一个块。
     * 与 [ThinkingDelta] 的分工：那个只驱动 UI 显示，**不含签名**；本事件是回传用的不透明载荷，**不参与渲染**。
     */
    data class NativeBlockReceived(val block: NativeBlock) : ChatStreamEvent

    /** P8-4：statusCode = HTTP 非 2xx 的状态码（网络/协议层失败无码 = null）；retryAfterMs = 429 Retry-After 头。 */
    data class Failed(val message: String, val statusCode: Int? = null, val retryAfterMs: Long? = null) : ChatStreamEvent
}

/** [PromptMessage.blockOrder] 的槽位类型（协议无关的粗分类；具体块由各 wire 格式还原）。 */
enum class BlockKind { TEXT, TOOL, NATIVE }