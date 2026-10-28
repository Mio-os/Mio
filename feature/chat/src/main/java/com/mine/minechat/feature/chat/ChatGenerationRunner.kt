package com.mine.minechat.feature.chat

import android.util.Log
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssembler
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.domain.tool.bindingTools
import com.mine.minechat.core.domain.toolloop.ToolLoopBudget
import com.mine.minechat.core.domain.toolloop.ToolLoopCompactor
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BlockKind
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ChatStreamRequest
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.model.forType
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 聊天生成管线（自 ChatViewModel 拆出的协作类，语义与原实现逐行一致）：
 * 解析模型/服务商 → 绑定工具清单 → ST 管线拼 prompt → 流式累积（工具多轮循环）→ 回调增量/收尾 parts。
 * 本类只管「生成」不碰 UI 状态：气泡列表刷新走 [onDelta]、落库时机由 [persist] 入参决定、
 * 首个内容 delta 走 [generate] 的 `onFirstToken` 回调（退出「等待首响应」态）。
 * ⚠ `onFirstToken` 是**每次调用**入参而非构造参数（2026-09-25 进程级宿主整改）：宿主支持跨会话并发，
 * 单例 runner 无法在构造期知道本次是哪条在飞生成，回调必须带在调用上才能报到对的令牌。
 * 落库门槛收紧（用户拍板契约）：流正常收尾且归一后内容非空才落库——助手消息只放「正确且有响应」的正当内容；
 * 空响应（含 200 非 SSE body 误判场景）判错走底部 Snackbar，不落「（空回复）」。
 * **中断也落库（2026-09-24 契约修订）**：取消与失败统一走 [persistPartial]——归一后非空即落库（断网半截不再丢、
 * 思考段补结束时间使计时器停住），差别只在出声与否（取消静默 / 失败 Snackbar）；全空仍不落空气泡。
 */
