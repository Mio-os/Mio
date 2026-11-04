package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart

/**
 * 块装箱折叠结果（档案 = `design/功能/块装箱/方案.md`〔冻结〕；语义现值 = 2026-11-04 DSH 对齐修订）：
 * 纯派生态——不落库、每次重组现算（切片 + 计数，微秒级）。
 * [box] = 进盒的块（按原序）；[inline] = 原位渲染的块（保护块 + 全部粘性块，按原序）；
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

/** 可折块：思考链卡片 + 正文内容块。 */
private fun MessagePartBlock.isFoldable(): Boolean = when (this) {
    is MessagePartBlock.ThinkingBlock -> true
    is MessagePartBlock.ContentBlock -> part is ChatMessagePart.Text
}

/**
 * 折叠策略（2026-11-04 DSH `turn-process` 语义对齐，用户拍板「该删就删」——块数阈值全撤）：
 *
 * - **流式态恒不折**（恒 null）：生成期过程块全部直显——对齐 DSH 详细档活轮行为
 *   （`stepGrouping="history"` ⇒ 轮开着组恒开、一条不折）；完成瞬间的统一进盒由消费方
 *   （MessagePartBlocksRenderer）grace 缓收兜跳变（守 ui-rules §3.9「消失一律缓收」）；
 * - **完成态**：全部可折块进盒，只保**最后一个正文块**（= DSH 的 answer：无 tool-call 的最终
 *   内容步）；无正文（纯链/中断任务）不保底——气泡只剩盒头卡（2026-10-17 用户验收拍板保留）；
 * - **粘性块**（Image/Document/Summary）永不进盒、原位保序；
 * - **无块数门槛**：可折块 1 个也照折（DSH 无条数阈值——单思考节点也成组收折）；
 *   唯一免折 = 无可折内容（盒空 → null：纯正文 / 纯粘性消息零变化）。
 */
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
