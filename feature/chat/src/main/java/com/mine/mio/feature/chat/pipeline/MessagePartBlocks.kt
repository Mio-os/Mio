package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.model.ChatMessagePart

// 消息 part 分组块：连续「思考+工具」合成 ThinkingBlock，其它 part 单独成 ContentBlock，顺序不变；
// ContentBlock.partIndex = part 在原始 parts 里的下标（富内容块标识要素）
sealed interface MessagePartBlock {
    val entryKey: Int
    data class ThinkingBlock(val steps: List<ChatMessagePart>, val partIndex: Int, override val entryKey: Int) : MessagePartBlock
    data class ContentBlock(val part: ChatMessagePart, val partIndex: Int, override val entryKey: Int) : MessagePartBlock
}

// 把消息 parts 分组：连续思考/工具聚成 ThinkingBlock；遇其它 part 先冲刷再单独成内容块；
// 运行中到达的图 = 工具回显图，收进思考块配给工具行；用户独立发图照旧独立成块
fun List<ChatMessagePart>.groupMessageParts(): List<MessagePartBlock> {
    val result = mutableListOf<MessagePartBlock>()
    val thinking = mutableListOf<ChatMessagePart>()
    var thinkingStart = 0
    // 消息内按显示顺序编号。来源卡完成时可从正文前移到正文后，单独从 -1 起编号。
    var nextBlock = 0
    var nextSearch = -1

    fun flush() {
        if (thinking.isNotEmpty()) {
            result.add(MessagePartBlock.ThinkingBlock(thinking.toList(), thinkingStart, nextBlock++))
            thinking.clear()
        }
    }

    forEachIndexed { index, part ->
        when (part) {
            is ChatMessagePart.Thinking,
            is ChatMessagePart.Tool,
            is ChatMessagePart.Hook,
            -> {
                if (thinking.isEmpty()) thinkingStart = index
                thinking.add(part)
            }

            // 思考/工具运行中到达的图 = 工具回显图，收进思考块；累积器为空（用户独立发图）走 else
            is ChatMessagePart.Image if thinking.isNotEmpty() -> thinking.add(part)

            // 纯空白正文（工具调用前模型常流一个换行 delta）直接丢弃：不产生空容器、也不打断思考链合并
            is ChatMessagePart.Text if part.content.isBlank() -> Unit

            // 跨轮协议原生状态块对 UI 完全不可见：不产生容器、也不打断思考链合并
            is ChatMessagePart.NativeState -> Unit

            else -> {
                flush()
                val entryKey = if (part is ChatMessagePart.WebSearch) nextSearch-- else nextBlock++
                result.add(MessagePartBlock.ContentBlock(part, index, entryKey))
            }
        }
    }
    flush()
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

// 折叠盒渲染步：思考 → Think；工具 → Tool 并吞并紧随的回显图；钩子 → Hook；无主图 → StandaloneImage 兜底独立渲染
internal sealed interface ChainStep {
    data class Think(val part: ChatMessagePart.Thinking) : ChainStep
    data class Tool(val part: ChatMessagePart.Tool, val images: List<ChatMessagePart.Image>) : ChainStep
    data class Hook(val part: ChatMessagePart.Hook) : ChainStep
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
            is ChatMessagePart.Hook -> {
                flushTool()
                result.add(ChainStep.Hook(step))
            }
            is ChatMessagePart.Image ->
                if (toolPart != null) toolImages.add(step) else result.add(ChainStep.StandaloneImage(step))
            else -> Unit // Summary/Document 不进折叠盒（分组层已冲刷）；防御跳过
        }
    }
    flushTool()
    return result
}

internal val MessagePartBlock.readPartIndex: Int
    get() = when (this) {
        is MessagePartBlock.ThinkingBlock -> partIndex
        is MessagePartBlock.ContentBlock -> partIndex
    }
