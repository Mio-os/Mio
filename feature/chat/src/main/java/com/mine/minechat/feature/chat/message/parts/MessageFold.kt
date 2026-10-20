package com.mine.minechat.feature.chat.message.parts

import com.mine.minechat.core.model.ChatMessagePart

// 尾部保留的可折块数（用户 2026-10-17 拍板 = 3，与 core:domain ToolLoopCompactor KEEP_PAIRS=3 心智对齐）
internal const val FOLD_TAIL_BLOCKS = 3
// 链卡步数上限（用户拍板「明确用 3」）：完整链卡步数超过即进盒——纯工具链任务（无正文断链、
// 块数恒 1）的收纳口；流式中的在飞块（最后一个可折块）豁免：生成进度必须可见
internal const val FOLD_CHAIN_STEP_LIMIT = 3

/**
 * 块装箱折叠结果（`design/功能/块装箱/方案.md` §2）：纯派生态——不落库、每次重组现算（切片 + 计数，微秒级）。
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

/** 可折块：思考链卡片 + 正文内容块（中间正文「陪葬」是 2026-10-17 拍板的唯一行为变化）。 */
private fun MessagePartBlock.isFoldable(): Boolean = when (this) {
    is MessagePartBlock.ThinkingBlock -> true
    is MessagePartBlock.ContentBlock -> part is ChatMessagePart.Text
}

/**
 * 折叠策略（2026-10-17 二拍：纯链步数规则 + 完成态全收）：
 *
 * - **粘性块**（Image/Document/Summary）永不进盒、原位保序；
 * - **超限链卡**：步数 > [FOLD_CHAIN_STEP_LIMIT] 的完整链卡，无论位置皆可进盒（纯链任务收纳口）；
 *   流式中的在飞块（最后一个可折块）豁免；
 * - **流式态**：在飞块恒在场 + 向前补足 [FOLD_TAIL_BLOCKS] 个非超限可折块，其余进盒；
 * - **完成态**（用户拍板「任务结束只显示任务结果」）：全部可折块进盒，只保最后一个正文块
 *   （无正文则保最后一块防空盒）；终态 = `[盒] + 结果`；
 * - **资格门槛**：可折块 > 3 或存在超限链卡才折——小消息（≤3 块且无超限）零变化。
 */
internal fun List<MessagePartBlock>.foldBlocks(streaming: Boolean): FoldResult? {
    val foldableIdx = indices.filter { this[it].isFoldable() }
    if (foldableIdx.isEmpty()) return null
    val lastFoldableIdx = foldableIdx.last()

    fun isOversizeChain(i: Int): Boolean {
        val b = this[i]
        return b is MessagePartBlock.ThinkingBlock &&
            b.steps.size > FOLD_CHAIN_STEP_LIMIT &&
            !(streaming && i == lastFoldableIdx)
    }

    val hasOversize = foldableIdx.any { isOversizeChain(it) }
    if (foldableIdx.size <= FOLD_TAIL_BLOCKS && !hasOversize) return null

    // 保护集（留在场外直显）：流式 = 在飞块 + 补足 3（跳过超限——它们不占尾窗）；完成态 = 最终正文
    val protectedIdx = mutableSetOf<Int>()
    if (streaming) {
        protectedIdx.add(lastFoldableIdx)
        var protected = 1
        for (k in foldableIdx.size - 2 downTo 0) {
            if (protected >= FOLD_TAIL_BLOCKS) break
            val i = foldableIdx[k]
            if (isOversizeChain(i)) continue
            protectedIdx.add(i)
            protected++
        }
    } else {
        // 完成态只保最终正文；**无正文（纯链/中断任务）不保底**——2026-10-17 用户验收拍板：
        // 纯工具链 >3 步照收，气泡只剩盒头卡（防空盒后门曾把这场景漏掉）
        foldableIdx.lastOrNull { i ->
            val b = this[i]
            b is MessagePartBlock.ContentBlock && b.part is ChatMessagePart.Text
        }?.let { protectedIdx.add(it) }
    }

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
