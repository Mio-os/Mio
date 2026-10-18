package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessagePart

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
 * 收尾归一（顶层纯函数，JVM 可测）：滤纯空白正文、思考段补结束时间、工具行去「执行中」态。正文不做任何推断性改写。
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
