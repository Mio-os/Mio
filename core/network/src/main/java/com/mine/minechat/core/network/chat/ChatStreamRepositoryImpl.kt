package com.mine.minechat.core.network.chat

import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.network.codec.stream.SseFrame
import com.mine.minechat.core.network.codec.stream.SseFrameDecoder
import com.mine.minechat.core.network.http.HttpClients
import com.mine.minechat.core.network.transport.HttpFailure
import com.mine.minechat.core.network.util.jsonObjectOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.IOException
import java.util.concurrent.TimeUnit

// 停滞看门狗阈值（秒）：首字节前放宽，进流后收窄为字节间隔上限
private const val IdleTimeoutBeforeFirstByteSeconds = 120L
private const val IdleTimeoutStreamingSeconds = 60L

// 流式补全客户端：按 ProviderType 分派原生格式实现，统一归一为 ChatStreamEvent；本类只持 SSE 读取主干
class ChatStreamRepositoryImpl(
    http: HttpClients,
    // 首字节前/进流后的停滞阈值（秒），仅为单测可注入；不传即生产行为
    private val idleTimeoutBeforeFirstByteSeconds: Long = IdleTimeoutBeforeFirstByteSeconds,
    private val idleTimeoutStreamingSeconds: Long = IdleTimeoutStreamingSeconds,
) : ChatStreamRepository {

    // 共享连接池派生：建连/写超时沿用基座，读超时作停滞看门狗（进流后由 stream 收窄）
    private val client = http.derived(readTimeoutSeconds = idleTimeoutBeforeFirstByteSeconds)

    // 按 provider 类型分派原生格式实现
    private fun formatOf(type: ProviderType): ChatStreamFormat = when (type) {
        ProviderType.OpenAI -> OpenAiStreamFormat
        ProviderType.OpenAIResponses -> OpenAiResponsesStreamFormat
        ProviderType.Claude -> ClaudeStreamFormat
        ProviderType.Google -> GeminiStreamFormat
    }

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        val format = formatOf(request.provider.type)
        val call = client.newCall(format.buildRequest(request.withImageCapability()))
        val job = currentCoroutineContext().job
        // 取消看门狗：收集器被取消时立即 call.cancel() 掐 socket，唤醒阻塞中的读
        coroutineScope {
            val socketWatchdog = launch {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        // 非 2xx 抛人话并透传状态码 + Retry-After（429 限流重试依据）
                        emit(ChatStreamEvent.Failed(httpFailureMessage(response.code), response.code, response.header("Retry-After")?.toLongOrNull()?.times(1000)))
                        return@use
                    }
                    val source = response.body!!.source()
                    // 首字节前用宽松阈值，读到任意一行即收窄为间隔阈值
                    source.timeout().timeout(idleTimeoutBeforeFirstByteSeconds, TimeUnit.SECONDS)
                    var sawFirstLine = false
                    var endedByParser = false
                    // 语义结束标记：流到尾仍为 false = 被提前掐断
                    var sawEndSentinel = false
                    var usage: TokenUsage? = null
                    val toolCallsAcc = mutableMapOf<Int, ToolCallAcc>()
                    // 协议专有块（Claude thinking），回传用，不参与渲染
                    val nativeBlocksAcc = mutableMapOf<Int, NativeBlockAcc>()
                    // 内容块原始顺序（Claude 不得重排）
                    val blockOrder = mutableMapOf<Int, BlockKind>()
                    while (true) {
                        // 每行先显式检查取消，心跳行刷屏时也能即时退出
                        job.ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (!sawFirstLine) {
                            sawFirstLine = true
                            source.timeout().timeout(idleTimeoutStreamingSeconds, TimeUnit.SECONDS)
                        }
                        // 帧级解码（纯函数，住 codec/stream）；读行/超时收窄/取消检查留在本循环
                        val payload = when (val frame = SseFrameDecoder.decode(line)) {
                            SseFrame.Ignore -> continue
                            SseFrame.Done -> { sawEndSentinel = true; break } // OpenAI 兼容结束哨兵
                            is SseFrame.Data -> frame.payload
                        }
                        // 先积累用量（一般在流的最后一个 chunk），再解析增量
                        runCatching { format.parseUsage(payload) }.getOrNull()?.let { usage = it }
                        // 语义结束标记只记标志、不就地收流（其后可能还有 usage chunk）
                        if (format.marksStreamEnd(payload)) sawEndSentinel = true
                        // tool_calls 按 index 分片归并；工具名一到先发 ToolCallStart
                        format.accumulateToolCalls(payload, toolCallsAcc)
                        // 协议专有块同步累积，流尾封块回传
                        format.accumulateNativeBlocks(payload, nativeBlocksAcc)
                        // 块序列（Claude 交错顺序须原样回传）
                        format.accumulateBlockOrder(payload, blockOrder)
                        // 单事件解析失败不打断整条流
                        val events = runCatching { format.parseDelta(payload) }.getOrDefault(emptyList())
                        // 已知名字的工具调用先发 ToolCallStart（每个只发一次），UI 立即渲染执行中行
                        toolCallsAcc.values.forEach { acc ->
                            val name = acc.name
                            if (!name.isNullOrEmpty() && acc.startEmitted.compareAndSet(false, true)) {
                                emit(ChatStreamEvent.ToolCallStart(name))
                            }
                        }
                        if (events.isEmpty()) continue
                        events.forEach { emit(if (it is ChatStreamEvent.Done) ChatStreamEvent.Done(usage) else it) }
                        if (events.any { it is ChatStreamEvent.Done || it is ChatStreamEvent.Failed }) {
                            endedByParser = true
                            break
                        }
                    }
                    // 流尾收齐本轮全部工具调用，先于 Done 发出；名字没收全的调用直接丢弃
                    val pendingCalls = toolCallsAcc.entries.mapNotNull { (index, acc) ->
                        val name = acc.name.orEmpty()
                        if (name.isBlank()) return@mapNotNull null
                        val arguments = acc.arguments.toString()
                            .takeIf { it.isNotBlank() }
                            ?.let { runCatching { streamJson.parseToJsonElement(it).jsonObjectOrNull }.getOrNull() }
                            ?: buildJsonObject { }
                        ToolCall(acc.id ?: "call_$index", name, arguments, acc.thoughtSignature)
                    }
                    if (pendingCalls.isNotEmpty()) emit(ChatStreamEvent.ToolCalls(pendingCalls))
                    // 块序列按 index 升序还原位次，先于 Done 发出
                    if (blockOrder.isNotEmpty()) {
                        emit(ChatStreamEvent.ContentOrder(blockOrder.toSortedMap().values.toList()))
                    }
                    // 协议专有块封块回传，先于 Done 发出；无签名的块丢弃
                    nativeBlocksAcc.values.forEach { acc ->
                        claudeNativeBlockOf(acc)?.let { emit(ChatStreamEvent.NativeBlockReceived(it)) }
                    }
                    when {
                        // parser 已发过 Done/Failed：正常收尾，不再补
                        endedByParser -> Unit
                        // 见过结束标记或已收齐工具调用 → 正常收尾
                        sawEndSentinel || pendingCalls.isNotEmpty() -> emit(ChatStreamEvent.Done(usage))
                        // 流被提前掐断：出声报截断，不静默当成功
                        else -> emit(ChatStreamEvent.Failed("连接提前断开，未收到生成结束标记"))
                    }
                }
            } catch (e: IOException) {
                // 取消收口：Job 已取消时 socket 异常收敛为 CancellationException
                if (!job.isActive) throw CancellationException("Stream cancelled", e)
                throw e
            } finally {
                socketWatchdog.cancel()
                call.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)
}

// HTTP 非 2xx → 用户可读文案的 internal 别名（实现在 transport/HttpFailure，全能力共用）
internal fun httpFailureMessage(code: Int): String = HttpFailure.message(code)
