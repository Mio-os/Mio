package com.mine.mio.core.network.chat

import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import com.mine.mio.core.network.util.jsonObjectOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import java.util.concurrent.atomic.AtomicBoolean

// 三种协议格式共用的 JSON 实例（宽松未知字段）
internal val streamJson = Json { ignoreUnknownKeys = true }

// 开放提供商原生格式契约：请求构建 + 流式累积 + 增量/用量解析 + 可选协议级多轮续流包装。
interface ChatStreamFormat {
    // 按提供商原生格式构建 HTTP 请求（含鉴权头与端点路径）
    fun buildRequest(request: ChatStreamRequest): Request

    // 按协议累积流式工具调用片段（流尾由 stream() 收齐发出）
    fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>)
    fun accumulateToolCalls(frame: JsonObject, acc: MutableMap<Int, ToolCallAcc>) = Unit

    // 按协议累积专有块片段（Claude thinking 块 / OpenAI Responses 加密 reasoning 项）
    fun accumulateNativeBlocks(payload: String, acc: MutableMap<Int, NativeBlockAcc>) = Unit
    fun accumulateNativeBlocks(frame: JsonObject, acc: MutableMap<Int, NativeBlockAcc>) = Unit

    // 流尾将累积槽封为回传用 NativeBlock（无有效签名/密文返 null）
    fun buildNativeBlock(acc: NativeBlockAcc): NativeBlock? = null

    // 按协议累积内容块原始顺序（index → kind 映射；Claude 必须实现，块序不得重排）
    fun accumulateBlockOrder(payload: String, order: MutableMap<Int, BlockKind>) = Unit
    fun accumulateBlockOrder(frame: JsonObject, order: MutableMap<Int, BlockKind>) = Unit

    // 单条 SSE data → 增量与协议终态：Done 只表示成功，截断/拒绝/错误必须 Failed。
    fun parseDelta(payload: String): List<ChatStreamEvent>
    fun parseDelta(frame: JsonObject): List<ChatStreamEvent> = emptyList()

    // 带 SSE event:/id: 帧头元数据的解析入口：默认回落 parseDelta，既有协议零改动；
    // 依赖外层 SSE event:/id: 的协议（如 GeminiInteractions）覆写本方法。
    fun parseSseFrame(
        eventType: String?,
        eventId: String?,
        frame: JsonObject,
    ): List<ChatStreamEvent> = parseDelta(frame)

    fun parseSseFrame(
        eventType: String?,
        eventId: String?,
        payload: String,
    ): List<ChatStreamEvent> = parseDelta(payload)

    // 单条 SSE data 片段 → token 用量（不回 usage 的 chunk 返回 null）
    fun parseUsage(payload: String): TokenUsage?
    fun parseUsage(frame: JsonObject): TokenUsage? = null

    // 热路径一次 JSON 解析入口：true 表示该格式已实现 JsonObject 重载，主循环每帧仅解析一次 JSON。
    val supportsPreParsedFrame: Boolean get() = false

    // OpenAI / Gemini 成功终态之后仍可能携带独立用量帧；失败立即收流。
    val readsPastCompletion: Boolean get() = false

    // 协议专属流包装口（如 Claude 内置网页搜索多轮 pause_turn 续跑）；默认直通单次执行。
    fun wrapStream(
        request: ChatStreamRequest,
        executeOnce: (ChatStreamRequest) -> Flow<ChatStreamEvent>,
    ): Flow<ChatStreamEvent> = executeOnce(request)

    // 当协议自带搜索/多轮专有块收集器时，是否抑制通用主干的默认 nativeBlocks/blockOrder 累积。
    fun suppressDefaultNativeBlocks(request: ChatStreamRequest): Boolean = false
}

// 流式 tool_calls 的单次调用累积器（id/name 一次性、arguments 分片拼接）
class ToolCallAcc {
    var id: String? = null
    var name: String? = null
    val arguments = StringBuilder()
    // 该调用的 ToolCallStart 是否已发出（防分片重复发）
    val startEmitted = AtomicBoolean(false)
    // Gemini part 级签名；其余协议恒 null
    var thoughtSignature: String? = null
}

// 流式专有块累积器（Claude thinking 块：文本 + 签名拼装）
class NativeBlockAcc {
    var type: String? = null
    val text = StringBuilder()
    var signature: String? = null
}

// 把消息携带的图片全部编码为 base64（失败/文件缺失的告警并跳过）
internal fun encodeImages(message: PromptMessage): List<EncodedImage> =
    message.images.mapNotNull { image ->
        ImageEncoder.encode(image.url) ?: run {
            com.mine.mio.core.model.log.MineLog.w(
                "ChatMedia",
                "无法编码图片附件，发往模型前已跳过: ${mediaLogPreview(image.url)}",
            )
            null
        }
    }

// JSON 请求体 MediaType（三协议共用）
internal fun jsonMediaType(): MediaType = "application/json".toMediaType()
