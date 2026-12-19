package com.mine.mio.core.agent.runtime

import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStatsCollector
import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptImage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.RunOutputArtifact
import com.mine.mio.core.model.ToolCall
import com.mine.mio.core.agent.AgentToolOutcome
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.log.ProbeGate
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

// 生成管线的消息 part 流水：流式累积、思考段关口、收尾归一（顶层纯函数组）。
// 生产默认空回调哨兵：RoundStreamApplier 识别此引用后跳过每 token 全量 snapshot 物化（O(delta) 零整串拷贝）。
val NoopPartsDelta: (List<ChatMessagePart>) -> Unit = com.mine.mio.core.domain.session.NoopTurnDelta

// 关闭末尾未结束的思考段（工具插队时手动关，否则 UI「分析中」永不落地）。
fun closeOpenThinking(parts: MutableList<ChatMessagePart>) {
    val last = parts.lastOrNull()
    if (last is ChatMessagePart.Thinking && last.finishedAt == null) {
        parts[parts.lastIndex] = last.copy(finishedAt = System.currentTimeMillis())
    }
}

// 工具回媒体：结果带回显 URI 时逐个追加为 Image part（只做展示/落库，不进任何 prompt）。
fun appendToolImages(parts: MutableList<ChatMessagePart>, images: List<String>) {
    images.forEach { parts.add(ChatMessagePart.Image(it)) }
}

// 交付卡回填（#72 M4）：present 宣告的成品 → Deliverable part（展示+落库，不进 prompt）。
fun appendToolDeliverables(parts: MutableList<ChatMessagePart>, deliverables: List<ChatMessagePart.Deliverable>) {
    deliverables.forEach { parts.add(it) }
}

// 把协议专有块（Claude thinking）的签名贴到最近一段思考 part 上（跨任务回传时缺签名 Claude 会 400）。
// 找不到思考 part 时静默跳过。
fun attachThinkingSignature(parts: MutableList<ChatMessagePart>, block: NativeBlock) {
    if (block.protocol != ProviderType.Claude) return
    val sig = block.payload["signature"]?.jsonPrimitive?.contentOrNull ?: return
    if (sig.isBlank()) return
    val idx = parts.indexOfLast { it is ChatMessagePart.Thinking }
    if (idx < 0) return
    parts[idx] = (parts[idx] as ChatMessagePart.Thinking).copy(signature = sig)
}

// 完整调用抵达即绑定参数和 ID；随后任何阶段取消都能回放已完成的模型输出。
internal fun bindToolCalls(parts: MutableList<ChatMessagePart>, calls: List<ToolCall>) {
    closeOpenThinking(parts)
    for (call in calls) {
        val index = parts.indexOfFirst {
            it is ChatMessagePart.Tool && it.running && it.toolCallId == null && it.name == call.name
        }.takeIf { it >= 0 } ?: parts.indexOfFirst {
            it is ChatMessagePart.Tool && it.running && it.toolCallId == null
        }
        val bound = ChatMessagePart.Tool(
            call.name,
            arguments = call.arguments.toString(),
            running = true,
            toolCallId = call.id,
            thoughtSignature = call.thoughtSignature,
        )
        if (index >= 0) parts[index] = bound else parts.add(bound)
    }
}

