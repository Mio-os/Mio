package com.mine.minechat.feature.chat

import android.util.Log
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStatsCollector
import com.mine.minechat.core.model.NativeBlock
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ToolCall
import com.mine.minechat.core.agent.AgentToolOutcome
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 生成管线的消息 part 流水（自 [ChatGenerationRunner] 拆出的顶层纯函数组，同包零迁移成本）：
 * 流式累积（[appendPart]）、思考段关口（[closeOpenThinking]）、收尾归一（[finalParts]）。
 */

/** 关闭末尾未结束的思考段：思考后紧接正文由 [appendPart] 的 Text 分支关；工具插队走这里手动关，否则 UI「分析中」永不落地。 */
internal fun closeOpenThinking(parts: MutableList<ChatMessagePart>) {
    val last = parts.lastOrNull()
    if (last is ChatMessagePart.Thinking && last.finishedAt == null) {
        parts[parts.lastIndex] = last.copy(finishedAt = System.currentTimeMillis())
    }
}

/** 追加 part：同类型连续段合并（对齐 MR 逐 chunk 累积），思考/正文穿插保持原始顺序；离开思考态时结算上一段思考的结束时间。 */
internal fun appendPart(parts: MutableList<ChatMessagePart>, next: ChatMessagePart) {
    val last = parts.lastOrNull()
    when {
        next is ChatMessagePart.Thinking && last is ChatMessagePart.Thinking -> {
            parts[parts.lastIndex] = last.copy(content = last.content + next.content)
        }
        next is ChatMessagePart.Text && last is ChatMessagePart.Thinking -> {
            if (last.finishedAt == null) parts[parts.lastIndex] = last.copy(finishedAt = System.currentTimeMillis())
            parts.add(next)
        }
        next is ChatMessagePart.Text && last is ChatMessagePart.Text -> {
            parts[parts.lastIndex] = last.copy(content = last.content + next.content)
        }
        else -> parts.add(next)
    }
}

/**
 * 工具回媒体（图片生成 D6/r1）：工具结果带回显 URI 时逐个追加为 Image part——落点 = 工具行之后、
 * tool 消息回填之前；空列表零变化（JVM 可测）。Image part = 展示/落库通道（粘性块不进任务盒，
 * 与用户发图同款渲染），**不进任何 prompt**（`ChatInputMapper` 历史映射忽略 Image，模型可见面只有工具文本）。
 */
internal fun appendToolImages(parts: MutableList<ChatMessagePart>, images: List<String>) {
    images.forEach { parts.add(ChatMessagePart.Image(it)) }
}

/**
 * 把协议专有块（Claude thinking+signature）的**签名**贴到最近一段思考 part 上。
 *
 * 为什么必须落库：跨任务原样回传时，历史 thinking 块要带原始签名，缺了 Claude 硬校验直接 400
 * （`{type:"thinking", thinking, signature}` 三键缺一不可）。签名是加密串，只搬运不改写。
 *
 * 找不到思考 part（该块不是思考块 / 已被关掉）时静默跳过——签名落不了库不阻塞生成。
 */
internal fun attachThinkingSignature(parts: MutableList<ChatMessagePart>, block: NativeBlock) {
    if (block.protocol != ProviderType.Claude) return
    val sig = block.payload["signature"]?.jsonPrimitive?.contentOrNull ?: return
    if (sig.isBlank()) return
    val idx = parts.indexOfLast { it is ChatMessagePart.Thinking }
    if (idx < 0) return
    parts[idx] = (parts[idx] as ChatMessagePart.Thinking).copy(signature = sig)
}

/**
 * 执行本轮全部工具调用并回填：
 * 每步落一个 Tool part 供展示、往 `messages` 追加配对 tool 消息供下一轮。
 *
 * 占位行匹配顺序是契约：先按名字找 running 占位，再退到首个 running 占位——非标准网关会分片流式发 name，
 * `ToolCallStart` 里的名字是局部名，流尾完整名匹配不上，只能按位置兜底，否则遗留永久高亮的孤儿行。
 *
 * @return 本轮回填的 tool 消息、结果字符总量（轮间增量估算的加数）、逐调用结果（供循环落 `tool/result`）
 */
internal suspend fun runToolRound(
    toolDispatcher: ToolDispatcher,
    toolCalls: List<ToolCall>,
    parts: MutableList<ChatMessagePart>,
    stats: GenerationStatsCollector,
    round: Int,
    onDelta: (List<ChatMessagePart>) -> Unit,
): ToolRoundOutput {
    var roundResultChars = 0
    val toolMessages = mutableListOf<PromptMessage>()
    val outcomes = mutableListOf<AgentToolOutcome>()
    for ((call, result, elapsed) in runToolCalls(toolDispatcher, toolCalls)) {
        outcomes += AgentToolOutcome(call.id, result.isError, result.text)
        stats.onToolRun(elapsed)
        roundResultChars += result.text.length
        // 工具执行留痕（取证面，接全局 ProbeGate；R8 不剥 android.util.Log——AGP 默认规则无剥离，此行必须自带闸）
        if (ProbeGate.ON) {
            Log.d("MineChat", "[工具执行] round=$round name=${call.name} args=${call.arguments} result.len=${result.text.length} isError=${result.isError}")
        }
        val donePart = ChatMessagePart.Tool(
            call.name,
            result.text,
            arguments = call.arguments.toString(),
            // 服务商原样调用 id：落库后跨任务回传时 tool_use↔tool_result 的配对键
            toolCallId = call.id,
        )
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
        toolMessages += PromptMessage("tool", listOf(result.text), toolCallId = call.id, toolName = call.name)
        onDelta(parts.toList())
    }
    return ToolRoundOutput(toolMessages, roundResultChars, outcomes)
}

/** [runToolRound] 的产出（M1：回填消息不再由本函数直接写进循环持有的表，改由循环统一追加）。 */
internal data class ToolRoundOutput(
    val messages: List<PromptMessage>,
    val resultChars: Int,
    val outcomes: List<AgentToolOutcome>,
)

/** 收尾归一（顶层纯函数，JVM 可测）：滤纯空白正文、思考段补结束时间、工具行去「执行中」态。正文不做任何推断性改写。
 * 全空返回空列表——落库门槛收紧：空响应由收尾处（finishPersist）判错走底部 Snackbar，不再落「（空回复）」兜底。
 */
internal fun finalParts(parts: List<ChatMessagePart>): List<ChatMessagePart> {
    val finished = parts
        // 纯空白正文（工具调用前模型流的空行）不落库，保持 message_part 干净
        .filterNot { it is ChatMessagePart.Text && it.content.isBlank() }
        .map { p ->
            when {
                p is ChatMessagePart.Thinking && p.finishedAt == null -> p.copy(finishedAt = System.currentTimeMillis())
                // 收尾归一：工具行不该带着「执行中」态落库（取消/失败时占位行可能没等到回填）
                p is ChatMessagePart.Tool && p.running -> p.copy(running = false)
                else -> p
            }
        }
    return finished
}
