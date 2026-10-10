package com.mine.minechat.feature.chat.message.parts

import android.util.Log
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.BuildConfig

/**
 * 消息 part 分组块：连续的「思考 + 工具」合成一个 [ThinkingBlock]，其它 part 单独成 [ContentBlock]，
 * 各块顺序与原始 parts 顺序保持一致（对齐 MR 的 groupMessageParts）。
 * [ContentBlock.partIndex] = part 在原始 parts 里的下标——富内容块标识（D7 messageId+partIndex+序号）要素。
 */
sealed interface MessagePartBlock {
    data class ThinkingBlock(val steps: List<ChatMessagePart>) : MessagePartBlock
    data class ContentBlock(val part: ChatMessagePart, val partIndex: Int) : MessagePartBlock
}

/**
 * 把消息的 parts 分组：连续的 [ChatMessagePart.Thinking] / [ChatMessagePart.Tool] 聚合成一个
 * [MessagePartBlock.ThinkingBlock]；遇到其它 part（正文等）先冲刷已累积的思考块，再单独成内容块。
 */
fun List<ChatMessagePart>.groupMessageParts(): List<MessagePartBlock> {
    val result = mutableListOf<MessagePartBlock>()
    val thinking = mutableListOf<ChatMessagePart>()

    fun flush() {
        if (thinking.isNotEmpty()) {
            result.add(MessagePartBlock.ThinkingBlock(thinking.toList()))
            thinking.clear()
        }
    }

    forEachIndexed { index, part ->
        when (part) {
            is ChatMessagePart.Thinking,
            is ChatMessagePart.Tool,
            -> thinking.add(part)

            // 纯空白正文（工具调用前模型常流一个换行 delta）直接丢弃：不产生空容器、也不打断思考链合并
            is ChatMessagePart.Text if part.content.isBlank() -> Unit

            else -> {
                flush()
                result.add(MessagePartBlock.ContentBlock(part, index))
            }
        }
    }
    flush()
    logPartBlocks(this, result)
    return result
}

/**
 * 调试日志：单条消息的 parts → blocks 全貌（tag=MineChat）。暴露「有哪些容器、共多少、各什么类型、空内容标记」。
 *
 * ⚠ 调用点在 `MessageBubble` 的组合体内 ⇒ **每达一次气泡重组就跑一次**（流式期末尾气泡 = 每 delta 一次），
 * 且 [describePart] 的字符串拼接在 `Log.d` 之前就已付出（logcat 级别过滤挡不住这部分）。
 * release 侧由 `BuildConfig.DEBUG` 常量折叠整段移除（含调用点与 [describePart]，R8 判不可达）；
 * debug 侧保留全貌供排查。
 */
internal fun logPartBlocks(parts: List<ChatMessagePart>, blocks: List<MessagePartBlock>) {
    if (!BuildConfig.DEBUG) return
    Log.d("MineChat", "════ message parts=${parts.size} → blocks=${blocks.size} ════")
    parts.forEachIndexed { i, p -> Log.d("MineChat", "  part[$i] ${describePart(p)}") }
    blocks.forEachIndexed { i, b ->
        when (b) {
            is MessagePartBlock.ThinkingBlock ->
                Log.d("MineChat", "  block[$i] ThinkingBlock ×${b.steps.size}: ${b.steps.joinToString(" | ") { describePart(it) }}")
            is MessagePartBlock.ContentBlock ->
                Log.d("MineChat", "  block[$i] ContentBlock: ${describePart(b.part)}")
        }
    }
}

/** 调试日志：单个 part 的可读描述（类型 + 关键字段 + 空/正文标记）。 */
internal fun describePart(part: ChatMessagePart): String = when (part) {
    is ChatMessagePart.Thinking -> "Thinking(len=${part.content.length}, created=${part.createdAt}, finished=${part.finishedAt})"
    is ChatMessagePart.Text -> "Text(len=${part.content.length}${if (part.content.isBlank()) " ·BLANK·" else ""})"
    is ChatMessagePart.Tool -> "Tool(name=${part.name}, args.len=${part.arguments.length}, content.len=${part.content.length}${if (part.running) " ·RUNNING·" else ""}${if (part.content.isBlank()) " ·EMPTY·" else ""})"
    is ChatMessagePart.Image -> "Image(url=${part.url})"
    is ChatMessagePart.Document -> "Document(file=${part.fileName})"
    is ChatMessagePart.Summary -> "Summary(len=${part.content.length}, folded=${part.foldedFromId}→${part.foldedToId}, created=${part.createdAt})"
}