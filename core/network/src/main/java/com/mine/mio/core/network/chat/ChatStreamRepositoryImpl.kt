package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.network.codec.stream.SseFrame
import com.mine.mio.core.network.codec.stream.SseFrameDecoder
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.transport.HttpFailure
import com.mine.mio.core.network.util.jsonObjectOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.flowOn
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.nativeWebSearch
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
    private val media: com.mine.mio.core.domain.repository.MediaRepository? = null,
) : ChatStreamRepository {

    // 共享连接池派生：建连/写超时沿用基座，读超时作停滞看门狗（进流后由 stream 收窄）
    private val client = http.derived(readTimeoutSeconds = idleTimeoutBeforeFirstByteSeconds)
    private val mediaClient = http.derived(idleTimeoutBeforeFirstByteSeconds) {
        interceptors().clear()
        followRedirects(false)
        retryOnConnectionFailure(false)
    }
    private val nativeClient = http.derived(idleTimeoutBeforeFirstByteSeconds) {
        followRedirects(false)
        retryOnConnectionFailure(false)
    }

    // 按 provider 类型分派原生格式实现
    private fun formatOf(type: ProviderType): ChatStreamFormat = when (type) {
        ProviderType.OpenAI -> OpenAiStreamFormat
        ProviderType.OpenAIResponses -> OpenAiResponsesStreamFormat
        ProviderType.Claude -> ClaudeStreamFormat
        ProviderType.Google -> GeminiStreamFormat
    }

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> =
        if (request.nativeWebSearch == NativeWebSearch.CLAUDE) continueClaudeSearch(request) else streamOnce(request)

    private fun continueClaudeSearch(request: ChatStreamRequest): Flow<ChatStreamEvent> = channelFlow {
        val result = withTimeoutOrNull(180_000L) {
            streamClaudeTurns(request) { send(it) }
            true
        }
        if (result == null) send(ChatStreamEvent.Failed("Claude 网页搜索继续超时"))
    }

    private suspend fun streamClaudeTurns(
        request: ChatStreamRequest,
        send: suspend (ChatStreamEvent) -> Unit,
    ) {
        var current = request
        var report: NativeSearchReport? = null
        var usage: TokenUsage? = null
        val previousBlocks = mutableListOf<NativeBlock>()
        var finished = false
        for (attempt in 0..2) {
            val blocks = mutableListOf<NativeBlock>()
            streamOnce(current).collect { event ->
                when (event) {
                    is ChatStreamEvent.NativeBlockReceived -> blocks.add(event.block)
                    is ChatStreamEvent.SearchReport -> if (event.report.running) {
                        if (report == null && previousBlocks.isEmpty()) send(event)
                    } else {
                        val prior = report
                        val next = event.report
                        report = next.copy(
                            used = next.used || prior?.used == true,
                            citations = (prior?.citations.orEmpty() + next.citations).distinct().take(40),
                            error = next.error ?: prior?.error,
                        )
                    }
                    is ChatStreamEvent.Done -> {
                        usage = mergeSearchUsage(usage, event.usage)
                        if (!event.paused) {
                            val all = previousBlocks + blocks
                            all.forEach { send(ChatStreamEvent.NativeBlockReceived(it)) }
                            report?.let { send(ChatStreamEvent.SearchReport(it.copy(claudeReplay = all.map(NativeBlock::payload)))) }
                            send(event.copy(usage = usage))
                            finished = true
                        }
                    }
                    is ChatStreamEvent.Failed -> { send(event); finished = true }
                    else -> send(event)
                }
            }
            if (finished) return
            if (blocks.isEmpty()) break
            previousBlocks.addAll(blocks)
            current = current.copy(messages = current.messages + PromptMessage("assistant", emptyList(), nativeBlocks = blocks))
        }
        send(ChatStreamEvent.Failed("Claude 网页搜索超过继续次数"))
    }

    private fun streamOnce(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        val native = request.nativeWebSearch
        if (native != null && request.provider.nativeWebSearch(request.modelId) != native) {
            emit(ChatStreamEvent.Failed("模型或端点不支持请求的内置搜索"))
            return@flow
        }
        val search = native?.let(::NativeSearchStream)
        val claudeSearch = native == NativeWebSearch.CLAUDE
        val format = formatOf(request.provider.type)
        if (native != null && request.extraBody?.keys?.any { it == "tool_choice" || it == "toolConfig" || it == "tool_config" } == true) {
            emit(ChatStreamEvent.Failed("内置搜索与自定义工具选择配置冲突"))
            return@flow
        }
        val images = try {
            request.withImageCapability().prepareMediaUrls(media)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: com.mine.mio.core.domain.repository.MediaImageDeleted) {
            emit(ChatStreamEvent.Failed("这条消息引用的图片已删除，请重新选图"))
            return@flow
        } catch (_: com.mine.mio.core.domain.repository.MediaOriginalMissing) {
            emit(ChatStreamEvent.Failed("图片原件找不到，请重新选图"))
            return@flow
        } catch (_: Exception) {
            emit(ChatStreamEvent.Failed("图片中转失败，请检查网关连接和图片格式"))
            return@flow
        }
        val wire = format.buildRequest(images.request)
        val call = (if (images.signed) mediaClient else if (native != null) nativeClient else client).newCall(wire)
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
            val timing = RequestTiming.start(request)
            suspend fun deliver(event: ChatStreamEvent) { timing?.accept(event); emit(event) }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        // 非 2xx 抛人话并透传状态码 + Retry-After（429 限流重试依据）
                        deliver(ChatStreamEvent.Failed(httpFailureMessage(response.code), response.code, response.header("Retry-After")?.toLongOrNull()?.times(1000)))
                        return@use
                    }
                    val source = response.body!!.source()
                    // 首字节前用宽松阈值，读到任意一行即收窄为间隔阈值
                    source.timeout().timeout(idleTimeoutBeforeFirstByteSeconds, TimeUnit.SECONDS)
                    var sawFirstLine = false
                    var endedByParser = false
                    var parserDone = false
                    var searchStarted = false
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
                        runCatching { format.parseUsage(payload) }.getOrNull()?.let { next ->
                            usage = next.reported?.let { usage?.reported?.merge(it)?.usage() } ?: next
                            timing?.usage(usage?.reported)
                        }
                        // 语义结束标记只记标志、不就地收流（其后可能还有 usage chunk）
                        if (format.marksStreamEnd(payload)) sawEndSentinel = true
                        // tool_calls 按 index 分片归并；工具名一到先发 ToolCallStart
                        val previousArgs = if (timing == null) 0 else toolCallsAcc.values.sumOf { it.arguments.length }
                        format.accumulateToolCalls(payload, toolCallsAcc)
                        if (timing != null && toolCallsAcc.values.sumOf { it.arguments.length } > previousArgs) timing.content("arguments")
                        // 协议专有块同步累积，流尾封块回传
                        search?.accept(payload)
                        if (!searchStarted && native != null && search?.hasSearchActivity == true) {
                            searchStarted = true
                            deliver(ChatStreamEvent.SearchReport(NativeSearchReport(native, used = true, running = true)))
                        }
                        if (!claudeSearch) format.accumulateNativeBlocks(payload, nativeBlocksAcc)
                        // 块序列（Claude 交错顺序须原样回传）
                        if (!claudeSearch) format.accumulateBlockOrder(payload, blockOrder)
                        // 单事件解析失败不打断整条流
                        val events = runCatching { format.parseDelta(payload) }.getOrDefault(emptyList())
                        // 已知名字的工具调用先发 ToolCallStart（每个只发一次），UI 立即渲染执行中行
                        toolCallsAcc.values.forEach { acc ->
                            val name = acc.name
                            if (!name.isNullOrEmpty() && acc.startEmitted.compareAndSet(false, true)) {
                                deliver(ChatStreamEvent.ToolCallStart(name))
                            }
                        }
                        if (events.isEmpty()) continue
                        events.filterNot { it is ChatStreamEvent.Done }.forEach { deliver(it) }
                        if (events.any { it is ChatStreamEvent.Done }) parserDone = true
                        if (events.any { it is ChatStreamEvent.Done || it is ChatStreamEvent.Failed }) {
                            endedByParser = true
                            break
                        }
                    }
                    // 流尾仅在收到结束标记且所有非空工具参数合法 JSON 时放行工具执行；截断/畸形直接报错。
                    val streamCompleted = parserDone || sawEndSentinel
                    var malformedToolCall: String? = null
                    val pendingCalls = if (streamCompleted) {
                        toolCallsAcc.entries.mapNotNull { (index, acc) ->
                            val name = acc.name.orEmpty()
                            if (name.isBlank()) return@mapNotNull null
                            val rawArgs = acc.arguments.toString()
                            val arguments = if (rawArgs.isBlank()) buildJsonObject { } else {
                                runCatching { streamJson.parseToJsonElement(rawArgs).jsonObjectOrNull }.getOrNull()
                                    ?: run { malformedToolCall = name; return@mapNotNull null }
                            }
                            ToolCall(acc.id ?: "call_$index", name, arguments, acc.thoughtSignature)
                        }
                    } else emptyList()
                    when {
                        malformedToolCall != null -> deliver(ChatStreamEvent.Failed("工具调用「$malformedToolCall」参数 JSON 不完整或格式错误"))
                        streamCompleted -> {
                            if (pendingCalls.isNotEmpty()) deliver(ChatStreamEvent.ToolCalls(pendingCalls))
                            if (blockOrder.isNotEmpty()) deliver(ChatStreamEvent.ContentOrder(blockOrder.toSortedMap().values.toList()))
                            nativeBlocksAcc.values.forEach { acc -> format.buildNativeBlock(acc)?.let { deliver(ChatStreamEvent.NativeBlockReceived(it)) } }
                            search?.nativeBlocks()?.forEach { deliver(ChatStreamEvent.NativeBlockReceived(it)) }
                            search?.report()?.let { deliver(ChatStreamEvent.SearchReport(it)) }
                            deliver(ChatStreamEvent.Done(usage, paused = search?.paused == true))
                        }
                        endedByParser -> Unit
                        else -> deliver(ChatStreamEvent.Failed("连接提前断开，未收到生成结束标记"))
                    }
                }
            } catch (e: IOException) {
                // 取消收口：Job 已取消时 socket 异常收敛为 CancellationException
                if (!job.isActive) throw CancellationException("Stream cancelled", e)
                timing?.failed(e.message)
                throw e
            } finally {
                timing?.finish(!job.isActive)
                socketWatchdog.cancel()
                call.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)
}

private fun mergeSearchUsage(previous: TokenUsage?, next: TokenUsage?): TokenUsage? {
    if (previous == null || next == null) return previous ?: next
    return TokenUsage(
        previous.promptTokens + next.promptTokens,
        previous.cachedTokens + next.cachedTokens,
        previous.completionTokens + next.completionTokens,
    )
}

// HTTP 非 2xx → 用户可读文案的 internal 别名（实现在 transport/HttpFailure，全能力共用）
internal fun httpFailureMessage(code: Int): String = HttpFailure.message(code)