// 执行本轮全部工具调用并回填：落 Tool part 供展示、追加配对 tool 消息供下一轮。
// @return 回填的 tool 消息、结果字符总量、逐调用结果
suspend fun runToolRound(
    toolDispatcher: ToolDispatcher,
    toolCalls: List<ToolCall>,
    identity: com.mine.mio.core.domain.tool.TurnIdentity,
    parts: MutableList<ChatMessagePart>,
    stats: GenerationStatsCollector,
    round: Int,
    onDelta: (List<ChatMessagePart>) -> Unit,
    parallelTools: Set<String> = emptySet(),
    onOutputReady: (List<RunOutputArtifact>) -> Unit = {},
): ToolRoundOutput {
    var roundResultChars = 0
    val toolMessages = mutableListOf<PromptMessage>()
    // 视觉通道延迟追尾：同一轮多工具并发时，全部 tool 结果必须紧挨着 assistant(tool_calls) 连续排完，
    // 否则在两条 tool 之间插 user 图片消息会触发 OpenAI/Claude/Gemini 400。
    val pendingImageMessages = mutableListOf<PromptMessage>()
    val pendingHookContexts = mutableListOf<String>()
    val outcomes = mutableListOf<AgentToolOutcome>()
    val completed = runToolCalls(
        toolDispatcher,
        toolCalls,
        identity.copy(toolRound = round),
        parallelTools = parallelTools,
    ) { (call, result, elapsed) ->
        stats.onToolRun(elapsed)
        if (ProbeGate.agentDebugOn) {
            MineLog.w("Mio", "[工具执行] round=$round name=${call.name} args=${call.arguments} result.len=${result.text.length} isError=${result.isError}")
        }
        val donePart = ChatMessagePart.Tool(
            call.name,
            result.text,
            arguments = call.arguments.toString(),
            // 服务商原样调用 id：跨任务回传时 tool_use↔tool_result 的配对键
            toolCallId = call.id,
            thoughtSignature = call.thoughtSignature,
        )
        val placeholderIndex = parts.indexOfFirst { it is ChatMessagePart.Tool && it.toolCallId == call.id && it.running }
            .takeIf { it >= 0 }
            ?: parts.indexOfFirst { it is ChatMessagePart.Tool && it.toolCallId == null && it.name == call.name && it.running }
                .takeIf { it >= 0 }
            ?: parts.indexOfFirst { it is ChatMessagePart.Tool && it.toolCallId == null && it.running }
        if (placeholderIndex >= 0) {
            parts[placeholderIndex] = donePart
        } else {
            // 无占位（如 Gemini 整块到达未流 ToolCallStart）：新增行前同样关口思考段
            closeOpenThinking(parts)
            parts.add(donePart)
        }
        // 每项工具一完成即刻落回执与派生件：后续项取消时已成功结果不再丢失。
        appendToolImages(parts, result.images)
        appendToolDeliverables(parts, result.deliverables)
        result.mcpApp?.let { parts.add(it) }
        onDelta(parts.toList())
        if (!result.isError) {
            val artifacts = (result.artifacts.map { it.copy(sourceTool = it.sourceTool.ifBlank { call.name }) } +
                result.images.map { RunOutputArtifact("image", it, call.name) })
                .distinctBy { it.kind to it.reference }
            if (artifacts.isNotEmpty()) onOutputReady(artifacts)
        }
    }
    for ((call, result, _) in completed) {
        outcomes += AgentToolOutcome(call.id, result.isError, result.text, result.requiredReceiptId)
        roundResultChars += result.text.length
        // 错误结果同样回填 tool 消息并继续：让模型看到错误文本自纠重试；
        // toolName 单列：Gemini 的 functionResponse.name 要函数名而非调用 id
        toolMessages += PromptMessage("tool", listOf(result.text), toolCallId = call.id, toolName = call.name)
        if (result.additionalContexts.isNotEmpty()) {
            pendingHookContexts += result.additionalContexts.map { "[${call.name}] $it" }
        }
        if (result.modelImages.isNotEmpty() && identity.mediaCapabilities?.supportsImageInput != false) {
            pendingImageMessages += PromptMessage(
                role = "user",
                texts = listOf("（${call.name} 返回的图片）"),
                images = result.modelImages.map { PromptImage(it) },
            )
        }
        if (result.modelVideos.isNotEmpty() && identity.mediaCapabilities?.supportsVideoInput != false) {
            pendingImageMessages += PromptMessage(
                role = "user",
                texts = listOf("（${call.name} 返回的视频）"),
                videos = result.modelVideos,
            )
        }
    }
    if (pendingHookContexts.isNotEmpty()) {
        com.mine.mio.core.domain.lifecycle.RuntimeReminderEnvelope.wrapParts(pendingHookContexts)?.let { text ->
            toolMessages += PromptMessage(role = "user", texts = listOf(text))
        }
    }
    toolMessages += pendingImageMessages
    return ToolRoundOutput(toolMessages, roundResultChars, outcomes)
}

// runToolRound 的产出：回填消息由循环统一追加。
data class ToolRoundOutput(
    val messages: List<PromptMessage>,
    val resultChars: Int,
    val outcomes: List<AgentToolOutcome>,
)

// 中断收尾标记（对齐 ZCode interrupt-marker：被停止的轮次给模型留「工具未完成」事实，
// 而非让下一轮看见空 tool_result 猜谜——取消与失败两路共用同一文案，与 ZCode「外部故障中止同样是中止」口径一致）。
const val INTERRUPTED_TOOL_RESULT = "[工具未完成：回合在执行中被中断（停止或出错），此调用没有产生结果]"
const val INTERRUPTED_HOOK_DETAIL = "钩子在执行中被中断"

// 中断收尾：执行中的工具行/钩子行（running=true = 从未收尾）写中断标记并去执行态；已完成行一字不动。
// 必须在 finalParts 之前调用——finalParts 只清 running 态不补内容，空 content 会原样上线成空 tool_result。
fun markInterruptedTools(parts: List<ChatMessagePart>): List<ChatMessagePart> = parts.map { p ->
    when {
        p is ChatMessagePart.Tool && p.running -> p.copy(content = INTERRUPTED_TOOL_RESULT, running = false)
        p is ChatMessagePart.Hook && p.running -> p.copy(
            detail = p.detail.ifBlank { INTERRUPTED_HOOK_DETAIL },
            status = "failed",
            running = false,
        )
        else -> p
    }
}

// 收尾归一：滤纯空白正文、思考段补结束时间、工具/钩子行去「执行中」态；全空返回空列表（空响应由收尾处判错）。
fun finalParts(parts: List<ChatMessagePart>): List<ChatMessagePart> {
    val finished = parts
        // 纯空白正文不落库
        .filterNot { it is ChatMessagePart.Text && it.content.isBlank() }
        .map { p ->
            when {
                p is ChatMessagePart.Thinking && p.finishedAt == null -> p.copy(finishedAt = System.currentTimeMillis())
                // 工具行不带「执行中」态落库
                p is ChatMessagePart.Tool && p.running -> p.copy(running = false)
                p is ChatMessagePart.Hook && p.running -> p.copy(
                    status = if (p.status == "running") "completed" else p.status,
                    running = false,
                )
                p is ChatMessagePart.WebSearch && p.report.running -> p.copy(report = p.report.copy(running = false, error = "搜索已中断"))
                else -> p
            }
        }
    return finished
}
