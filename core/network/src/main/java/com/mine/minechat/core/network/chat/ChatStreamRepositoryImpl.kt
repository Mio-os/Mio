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

// 停滞看门狗阈值：首字节前放宽——思考型模型 + 长 prompt 可能几十秒不吐第一个 token；
// 进流后收窄为「无任何字节到达」的间隔上限（服务端 keepalive 注释行 / event: 行都会重置计时）
private const val IdleTimeoutBeforeFirstByteSeconds = 120L
private const val IdleTimeoutStreamingSeconds = 60L

/**
 * 流式补全客户端：按 [ProviderType] 分派三种原生格式实现（[ChatStreamFormat]），统一归一为 [ChatStreamEvent]。
 *   - OpenAI / DeepSeek 及一切 OpenAI 兼容网关 → [OpenAiStreamFormat]
 *   - Claude → [ClaudeStreamFormat]
 *   - Gemini → [GeminiStreamFormat]
 * 本类只持 SSE 读取主干：逐行读 data 片段 → 用量积累 → 工具调用分片归并（名字一到先发 ToolCallStart）→
 * 增量解析转发 → 流尾收齐工具调用再补 Done；请求构建 / 增量 / 用量解析细节在各自 format 文件。
 *
 * **取消感知**：execute / readUtf8Line 皆阻塞 IO，
 * 协程取消只在挂起点生效——收流协程一被取消（用户按停止）立即 `call.cancel()` 掐 socket，
 * 阻塞调用当场抛异常退栈，不再僵到首字节到达或 120s 看门狗超时。保持 execute() 同步路线是
 * [HttpClients] KDoc 前提 3 的架构约束（Dispatcher maxRequests 门只拦 enqueue，不入排队）。
 */
