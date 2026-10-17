package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart

// 尾部保留的可折块数（用户 2026-10-17 拍板 = 3，与 prompt 侧 ToolLoopCompactor KEEP_PAIRS=3 心智对齐）
internal const val FOLD_TAIL_BLOCKS = 3

/**
 * 块装箱折叠结果（`design/功能/块装箱/方案.md` §2）：纯派生态——不落库、每次重组现算（切片 + 计数，微秒级）。
 * [box] = 进盒的块（按原序）；[inline] = 原位渲染的块（尾部可折块 + 全部粘性块，按原序）；
 * [boxAt] = 盒头卡片插在 [inline] 的第几位（保持原顺序语义）；`null`（[foldBlocks] 返回）= 不折。
 */
internal data class FoldResult(
    val box: List<MessagePartBlock>,
    val inline: List<MessagePartBlock>,
    val boxAt: Int,
    val boxThinking: Int,
    val boxTool: Int,
    val boxText: Int,
) {
    val boxTotal: Int get() = box.size
}

/** 可折块：思考链卡片 + 正文内容块（中间正文「陪葬」是 2026-10-17 拍板的唯一行为变化）。 */
private fun MessagePartBlock.isFoldable(): Boolean = when (this) {
    is MessagePartBlock.ThinkingBlock -> true
    is MessagePartBlock.ContentBlock -> part is ChatMessagePart.Text
}

/**
 * 块的稳定 key（grace 离场动画 / 弹窗 LazyColumn 复用）：思考链取首步身份（流式期尾步增长不变身份），
 * 内容块取 partIndex。
 */
internal fun MessagePartBlock.foldKey(): String = when (this) {
    is MessagePartBlock.ThinkingBlock -> "chain_" + when (val s = steps.firstOrNull()) {
        is ChatMessagePart.Thinking -> "t${s.createdAt}"
        is ChatMessagePart.Tool -> "u${s.name}_${s.arguments.hashCode()}"
        null -> "empty"
        else -> "x${hashCode()}"
    }
    is MessagePartBlock.ContentBlock -> "content_$partIndex"
}

/**
 * 折叠策略：可折块总数 ≤ [FOLD_TAIL_BLOCKS] → `null`（零变化）；否则前缀可折块进盒、
 * 尾部 3 个可折块 + 全部**粘性块**（Image/Document/Summary——角色扮演内容与摘要行永不进盒）原位渲染。
 * 盒头插位 = 首个进盒块的原序映射（粘性块先于盒也保持原序，[boxAt] 可能 >0）。
 */
internal fun List<MessagePartBlock>.foldBlocks(): FoldResult? {
    val foldableIdx = indices.filter { this[it].isFoldable() }
    if (foldableIdx.size <= FOLD_TAIL_BLOCKS) return null
    val firstTailIdx = foldableIdx[foldableIdx.size - FOLD_TAIL_BLOCKS]

    val box = mutableListOf<MessagePartBlock>()
    val inline = mutableListOf<MessagePartBlock>()
    var boxAt = 0
    var boxAtAssigned = false
    forEachIndexed { i, block ->
        val foldable = block.isFoldable()
        if (i < firstTailIdx && foldable) {
            if (!boxAtAssigned) { boxAt = inline.size; boxAtAssigned = true }
            box.add(block)
        } else {
            inline.add(block)
        }
    }
    if (!boxAtAssigned) boxAt = inline.size

    var thinking = 0
    var tool = 0
    var text = 0
    box.forEach { b ->
        when (b) {
            is MessagePartBlock.ThinkingBlock -> b.steps.forEach { s ->
                when (s) {
                    is ChatMessagePart.Thinking -> thinking++
                    is ChatMessagePart.Tool -> tool++
                    else -> Unit
                }
            }
            is MessagePartBlock.ContentBlock -> if (b.part is ChatMessagePart.Text) text++
        }
    }
    return FoldResult(box, inline, boxAt, thinking, tool, text)
}