internal class ChatGenerationRunner(
    private val selection: ChatSelection,
    private val modelRepo: ModelRepository,
    private val providerRepo: ProviderRepository,
    private val chatStreamRepo: ChatStreamRepository,
    private val toolCatalog: ToolCatalog,
    private val toolDispatcher: ToolDispatcher,
    private val toolDescriptionRepo: ToolDescriptionRepository,
    private val promptAssembler: ChatPromptAssembler,
    /** 工具循环的轮间瘦身（清旧/压缩/溢出恢复，`design/功能/工具循环预算/方案.md`）。 */
    private val compactor: ToolLoopCompactor,
) {

    /** 共用生成管线：解析模型/服务商 → 拼 prompt → 流式累积 → 回调增量 / 收尾。 */
    suspend fun generate(
        assistant: Assistant,
        /** 会话配置快照（#47：生成零引用，路线/载荷/开关全读这份；null = 新聊天/坏 JSON 哨兵）。 */
        sessionConfig: SessionConfig?,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        /** 收到首个内容 delta 时回调（每轮首个 delta 各回调一次——同时熄灭首响等待与轮间等待；按次传入以支持跨会话并发）。 */
        onFirstToken: () -> Unit,
        /** 工具轮结果回填完（即将发下一轮请求）时回调一次：亮「轮间等待」转圈，覆盖压缩与下一轮首字前的空窗。 */
        onRoundAwaiting: () -> Unit,
        persist: suspend (parts: List<ChatMessagePart>, modelId: String?, usage: TokenUsage?, lastUsage: TokenUsage?, stats: GenerationStats?, startedAt: Long, finishedAt: Long) -> Unit,
        onDelta: (parts: List<ChatMessagePart>) -> Unit,
        scope: GenerationScope? = null, // 无头生成覆盖（子代理）；null = 主聊天当前选中 + 助手当前值
        sessionModelId: String? = null, // 本会话的模型（会话级权威，见 [resolveModelId]）
    ) {
        val modelId = resolveModelId(scope, sessionModelId, selection.currentModelId.value, assistant)
        if (modelId.isBlank()) error("尚未选择模型，请先在输入栏或「模型」页选一个模型。")
        val model = modelRepo.getById(modelId) ?: error("未找到模型「$modelId」，可能已被删除。")
        // 身份链按 id 直取（FK 同源），不再按名换算——重名提供商互不干扰
        val provider = providerRepo.getById(model.providerId) ?: error("未找到服务商「${model.providerName}」，可能已被删除。")
        // 无密钥也照常请求（对齐 MR：空 key 仍发 Authorization 头，成败交给服务端；兼容无密钥网关 / 本地 Ollama）
        // 工具组（会话快照优先，缺失回退助手；如 "agent"）→ 解析成要写进请求体的工具清单，再套用用户覆盖描述
        val overrides = toolDescriptionRepo.overrides.first()
        val localTools = resolveLocalTools(scope, sessionConfig, assistant)
        val enabledMcpTools = resolveMcpTools(scope, sessionConfig, assistant)
        val toolDefinitions = toolCatalog.bindingTools(localTools, enabledMcpTools).map { tool ->
            val override = overrides[tool.definition.name]
            if (override == null) tool.definition else tool.definition.copy(description = override)
        }
        val parts = mutableListOf<ChatMessagePart>()
        val startedAt = System.currentTimeMillis()
        // ST 组装管线全链（#47 快照制：模式路由/载荷/开关经会话 config，语义见 ChatPromptAssembler KDoc）；{{model}} 宏取 wire 名
        // sessionId 供记忆注入六宏的会话级池（{{memory_session}}/{{profile_session}}）
        val sid = scope?.sessionId ?: selection.selectedSessionId.value
        val assembled = promptAssembler.assemble(assistant, sessionConfig, model.wireId, history, userInput, sid)
        var messages = assembled.messages.toMutableList()
        var round = 0
        // 工具循环预算（方案 D5/D6）：窗口未手填按默认 262000，模型行缺失 = 0 = 预算闸禁用；溢出恢复每次生成只试一次
        val windowTokens = TaskModelResolver.chatWindowTokens(model)
        val toolDefsChars = toolDefinitions.sumOf { it.name.length + it.description.length + it.inputSchema.toString().length }
        var overflowRetried = false
        // 任务级统计收集（2026-10-17 统计栏改版）：计时/请求数 + token 三项求和（usage 列「本次生成累计」新语义）
        val stats = GenerationStatsCollector()
        // 收到首个内容 delta 时退出等待态：胶囊描边由闪烁转旋转、列表转圈消失。
        // 逐轮重置（loop 头）：工具循环每轮首个 delta 都要熄灭「轮间等待」转圈（onFirstToken 每轮各回调一次）
        var streamStarted = false
        fun markStreamStarted() {
            if (!streamStarted) {
                streamStarted = true
                stats.onFirstToken(System.currentTimeMillis())
                onFirstToken()
            }
        }
        // 收尾落库门槛：空响应 = 错误（抛给 runGenerate → 底部 Snackbar），不落「（空回复）」入库；lastRoundUsage = 末轮真实 usage（与 stats.usage() 累计分立，上下文环用）
        var lastRoundUsage: TokenUsage? = null
        suspend fun finishPersist() {
            val final = finalParts(parts.toList())
            if (final.isEmpty()) error("模型返回了空响应")
            persist(final, model.id, stats.usage(), lastRoundUsage, stats.stats(), startedAt, System.currentTimeMillis())
        }
        // 中断收尾（取消 / 失败共用）：归一已生成内容（滤纯空白正文、补思考段结束时间 → 计时器停、下掉工具「执行中」态）
        // → 非空则落库（生成多少看多少），全空不落空气泡。返回是否真落了库（失败文案层据此告知「已保留」）。
        // NonCancellable：中断与协程取消可能同时发生（点停止的瞬间连接报错），落库不得被取消打断。
        suspend fun persistPartial(): Boolean = withContext(NonCancellable) {
            val final = finalParts(parts.toList())
            if (final.isEmpty()) return@withContext false
            persist(final, model.id, stats.usage(), lastRoundUsage, stats.stats(), startedAt, System.currentTimeMillis())
            true
        }
        try {
            while (true) {
                round++
                // 本轮等待态复位：首 delta 的 onFirstToken 每轮都要能再触发（熄灭轮间转圈）；统计同点开轮（请求数 +1）
                streamStarted = false
                stats.onRoundStart(System.currentTimeMillis())
                val toolCalls = mutableListOf<ToolCall>()
                // 本轮收到的协议专有块（Claude thinking+signature）：随 assistant 消息原样回传下一轮。
                // 官方：工具回环内 assistant 的 thinking 块不得删改，否则 400；纯对话允许省略，故只在此回环内有意义。
                val nativeBlocks = mutableListOf<NativeBlock>()
                // 本轮的正文文本：官方要求 assistant 消息**原样**回传（块序 thinking → text → tool_use），
                // 漏掉正文即「重建消息」，与丢思考块同属被禁的改写（Claude 侧尤其严格）。
                val roundTexts = mutableListOf<String>()
                // 本轮内容块原始顺序（Claude 专有；官方明令不得重排，回传时必须原样回放）
                var blockOrder: List<BlockKind> = emptyList()
                var usage: TokenUsage? = null
                // 本轮是否已流出内容（思考/正文/工具行任一）——溢出恢复只受理「请求被当场拒、零内容」的失败
                var sawRoundContent = false
                try {
                    chatStreamRepo.stream(
                        ChatStreamRequest(
                            messages = messages,
                            // 请求体用 wire 名（"gpt-4o"）；model.id 是库主键（UUID），不进网络
                            modelId = model.wireId,
                            provider = provider,
                            tools = toolDefinitions,
                            // 采样合并链：会话快照垫底（缺快照才回退助手，见 resolveSampling）、预设级覆盖（仅非 null 参与）；
                            // maxTokens 只来自预设（助手/会话无此字段），null = 不进请求体（仅 Claude 格式补必填默认值）
                            maxTokens = assembled.sampling.maxTokens,
                            temperature = assembled.sampling.temperature?.toFloat()
                                ?: resolveSampling(sessionConfig, assistant).temperature,
                            topP = assembled.sampling.topP?.toFloat() ?: resolveSampling(sessionConfig, assistant).topP,
                            // 思考档位：无头 scope > 会话快照 > 助手；按当前协议取一份（缺配置回退协议默认，关闭/非法/空模板 = null）
                            extraBody = resolveThinking(scope, sessionConfig, assistant).forType(provider.type).buildExtraBody(),
                        ),
                    ).collect { event ->
                        when (event) {
                            is ChatStreamEvent.ThinkingDelta -> {
                                markStreamStarted()
                                sawRoundContent = true
                                appendPart(parts, ChatMessagePart.Thinking(event.text, createdAt = System.currentTimeMillis()))
                                onDelta(parts.toList())
                            }
                            is ChatStreamEvent.TextDelta -> {
                                markStreamStarted()
                                sawRoundContent = true
                                roundTexts.add(event.text)
                                appendPart(parts, ChatMessagePart.Text(event.text))
                                onDelta(parts.toList())
                            }
                            // 模型刚发起工具（参数可能还在流）→ 立即渲染「执行中」行（running 呼吸高亮），不等流尾
                            is ChatStreamEvent.ToolCallStart -> {
                                markStreamStarted()
                                sawRoundContent = true
                                // 发起工具 = 这段思考已结束，先关口（否则素模「思考→直接调工具」时容器永远「分析中」转圈）
                                closeOpenThinking(parts)
                                parts.add(ChatMessagePart.Tool(event.name, running = true))
                                onDelta(parts.toList())
                            }
                            is ChatStreamEvent.ToolCalls -> toolCalls.addAll(event.calls)
                            // 专有块只收不发 UI：它驱动的是下一轮请求的保真，不是渲染（思考文本已由 ThinkingDelta 显示）
                            is ChatStreamEvent.NativeBlockReceived -> nativeBlocks.add(event.block)
                            is ChatStreamEvent.ContentOrder -> blockOrder = event.kinds
                            is ChatStreamEvent.Done -> {
                                usage = event.usage
                                event.usage?.let { stats.onUsage(it) }
                            }
                            is ChatStreamEvent.Failed -> error("生成失败：${event.message}")
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // 溢出恢复（方案 D6）：上下文超限错误且本轮零内容（超限在请求头就被拒）→ 清旧+压缩一次、原请求重试一次；
                    // 重试再溢出即走下方既有失败路径（每次生成只恢复一次，不嵌套）
                    if (!overflowRetried && !sawRoundContent && ToolLoopBudget.isContextOverflow(e.message)) {
                        overflowRetried = true
                        if (ProbeGate.ON) {
                            Log.d("MineChat", "[工具循环预算] round=$round 上下文超限 → 清旧+压缩后重试一次")
                        }
                        messages = compactor.recoverFromOverflow(messages, assistant, sessionConfig ?: SessionConfig.of(assistant), model.id, windowTokens)
                        continue
                    }
                    throw e
                }
                // 本轮流正常收完：模型用时累加（失败/取消轮不进——异常路径另有处置）
                stats.onRoundEnd(System.currentTimeMillis())
                lastRoundUsage = usage // 末轮真实 usage：下一轮上下文 = 本次输入 + 本次输出

                if (toolCalls.isEmpty()) {
                    // 本轮未发起工具调用 = 最终回答，落库收尾（轮数不设界——模型自己收口是唯一正常出口，方案 D1）
                    finishPersist()
                    break
                }
                // 执行每步工具：回填 assistant(tool_calls) + tool(结果) 消息供下一轮，同时落一个 Tool part 供展示。
                // ToolCallStart 已先行渲染了 running 占位行；这里按名字找最后一个 running 位回填结果（同轮同名多调用逐个消费），
                // 没占位（如 Gemini 整块到达未流名字）的就地新增已完成行。
                messages.add(
                    PromptMessage(
                        "assistant",
                        // 逐字增量拼回整段正文（不回传 = 丢 assistant 的 text 块，Claude 视为「重建消息」）
                        texts = roundTexts.joinToString("").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList(),
                        toolCalls = toolCalls,
                        nativeBlocks = nativeBlocks,
                        // 原样回放块序（Claude 明令不得重排；其余协议为空 = 各格式自行决定顺序）
                        blockOrder = blockOrder,
                    ),
                )
                // 本轮新增工具结果总量（字符）——增量估算的加数（方案 §3 估算器）
                var roundResultChars = 0
                for ((call, result, elapsed) in runToolCalls(toolDispatcher, toolCalls)) {
                    stats.onToolRun(elapsed)
                    roundResultChars += result.text.length
                    // 工具执行留痕（取证面，接全局 ProbeGate；R8 不剥 android.util.Log——AGP 默认规则无剥离，此行必须自带闸）
                    if (ProbeGate.ON) Log.d("MineChat", "[工具执行] round=$round name=${call.name} args=${call.arguments} result.len=${result.text.length} isError=${result.isError}")
                    val donePart = ChatMessagePart.Tool(call.name, result.text, arguments = call.arguments.toString())
                    // 先按名字找 running 占位行；找不到再退到首个 running 占位（非标准网关会分片流式发 name，
                    // ToolCallStart 里的名字是局部名，流尾完整名匹配不上 → 按位置兜底替换，避免遗留永久高亮的孤儿行）
                    val placeholderIndex = parts.indexOfFirst { it is ChatMessagePart.Tool && it.name == call.name && it.running }
                        .takeIf { it >= 0 }
                        ?: parts.indexOfFirst { it is ChatMessagePart.Tool && it.running }
                    if (placeholderIndex >= 0) {
                        parts[placeholderIndex] = donePart
                    } else {
                        // 无占位（如 Gemini 整块到达未流 ToolCallStart）：新增行前同样关口思考段
                        closeOpenThinking(parts)
                        parts.add(donePart)
                    }
                    // 图片生成 D6/r1：工具结果带回显 URI → 逐个追加 Image part（图上屏 + 随消息落库；
                    // prompt 侧零足迹——ChatInputMapper 历史映射忽略 Image，模型可见面只有上方回填的文本）
                    appendToolImages(parts, result.images)
                    // 错误结果同样回填 tool 消息并继续下一轮：让模型看到错误文本自纠重试
                    // （轮数不设界，方案 D1——边界 = 上下文预算 + 溢出恢复 + 用户停止）
                    // toolName 单列：Gemini 的 functionResponse.name 要**函数名**而非调用 id（真机实证拿 id 即 400）
                    messages.add(
                        PromptMessage("tool", listOf(result.text), toolCallId = call.id, toolName = call.name),
                    )
                    onDelta(parts.toList())
                }
                // 轮间等待指示（2026-10-17 验收反馈「轮间无加载态 = 体感卡死」）：工具跑完即亮转圈，
                // 覆盖下面的轮间预算（压缩可能耗时数十秒）+ 下一轮请求首字前的整段空窗；下一轮首 delta 熄灭
                onRoundAwaiting()
                // 轮间预算（方案 D5）：工具结果回填后、下一轮请求发出前——业界统一时机（pi prepareNextTurn 同款）。
                // 两段式（清旧 → 仍越线则压缩）+ 全部失败降级语义收口在 compactor 内；纯内存不影响 DB 历史（D8）
                messages = compactor.shrinkIfNeeded(
                    messages = messages,
                    lastUsage = usage,
                    newResultChars = roundResultChars,
                    toolDefsChars = toolDefsChars,
                    windowTokens = windowTokens,
                    assistant = assistant,
                    sessionConfig = sessionConfig ?: SessionConfig.of(assistant),
                    chatModelId = model.id,
                    round = round,
                )
            }
        } catch (e: CancellationException) {
            // 中途停止：已生成内容落库（生成多少看多少）；归一后全空（含纯空白）不落空气泡、静默不报错；随后照常抛出取消收尾
            persistPartial()
            throw e
        } catch (e: Throwable) {
            // 非取消中断（断网 / IO 失败 / 服务端断流 / 工具执行抛错）：与「停止」同构收尾——半截内容一样落库、计时器一样停，
            // 差别只在要出声：随后抛出交 runGenerate 复位生成态 + Snackbar；已落库时包装成 InterruptedWithPersistedPartial，
            // 文案层补「已保留已生成的内容」，免得用户以为内容丢了去做重载/重生成白折腾。
            // ⚠ 顺序敏感：本分支必须排在 CancellationException 之后，协程取消语义不得被吞。
            throw if (persistPartial()) InterruptedWithPersistedPartial(e) else e
        }
    }
}

