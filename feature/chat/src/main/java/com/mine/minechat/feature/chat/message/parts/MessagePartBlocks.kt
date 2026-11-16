package com.mine.minechat.feature.chat.message.parts

import android.util.Log
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.BuildConfig

// 消息 part 分组块：连续「思考+工具」合成 ThinkingBlock，其它 part 单独成 ContentBlock，顺序不变；
// ContentBlock.partIndex = part 在原始 parts 里的下标（富内容块标识要素）
sealed interface MessagePartBlock {
    data class ThinkingBlock(val steps: List<ChatMessagePart>) : MessagePartBlock
    data class ContentBlock(val part: ChatMessagePart, val partIndex: Int) : MessagePartBlock
}

// 把消息 parts 分组：连续思考/工具聚成 ThinkingBlock；遇其它 part 先冲刷再单独成内容块；
// 运行中到达的图 = 工具回显图，收进思考块配给工具行；用户独立发图照旧独立成块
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

            // 思考/工具运行中到达的图 = 工具回显图，收进思考块；累积器为空（用户独立发图）走 else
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

// 卡序号表（partIndex → 消息内第几张 A2ui 卡）：A2UI 宿主账本的稳定身份。
// 绝对 partIndex 会漂移——落库收尾 finalParts 丢弃空白 Text 分片，其后分片下标全部前移；
// 卡序号只数 A2ui 分片，不受空白 Text 增删影响（M2.5 修复：回 home/退出重进后卡消失的根因）。
fun List<ChatMessagePart>.a2uiOrdinals(): Map<Int, Int> {
    var n = 0
    val out = LinkedHashMap<Int, Int>()
    forEachIndexed { index, part -> if (part is ChatMessagePart.A2ui) out[index] = n++ }
    return out
}

// 折叠盒渲染步：思考 → Think；工具 → Tool 并吞并紧随的回显图；无主图 → StandaloneImage 兜底独立渲染
internal sealed interface ChainStep {
    data class Think(val part: ChatMessagePart.Thinking) : ChainStep
    data class Tool(val part: ChatMessagePart.Tool, val images: List<ChatMessagePart.Image>) : ChainStep
    data class StandaloneImage(val part: ChatMessagePart.Image) : ChainStep
}

// 步骤配对纯函数（JVM 可测）：图跟紧随其前的工具走（Tool → Image×n，遇下一非图步截止）；
// 折叠窗口「再显示 N 步」以渲染步计数，图不占步数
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

// 调试日志：单条消息 parts → blocks 全貌（tag=MineChat）；release 侧由 BuildConfig.DEBUG 常量折叠整段移除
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

// 调试日志：单个 part 的可读描述（类型 + 关键字段 + 空/正文标记）
internal fun describePart(part: ChatMessagePart): String = when (part) {
    is ChatMessagePart.Thinking -> "Thinking(len=${part.content.length}, created=${part.createdAt}, finished=${part.finishedAt})"
    is ChatMessagePart.Text -> "Text(len=${part.content.length}${if (part.content.isBlank()) " ·BLANK·" else ""})"
    is ChatMessagePart.Tool -> "Tool(name=${part.name}, args.len=${part.arguments.length}, content.len=${part.content.length}${if (part.running) " ·RUNNING·" else ""}${if (part.content.isBlank()) " ·EMPTY·" else ""})"
    is ChatMessagePart.Image -> "Image(url=${part.url})"
    is ChatMessagePart.Document -> "Document(file=${part.fileName})"
    is ChatMessagePart.Summary -> "Summary(len=${part.content.length}, folded=${part.foldedFromId}→${part.foldedToId}, created=${part.createdAt})"
    is ChatMessagePart.Deliverable -> "Deliverable(path=${part.path}, desc=${part.description})"
    is ChatMessagePart.A2ui -> "A2ui(len=${part.raw.length}${if (part.closed) " ·CLOSED·" else ""})"
    is ChatMessagePart.WebSearch -> "WebSearch(running=${part.report.running})"
}

// 块的稳定 key（跨追加稳定）：思考链取首步身份，内容块取 partIndex（自 MessageFold.kt 迁入）
internal fun MessagePartBlock.foldKey(): String = when (this) {
    is MessagePartBlock.ThinkingBlock -> "chain_" + when (val s = steps.firstOrNull()) {
        is ChatMessagePart.Thinking -> "t${s.createdAt}"
        is ChatMessagePart.Tool -> "u${s.name}_${s.arguments.hashCode()}"
        null -> "empty"
        else -> "x${hashCode()}"
    }
    is MessagePartBlock.ContentBlock -> "content_$partIndex"
}
