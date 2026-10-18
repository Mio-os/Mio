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
 *
 * 工具回媒体（2026-10-18 r2 拍板「图收进工具行」）：**运行中**（思考/工具累积未冲刷）到达的
 * [ChatMessagePart.Image] = 工具生成的回显图 → 收进思考块 steps，由 [pairToolImages] 配给其工具行、
 * 渲染进详情面板（[ToolResultSheet]），时间线不再独立成块。用户发图在独立消息里、累积器为空
 * → 照旧走 else 独立成块（用户图渲染路径零变化）。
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

            // 思考/工具运行中到达的图 = 工具回显图（r2）：收进折叠盒配给工具行；累积器为空（用户独立发图）
            // 不命中本分支 → 走 else 独立成块，用户图行为不变
            is ChatMessagePart.Image if thinking.isNotEmpty() -> thinking.add(part)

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
 * 折叠盒渲染步（[pairToolImages] 产物，r2「图收进工具行」）：思考 → [Think]；工具 → [Tool] 并吞并
 * 紧随的连续 [ChatMessagePart.Image]（该工具的回显图，渲染进其详情面板）；无主图（前面没有工具的图，
 * 正常链路不发生的防御路径）→ [StandaloneImage] 兜底独立渲染——宁可显示也不静默吞数据。
 */
internal sealed interface ChainStep {
    data class Think(val part: ChatMessagePart.Thinking) : ChainStep
    data class Tool(val part: ChatMessagePart.Tool, val images: List<ChatMessagePart.Image>) : ChainStep
    data class StandaloneImage(val part: ChatMessagePart.Image) : ChainStep
}

/**
 * 步骤配对纯函数（JVM 可测）：折叠盒 steps（思考/工具/回显图混排）→ 渲染步——图跟**紧随其前的工具**走
 * （Tool → Image×n，遇下一非图步截止）。[ThinkingBlock] 的折叠窗口（「再显示 N 步」）以渲染步计数：
 * 图不渲染时间线行 ⇒ 不占步数，计数与可见行严格一致。
 */
internal fun pairToolImages(steps: List<ChatMessagePart>): List<ChainStep> {
    val result = mutableListOf<ChainStep>()
    var toolPart: ChatMessagePart.Tool? = null
    var toolImages = mutableListOf<ChatMessagePart.Image>()

    fun flushTool() {
        toolPart?.let { result.add(ChainStep.Tool(it, toolImages.toList())) }
        toolPart = null
        toolImages = mutableListOf()
    }

    steps.forEach { step ->
        when (step) {
            is ChatMessagePart.Thinking -> {
                flushTool()
                result.add(ChainStep.Think(step))
            }
            is ChatMessagePart.Tool -> {
                flushTool()
                toolPart = step
            }
            is ChatMessagePart.Image ->
                if (toolPart != null) toolImages.add(step) else result.add(ChainStep.StandaloneImage(step))
            else -> Unit // Summary/Document 不进折叠盒（分组层已冲刷）；防御跳过
        }
    }
    flushTool()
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