class ChatStreamRepositoryImpl(
    http: HttpClients,
    /**
     * 首字节前的停滞阈值（秒）。**只为可测**而可注入：真实值 120s 无法在单测里等，
     * 注入小值才能验证「首字节前用宽阈值、进流后收窄」这条状态机真的生效。
     * 生产调用点（Koin 装配与既有测试）都不传，默认值即生产行为，零变化。
     */
    private val idleTimeoutBeforeFirstByteSeconds: Long = IdleTimeoutBeforeFirstByteSeconds,
    /** 进流后的字节间隔阈值（秒）。同上，只为可测可注入。 */
    private val idleTimeoutStreamingSeconds: Long = IdleTimeoutStreamingSeconds,
) : ChatStreamRepository {

    // 共享连接池（性能债务 #5）：从 HttpClients.base 派生，建连/写超时沿用基座（30s/30s），只覆写读超时。
    // 该读超时是**停滞看门狗**（，原为 readTimeout(0) 永不超时）：SSE 的读超时**不是**总时长——okio 每次
    // socket 读无字节到达才计时，收到任意字节即自动重置，正是「多久没吐字」的语义。此前设 0 导致链路半死（丢包但
    // socket 未报错）时既不报错也不结束：无限挂起、思考计时器一直跳、用户只能手动停止。这里用首字节前的宽松初值
    // （同时覆盖「等响应头」那段），进流后由 [stream] 收窄为间隔阈值。
    private val client = http.derived(readTimeoutSeconds = idleTimeoutBeforeFirstByteSeconds)

    /** 按 provider 类型分派原生格式实现。 */
    private fun formatOf(type: ProviderType): ChatStreamFormat = when (type) {
        ProviderType.OpenAI -> OpenAiStreamFormat
        ProviderType.OpenAIResponses -> OpenAiResponsesStreamFormat
        ProviderType.Claude -> ClaudeStreamFormat
        ProviderType.Google -> GeminiStreamFormat
    }

    override fun stream(request: ChatStreamRequest): Flow<ChatStreamEvent> = flow {
        val format = formatOf(request.provider.type)
        val call = client.newCall(format.buildRequest(request))
        val job = currentCoroutineContext().job
        // 取消 → 立即掐 socket：收集器被取消（停止按钮）时，看门狗子协程在挂起点当场抛
        // CancellationException，finally 立即 call.cancel()，阻塞中的 execute()/readUtf8Line()
        // 抛异常退栈（Android libcore close 前先 shutdown，阻塞读即时唤醒）。
        // ⚠ 为何是看门狗协程而非 Job.invokeOnCompletion：默认档要等 Job **完全终结**才回调，
        // 而卡在阻塞读里的协程体恰恰等不到终结（鸡生蛋）；onCancelling=true 语义正确但属
        // InternalCoroutinesApi，本项目编译拒绝。取消会**立即**传播给子协程——awaitCancellation()
        // 永挂直到取消，正是「进入 cancelling 态瞬间即触发」的纯公开 API 等价物。
        // Job 已取消后抛出的 IOException 走协程抑制语义，不会变成失败噪音；
        // 正常收流后 finally 显式收掉看门狗，call.cancel() 是无害空操作。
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
                        // 非 2xx 只抛人话（httpFailureMessage 分类映射）；原始响应体细节归抓包调试页（NetworkDebugInterceptor 已全量记录）
                        // ⚠ return@use 而非 return@flow：非局部返回穿不出 coroutineScope（编译器禁止），
                        // 退出 use 块后走同一条 finally 收尾，语义不变
                        // P8-4：透传状态码 + Retry-After（429 限流的重试调度依据）
                        emit(ChatStreamEvent.Failed(httpFailureMessage(response.code), response.code, response.header("Retry-After")?.toLongOrNull()?.times(1000)))
                        return@use
                    }
                    val source = response.body!!.source()
                    // 首字节前用宽松阈值（等模型开口），读到任意一行即收窄为间隔阈值（心跳行也算“还活着”）
                    source.timeout().timeout(idleTimeoutBeforeFirstByteSeconds, TimeUnit.SECONDS)
                    var sawFirstLine = false
                    var endedByParser = false
                    // 语义结束标记（OpenAI finish_reason / Gemini finishReason / [DONE]）：流到尾仍为 false = 被提前掐断
                    var sawEndSentinel = false
                    var usage: TokenUsage? = null
                    val toolCallsAcc = mutableMapOf<Int, ToolCallAcc>()
                    // 协议专有块（Claude thinking/redacted_thinking）——回传用，不参与渲染（见 NativeBlock）
                    val nativeBlocksAcc = mutableMapOf<Int, NativeBlockAcc>()
                    // 内容块原始顺序（Claude 明令不得重排；OpenAI/Gemini 默认空实现不收）
                    val blockOrder = mutableMapOf<Int, BlockKind>()
                    while (true) {
                        // 每行先显式检查取消（心跳/注释行刷屏时不依赖 emit 挂起点也能即时退出，抛 CancellationException）
                        job.ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (!sawFirstLine) {
                            sawFirstLine = true
                            source.timeout().timeout(idleTimeoutStreamingSeconds, TimeUnit.SECONDS)
                        }
                        // 帧级解码（纯函数，住 codec/stream）：data: 前缀 / [DONE] / event: 与注释行过滤。
                        // 传输层三件（读行、超时收窄、取消检查）必须留在本循环里，见 SseFrameDecoder KDoc 的分层表。
                        val payload = when (val frame = SseFrameDecoder.decode(line)) {
                            SseFrame.Ignore -> continue
                            SseFrame.Done -> { sawEndSentinel = true; break } // OpenAI 兼容结束哨兵
                            is SseFrame.Data -> frame.payload
                        }
                        // 先积累用量（各 provider 的 usage 一般出现在流的最后一个 chunk），再解析增量
                        runCatching { format.parseUsage(payload) }.getOrNull()?.let { usage = it }
                        // 语义结束标记（OpenAI finish_reason / Gemini finishReason）只记标志、**不**就地收流：
                        // 标记之后的 chunk 还可能带 usage（OpenAI include_usage 的独立 chunk），收流时机仍交给 [DONE] / EOF
                        if (format.marksStreamEnd(payload)) sawEndSentinel = true
                        // OpenAI 兼容的 tool_calls 按 index 分片到达，逐 chunk 归并（流尾一起发出）；
                        // 工具名一到就先发 ToolCallStart，让 UI 立即渲染「工具进行中」行（名字未到的分片不发）
                        format.accumulateToolCalls(payload, toolCallsAcc)
                        // 协议专有块（Claude thinking 块的三段式）同步累积，流尾封块回传
                        format.accumulateNativeBlocks(payload, nativeBlocksAcc)
                        // 块序列（Claude：thinking 与 tool_use 的交错顺序必须原样回传）
                        format.accumulateBlockOrder(payload, blockOrder)
                        // 单事件解析失败不打断整条流（对齐 MR 每事件 try/catch 兜底）
                        val events = runCatching { format.parseDelta(payload) }.getOrDefault(emptyList())
                        // 已知名字的工具调用先发 ToolCallStart（每个调用只发一次）：UI 立即渲染执行中行，不等流尾收齐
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
                    // 流尾收齐本轮全部工具调用（若有），先于 Done 发出，供编排层决策是否执行工具再发下一轮。
                    // 名字为空/空串的调用（非标准网关分片缺失、字段位置不标准导致没收全）直接丢弃：
                    // 放行只会制造一个必然查不到目录的 dispatch，丢弃后模型下一轮自然反馈无工具可用。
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
                    // 块序列（Claude 才非空）：按 index 升序还原真实位次，**先于 Done** 发出
                    if (blockOrder.isNotEmpty()) {
                        emit(ChatStreamEvent.ContentOrder(blockOrder.toSortedMap().values.toList()))
                    }
                    // 协议专有块封块回传（Claude thinking/redacted_thinking）：**先于 Done** 发出，
                    // 让编排层在构造下一轮 assistant 消息时手里已有块；无签名的块丢弃（回传无意义且会 400）。
                    nativeBlocksAcc.values.forEach { acc ->
                        // 封块逻辑提出为 claudeNativeBlockOf：中间重建环节单独可测（无签名者返回 null 即丢弃）
                        claudeNativeBlockOf(acc)?.let { emit(ChatStreamEvent.NativeBlockReceived(it)) }
                    }
                    when {
                        // parser 已发过 Done（Claude message_stop）/ Failed（拦截等）：正常收尾，不再补
                        endedByParser -> Unit
                        // 见过语义结束标记，或本轮已收齐工具调用（非标准网关可能不发 finish_reason，工具链按正常放行）→ 正常收尾
                        sawEndSentinel || pendingCalls.isNotEmpty() -> emit(ChatStreamEvent.Done(usage))
                        // 都没有 = 流被提前掐断（EOF 早退）：内容仍由上层中断收尾落库，但必须出声，不能静默当成功
                        else -> emit(ChatStreamEvent.Failed("连接提前断开，未收到生成结束标记"))
                    }
                }
            } catch (e: IOException) {
                // 取消收口：看门狗 call.cancel() 会让阻塞中的 execute()/readUtf8Line() 抛 IOException
                // （实证 Windows/Android 皆如此唤醒）——Job 已取消时一律收敛为 CancellationException，
                // 上层走「静默存半截」的取消分支，不让 socket 异常冒成失败噪音
                if (!job.isActive) throw CancellationException("Stream cancelled", e)
                throw e
            } finally {
                socketWatchdog.cancel()
                call.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)
}

/**
 * HTTP 非 2xx → 用户可读文案的入口：实现在 `transport/HttpFailure`（全能力共用一处）。
 * 保留本包的 internal 别名，流式主干与既有测试（HttpFailureMessageTest）零改动。
 */
internal fun httpFailureMessage(code: Int): String = HttpFailure.message(code)
