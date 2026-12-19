package com.mine.mio.core.network.chat

import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.domain.harness.LlmStreamInvocation
import com.mine.mio.core.domain.repository.ChatStreamRepository
import com.mine.mio.core.model.BlockKind
import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.StreamTransportKind
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.nativeWebSearch
import com.mine.mio.core.network.codec.stream.SseFrame
import com.mine.mio.core.network.codec.stream.SseFrameDecoder
import com.mine.mio.core.network.util.jsonObjectOrNull
import com.mine.mio.core.network.http.HttpClients
import com.mine.mio.core.network.http.MAX_SSE_LINE_BYTES
import com.mine.mio.core.network.http.ResponseSizeLimitException
import com.mine.mio.core.network.http.readUtf8LineOrNullBounded
import com.mine.mio.core.network.transport.HttpFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

// 停滞看门狗阈值（秒）：首字节与流空闲统一 180s（仅测真实活性，对齐 docs/specs/agent-limits.md）
private const val IdleTimeoutBeforeFirstByteSeconds = 180L
private const val IdleTimeoutStreamingSeconds = 180L
private const val MaxErrorBodyBytes = 8L * 1024L
private const val MaxRetryAfterSeconds = 86_400L * 365L

// 通用流式补全客户端：按 ChatProtocolRegistry 分派协议实现并经 HarnessEvents.LLM_STREAM 开放洋葱中间件；零厂商特判。
class ChatStreamRepositoryImpl(
    http: HttpClients,
    // 首字节前/进流后的停滞阈值（秒），仅为单测可注入；不传即生产行为
    private val idleTimeoutBeforeFirstByteSeconds: Long = IdleTimeoutBeforeFirstByteSeconds,
    private val idleTimeoutStreamingSeconds: Long = IdleTimeoutStreamingSeconds,
    private val media: com.mine.mio.core.domain.repository.MediaRepository? = null,
    private val protocols: ChatProtocolRegistry = ChatProtocolRegistry.withBuiltins(),
    private val harnessEventsProvider: () -> HarnessEventBus? = { null },
    private val maxSseLineBytes: Long = MAX_SSE_LINE_BYTES,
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

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> {
        val events = harnessEventsProvider()
        if (events == null) {
            return protocols.resolve(request).wrapStream(request, ::streamOnce)
        }
        return flow {
            val resolvedFlow = events.waterfall(
                key = HarnessEvents.LLM_STREAM,
                input = LlmStreamInvocation(request),
            ) { invocation ->
                protocols.resolve(invocation.request).wrapStream(invocation.request, ::streamOnce)
            }
            emitAll(resolvedFlow)
        }
    }

    private fun streamOnce(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        when (request.effectiveProfile().transport) {
            StreamTransportKind.HttpSse, StreamTransportKind.HttpSseResumable -> Unit
            StreamTransportKind.WebSocket -> {
                emit(
                    ChatStreamEvent.Failed(
                        message = "当前运行时不支持 WebSocket 流式传输（transport=web_socket），请改用 HTTP SSE",
                        shouldRetry = false,
                    ),
                )
                return@flow
            }
        }
        val native = request.nativeWebSearch
        if (native != null && request.provider.nativeWebSearch(request.modelId) != native) {
            emit(ChatStreamEvent.Failed("模型或端点不支持请求的内置搜索"))
            return@flow
        }
        val search = native?.let(::NativeSearchStream)
        val format = protocols.resolve(request)
        val suppressNative = format.suppressDefaultNativeBlocks(request)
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
                        // 非 2xx 抛人话并透传状态码 + Retry-After + x-should-retry + 有界错误体（细粒度重试依据）
                        val errorBody = readBoundedErrorBody(response, job)
                        job.ensureActive()
                        deliver(
                            ChatStreamEvent.Failed(
                                message = httpFailureMessage(response.code),
                                statusCode = response.code,
                                retryAfterMs = parseRetryAfterMs(response.header("Retry-After")),
                                shouldRetry = parseShouldRetryHeader(response.headers("x-should-retry")),
                                errorBody = errorBody,
                            ),
                        )
                        return@use
                    }
                    val source = response.body!!.source()
                    // 首字节前用宽松阈值，读到任意一行即收窄为间隔阈值
                    source.timeout().timeout(idleTimeoutBeforeFirstByteSeconds, TimeUnit.SECONDS)
                    var sawFirstLine = false
                    var terminal: ChatStreamEvent? = null
                    var currentEventType: String? = null
                    var lastEventId: String? = null
                    var searchStarted = false
                    var usage: TokenUsage? = null
                    val toolCallsAcc = mutableMapOf<Int, ToolCallAcc>()
                    // 协议专有块（Claude thinking），回传用，不参与渲染
                    val nativeBlocksAcc = mutableMapOf<Int, NativeBlockAcc>()
                    // 内容块原始顺序（Claude 不得重排）
                    val blockOrder = mutableMapOf<Int, BlockKind>()
                    while (true) {
                        // 每行先显式检查取消，心跳行刷屏时也能即时退出
                        job.ensureActive()
                        val line = try {
                            source.readUtf8LineOrNullBounded(maxSseLineBytes) ?: break
                        } catch (limit: ResponseSizeLimitException) {
                            terminal = ChatStreamEvent.Failed(limit.message ?: "SSE 单行响应超过长度上限")
                            break
                        }
                        if (!sawFirstLine) {
                            sawFirstLine = true
                            source.timeout().timeout(idleTimeoutStreamingSeconds, TimeUnit.SECONDS)
                        }
                        // 帧级解码（纯函数，住 codec/stream）；读行/超时收窄/取消检查留在本循环
                        val payload = when (val frame = SseFrameDecoder.decode(line)) {
                            SseFrame.Ignore -> continue
                            SseFrame.Blank -> { currentEventType = null; continue }
                            is SseFrame.EventType -> { currentEventType = frame.event; continue }
                            is SseFrame.EventId -> { lastEventId = frame.id; continue }
                            SseFrame.Done -> { terminal = terminal ?: ChatStreamEvent.Done(); break }
                            is SseFrame.Data -> frame.payload
                        }
                        // 每帧 SSE 仅解析一次 JSON（消除 Claude 5-6 次 / OpenAI & Gemini 3-4 次重复反序列化）
                        val frameObj = if (format.supportsPreParsedFrame) {
                            runCatching { streamJson.parseToJsonElement(payload).jsonObjectOrNull }.getOrNull()
                        } else null
                        // 先积累用量（一般在流的最后一个 chunk），再解析增量
                        runCatching {
                            if (frameObj != null) format.parseUsage(frameObj) else format.parseUsage(payload)
                        }.getOrNull()?.let { next ->
                            usage = next.reported?.let { usage?.reported?.merge(it)?.usage() } ?: next
                            timing?.usage(usage?.reported)
                        }
                        // tool_calls 按 index 分片归并；工具名一到先发 ToolCallStart
                        val previousArgs = if (timing == null) 0 else toolCallsAcc.values.sumOf { it.arguments.length }
                        if (frameObj != null) format.accumulateToolCalls(frameObj, toolCallsAcc)
                        else format.accumulateToolCalls(payload, toolCallsAcc)
                        if (timing != null && toolCallsAcc.values.sumOf { it.arguments.length } > previousArgs) timing.content("arguments")
                        // 协议专有块同步累积，流尾封块回传
                        if (frameObj != null) search?.accept(frameObj) else search?.accept(payload)
                        if (!searchStarted && native != null && search?.hasSearchActivity == true) {
                            searchStarted = true
                            deliver(ChatStreamEvent.SearchReport(NativeSearchReport(native, used = true, running = true)))
                        }
                        if (!suppressNative) {
                            if (frameObj != null) format.accumulateNativeBlocks(frameObj, nativeBlocksAcc)
                            else format.accumulateNativeBlocks(payload, nativeBlocksAcc)
                            // 块序列（交错顺序须原样回传）
                            if (frameObj != null) format.accumulateBlockOrder(frameObj, blockOrder)
                            else format.accumulateBlockOrder(payload, blockOrder)
                        }
                        // 单事件解析失败不打断整条流；透传 SSE event:/id: 帧头元数据
                        val events = runCatching {
                            if (frameObj != null) format.parseSseFrame(currentEventType, lastEventId, frameObj)
                            else format.parseSseFrame(currentEventType, lastEventId, payload)
                        }.getOrDefault(emptyList())
                        events.forEach { event ->
                            when (event) {
                                is ChatStreamEvent.Failed -> terminal = event
                                is ChatStreamEvent.Done -> if (terminal !is ChatStreamEvent.Failed) terminal = event
                                else -> deliver(event)
                            }
                        }
                        // 工具开始行必须晚于本帧正文/思考增量（每个调用只发一次）：
                        // 同帧「正文尾巴 + 工具分片」时，尾巴只能落进本段正文，不能排到工具行之后被拆成新正文段。
                        toolCallsAcc.values.forEach { acc ->
                            val name = acc.name
                            if (!name.isNullOrEmpty() && acc.startEmitted.compareAndSet(false, true)) {
                                deliver(ChatStreamEvent.ToolCallStart(name))
                            }
                        }
                        if (terminal is ChatStreamEvent.Failed ||
                            (terminal is ChatStreamEvent.Done && !format.readsPastCompletion)) break
                    }
                    // 只在协议成功结束后整批校验工具参数；失败/EOF 不发工具，也不补 Done。
                    when (val end = terminal) {
                        is ChatStreamEvent.Failed -> deliver(end)
                        is ChatStreamEvent.Done -> {
                            val pendingCalls = completedToolCalls(toolCallsAcc).getOrElse {
                                deliver(ChatStreamEvent.Failed(it.message.orEmpty()))
                                return@use
                            }
                            if (pendingCalls.isNotEmpty()) deliver(ChatStreamEvent.ToolCalls(pendingCalls))
                            if (blockOrder.isNotEmpty()) deliver(ChatStreamEvent.ContentOrder(blockOrder.toSortedMap().values.toList()))
                            nativeBlocksAcc.values.forEach { acc -> format.buildNativeBlock(acc)?.let { deliver(ChatStreamEvent.NativeBlockReceived(it)) } }
                            search?.nativeBlocks()?.forEach { deliver(ChatStreamEvent.NativeBlockReceived(it)) }
                            search?.report()?.let { deliver(ChatStreamEvent.SearchReport(it)) }
                            deliver(end.copy(usage = usage, paused = search?.paused == true))
                        }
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

private fun readBoundedErrorBody(response: Response, job: Job): String? = try {
    response.peekBody(MaxErrorBodyBytes).string().takeIf { it.isNotBlank() }
} catch (e: IOException) {
    if (!job.isActive) throw e
    MineLog.w("ChatStreamRepositoryImpl", "读取 HTTP ${response.code} 错误体失败，降级为空", e)
    null
}

internal fun parseShouldRetryHeader(values: List<String>): Boolean? {
    var sawTrue = false
    for (raw in values) {
        for (token in raw.split(',')) {
            when (token.trim().lowercase()) {
                "false" -> return false
                "true" -> sawTrue = true
            }
        }
    }
    return if (sawTrue) true else null
}

internal fun parseRetryAfterMs(raw: String?): Long? {
    val seconds = raw?.trim()?.toLongOrNull() ?: return null
    if (seconds < 0L) return null
    return seconds.coerceAtMost(MaxRetryAfterSeconds) * 1000L
}

// HTTP 非 2xx → 用户可读文案的 internal 别名（实现在 transport/HttpFailure，全能力共用）
internal fun httpFailureMessage(code: Int): String = HttpFailure.message(code)
