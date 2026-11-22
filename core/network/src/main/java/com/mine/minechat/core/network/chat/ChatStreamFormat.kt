package com.mine.minechat.core.network.chat

import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import java.util.concurrent.atomic.AtomicBoolean

// 三种协议格式共用的 JSON 实例（宽松未知字段）
internal val streamJson = Json { ignoreUnknownKeys = true }

// 提供商原生格式契约：请求构建 + 流式累积 + 增量/用量解析；OpenAI / Claude / Gemini 各一个实现
internal interface ChatStreamFormat {
    // 按提供商原生格式构建 HTTP 请求（含鉴权头与端点路径）
    fun buildRequest(request: ChatStreamRequest): Request

    // 按协议累积流式工具调用片段（流尾由 stream() 收齐发出）
    fun accumulateToolCalls(payload: String, acc: MutableMap<Int, ToolCallAcc>)

    // 按协议累积专有块片段（Claude thinking 块 / OpenAI Responses 加密 reasoning 项）
    fun accumulateNativeBlocks(payload: String, acc: MutableMap<Int, NativeBlockAcc>) = Unit

    // 流尾将累积槽封为回传用 NativeBlock（无有效签名/密文返 null）
    fun buildNativeBlock(acc: NativeBlockAcc): NativeBlock? = null

    // 按协议累积内容块原始顺序（index → kind 映射；Claude 必须实现，块序不得重排）
    fun accumulateBlockOrder(payload: String, order: MutableMap<Int, BlockKind>) = Unit

    // 单条 SSE data 片段 → 归一增量事件（未知/无关片段返回空列表）
    fun parseDelta(payload: String): List<ChatStreamEvent>

    // 单条 SSE data 片段 → token 用量（不回 usage 的 chunk 返回 null）
    fun parseUsage(payload: String): TokenUsage?

    // 该片段是否携带本轮结束标记；主干只记标志，流到尾仍无标记则报截断
    fun marksStreamEnd(payload: String): Boolean = false
}

// 流式 tool_calls 的单次调用累积器（id/name 一次性、arguments 分片拼接）
internal class ToolCallAcc {
    var id: String? = null
    var name: String? = null
    val arguments = StringBuilder()
    // 该调用的 ToolCallStart 是否已发出（防分片重复发）
    val startEmitted = AtomicBoolean(false)
    // Gemini part 级签名；其余协议恒 null
    var thoughtSignature: String? = null
}

// 流式专有块累积器（Claude thinking 块：文本 + 签名拼装）
internal class NativeBlockAcc {
    var type: String? = null
    val text = StringBuilder()
    var signature: String? = null
}

// 把消息携带的图片全部编码为 base64（失败/文件缺失的跳过）
internal fun encodeImages(message: PromptMessage): List<EncodedImage> =
    message.images.mapNotNull { ImageEncoder.encode(it.url) }

// JSON 请求体 MediaType（三协议共用）
internal fun jsonMediaType(): MediaType = "application/json".toMediaType()
