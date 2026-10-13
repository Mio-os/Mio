package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.TokenUsage
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import java.util.concurrent.atomic.AtomicBoolean

/** 三种协议格式共用的 JSON 实例（宽松未知字段）。 */
internal val streamJson = Json { ignoreUnknownKeys = true }

/**
 * 提供商原生格式契约：请求构建 + 流式工具调用累积 + 增量解析 + 用量解析。
 * OpenAI / Claude / Gemini 三种协议各一个 object 实现（自 ChatStreamRepositoryImpl 按协议拆分）；
 * SSE 读取与工具调用收齐发出的主干在 ChatStreamRepositoryImpl。
 */
internal interface ChatStreamFormat {
    /** 按提供商原生格式构建 HTTP 请求（含鉴权头与端点路径）。 */
    fun buildRequest(request: ChatStreamRequest): Request

    /** 按协议累积流式工具调用片段（流尾由 stream() 收齐发出）。 */
    fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>)

    /** 单条 SSE data 片段 → 归一增量事件（未知/无关片段返回空列表）。 */
    fun parseDelta(payload: String): List<ChatStreamEvent>

    /** 单条 SSE data 片段 → token 用量（服务端不回 usage 的 chunk 返回 null）。 */
    fun parseUsage(payload: String): TokenUsage?

    /**
     * 该片段是否携带「本轮生成已结束」的语义标记（OpenAI `choices[].finish_reason` / Gemini `candidates[].finishReason`）。
     * 主干只记标志、**不**就地收流——标记之后的 chunk 还可能带 usage（OpenAI include_usage 的独立 chunk）——
     * 收流时机仍交给 `[DONE]` / `message_stop` / EOF；流到尾却没这个标志即判「被提前掐断」，出声报截断而非静默当成功。
     * 默认 false：Claude 无需实现——`message_stop` 已由 [parseDelta] 直接发 Done（走主干 endedByParser 那条路）。
     */
    fun marksStreamEnd(payload: String): Boolean = false
}

/** 流式 tool_calls 的单次调用累积器（id/name 一次性、arguments 分片拼接）。 */
internal class ToolCallAcc {
    var id: String? = null
    var name: String? = null
    val arguments = StringBuilder()
    /** 该调用的 ToolCallStart 是否已发出（防 arguments 分片多 chunk 重复发）。 */
    val startEmitted = AtomicBoolean(false)
    /** Gemini part 级签名（`thoughtSignature`，与 functionCall 同级）；其余协议恒 null。见 [ToolCall.thoughtSignature]。 */
    var thoughtSignature: String? = null
}

/** 把消息携带的图片全部编码为 base64（失败/文件缺失的跳过）。 */
internal fun encodeImages(message: PromptMessage): List<EncodedImage> =
    message.images.mapNotNull { ImageEncoder.encode(it.url) }

/** 提供商基址：分型覆盖优先、类型默认兜底，去尾斜杠。 */
internal fun streamBaseUrl(provider: Provider): String =
    provider.baseUrlFor(provider.type).ifBlank { provider.type.defaultBaseUrl }.trimEnd('/')

/** 提供商端点路径：分型覆盖优先、类型默认兜底，规范前导斜杠。 */
internal fun streamPath(provider: Provider): String {
    val p = provider.pathFor(provider.type).ifBlank { provider.type.defaultPath }.trimStart('/')
    return if (p.isEmpty()) "" else "/$p"
}

/** JSON 请求体 MediaType（三协议共用）。 */
internal fun jsonMediaType(): MediaType = "application/json".toMediaType()
