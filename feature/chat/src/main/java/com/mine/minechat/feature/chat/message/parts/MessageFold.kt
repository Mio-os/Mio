package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart

// 块装箱折叠结果（纯派生，不落库、每次重组现算）：box = 进盒块、inline = 原位渲染块、
// boxAt = 盒头卡插在 inline 的第几位；null（foldBlocks 返回）= 不折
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

// 可折块：思考链卡片 + 正文内容块
private fun MessagePartBlock.isFoldable(): Boolean = when (this) {
    is MessagePartBlock.ThinkingBlock -> true
    is MessagePartBlock.ContentBlock -> part is ChatMessagePart.Text
}

// 折叠策略：流式态恒不折（过程块全直显）；完成态全部可折块进盒、只保最后一个正文块（无正文不保底）；
// 粘性块（Image/Document/Summary）永不进盒；无块数门槛，盒空 → null
internal fun List<MessagePartBlock>.foldBlocks(streaming: Boolean): FoldResult? {
    if (streaming) return null
    val foldableIdx = indices.filter { this[it].isFoldable() }
    if (foldableIdx.isEmpty()) return null

    // 完成态保护集：最后一个正文块（无正文不保底——纯链/中断任务整收）
    val protectedIdx = mutableSetOf<Int>()
    foldableIdx.lastOrNull { i ->
        val b = this[i]
        b is MessagePartBlock.ContentBlock && b.part is ChatMessagePart.Text
    }?.let { protectedIdx.add(it) }

    val foldableSet = foldableIdx.toHashSet()
    val box = mutableListOf<MessagePartBlock>()
    val inline = mutableListOf<MessagePartBlock>()
    var boxAt = -1
    forEachIndexed { i, block ->
        if (i in foldableSet && i !in protectedIdx) {
            if (boxAt < 0) boxAt = inline.size
            box.add(block)
        } else {
            inline.add(block)
        }
    }
    if (box.isEmpty()) return null
    if (boxAt < 0) boxAt = inline.size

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

// 块的稳定 key（grace 离场 / 弹窗复用）：思考链取首步身份，内容块取 partIndex
internal fun MessagePartBlock.foldKey(): String = when (this) {
    is MessagePartBlock.ThinkingBlock -> "chain_" + when (val s = steps.firstOrNull()) {
        is ChatMessagePart.Thinking -> "t${s.createdAt}"
        is ChatMessagePart.Tool -> "u${s.name}_${s.arguments.hashCode()}"
        null -> "empty"
        else -> "x${hashCode()}"
    }
    is MessagePartBlock.ContentBlock -> "content_$partIndex"
}
