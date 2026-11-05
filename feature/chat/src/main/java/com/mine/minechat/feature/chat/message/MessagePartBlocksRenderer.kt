package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.message.parts.FoldedBoxCard
import com.mine.minechat.feature.chat.message.parts.MessagePartBlock
import com.mine.minechat.feature.chat.message.parts.PartBlockItem
import com.mine.minechat.feature.chat.message.parts.foldBlocks
import com.mine.minechat.feature.chat.message.parts.foldKey
import com.mine.minechat.feature.chat.message.parts.groupMessageParts
import kotlinx.coroutines.delay

// 块装箱 grace 离场两段时长：先原位照渲染（吸收窗），再等收缩动画收完才摘节点
private const val GraceMillis = 350L
private const val GraceExitMillis = 400L

/** 完成过渡状态：随 fold 实例重建（每次完成都是一次新的吸收窗）。 */
private class FoldTransition {
    var graceOn by mutableStateOf(true)
    var exitDone by mutableStateOf(false)
}

/**
 * 思考/正文/附件分组渲染：
 * 块间 spacedBy Column 的唯一子件——子件把各块直接发射进父 Column，行距语义不变。
 * 块装箱（档案 = design/功能/块装箱/方案.md〔冻结〕；语义现值 = 2026-11-04 DSH 对齐修订）：
 * 流式期恒不折（过程块全直显、key 保块实例跨追加稳定）；完成态全收只留最终正文块
 * （[FoldedBoxCard]，点击弹窗懒列表），完成瞬间的离场块走 grace 缓收（守「消失一律缓收」）。
 *
 * **读位期间延后折（D2）**：调用方在「用户正在读」时传 `foldHold=true`，本件按流式态直显；
 * 读位结束（收起/回尾/回底）后 `foldHold` 转 false，才播完成折盒。折盒范围不变：除最后一条
 * AI 消息的最终正文外全部进盒（DSH turn-process 现状）。
 *
 * **首帧空洞修复（二十一拍）**：
 * - 离场集直接取 `fold.box`（= 完成时进盒的那批块），**组合期即可用**；旧版用「首次组合时记的
 *   可见键集」，流式期 `fold=null` 时 effect 不重启 ⇒ 键集停更 ⇒ 完成拍多数块拿不到 grace。
 * - 盒子用 `MutableTransitionState` 在首次 fold 帧就进入展开动画（历史消息 `boxPreexisting`
 *   直接满高）；旧版由 `LaunchedEffect` 置 `boxShown`，完成首帧 0 高。
 * - 离场块与 inline 按原块序交叉渲染，不再「所有离场块统一排到 inline 前」造成粘性块前后跳。
 *
 * 2026-10-29 自 `MessageBubble.kt` **纯搬运**（该件撞 lineGate 单 .kt 300 行硬门，加末条气泡
 * 高度上报后 316 行）：本文件只含分组渲染这一件事。
 */
@Composable
internal fun MessagePartBlocks(
    renderParts: List<ChatMessagePart>, isUser: Boolean, config: MessageDisplayConfig, messageId: String, streaming: Boolean,
    foldHold: Boolean = false,
) {
    // 分组是纯函数（唯一输入就是 renderParts 本身）⇒ remember 掉「内容没变」的重组（换肤表/显示配置/
    // 主题变化引起的重组）；流式期 parts 变 ⇒ 上方 renderParts 换实例 ⇒ 照常重算（本气泡每 delta 一次）。
    // 读位期间按流式态渲染（foldHold）⇒ 收起/回尾后再折，折盒素材已在场。
    val effectiveStreaming = streaming || foldHold
    val blocks = remember(renderParts) { renderParts.groupMessageParts() }
    val fold = remember(blocks, effectiveStreaming) { blocks.foldBlocks(effectiveStreaming) }
    // 首次组合时盒子是否已在（冷启动/滚动回场）⇒ 满高直渲染零动画；活着期间才长出才播缓入
    val boxPreexisting = remember { fold != null }
    // 离场集 = 本次进盒的全部块（DSH 范围：可折块除最后正文之外全部进盒）。
    // 历史首组合（boxPreexisting）不播离场：那些块从没以直显形态出现过。
    val leavingKeys = remember(fold, boxPreexisting) {
        if (fold != null && !boxPreexisting) fold.box.mapTo(HashSet()) { it.foldKey() } else emptySet()
    }
    val inlineKeys = remember(fold) { fold?.inline?.mapTo(HashSet()) { it.foldKey() } ?: emptySet() }
    val transition = remember(fold) { FoldTransition() }

    LaunchedEffect(fold, leavingKeys) {
        if (fold == null) return@LaunchedEffect
        if (leavingKeys.isEmpty()) {
            transition.exitDone = true
            return@LaunchedEffect
        }
        transition.graceOn = true
        delay(GraceMillis)
        transition.graceOn = false
        delay(GraceExitMillis)
        transition.exitDone = true
    }

    if (fold == null) {
        // 流式期 / 读位延后折 / 无可折内容：全直显。key 保块实例跨追加稳定——
        // 长生成中块序前插时（新链卡落位）用户点开的思考卡不丢展开态（位置匹配会错位重建）。
        blocks.forEach { key(it.foldKey()) { PartBlockItem(it, isUser, config, messageId) } }
        return
    }

    // 首帧即进入展开动画（历史消息 = 直接满高）；离场块仍在场，所以不会出现「首帧只剩保底正文」
    val boxState = remember(boxPreexisting) {
        MutableTransitionState(boxPreexisting).apply { targetState = true }
    }
    var inlineIndex = 0
    var boxInserted = false
    blocks.forEach { block ->
        val blockKey = block.foldKey()
        when {
            blockKey in leavingKeys && !transition.exitDone -> {
                key(blockKey) {
                    AnimatedVisibility(visible = transition.graceOn, exit = shrinkVertically()) {
                        PartBlockItem(block, isUser, config, messageId)
                    }
                }
            }
            blockKey in inlineKeys -> {
                if (!boxInserted && inlineIndex == fold.boxAt) {
                    key("folded_box") {
                        AnimatedVisibility(visibleState = boxState, enter = expandVertically()) {
                            FoldedBoxCard(fold, config)
                        }
                    }
                    boxInserted = true
                }
                key(blockKey) { PartBlockItem(block, isUser, config, messageId) }
                inlineIndex++
            }
        }
    }
    if (!boxInserted) {
        key("folded_box") {
            AnimatedVisibility(visibleState = boxState, enter = expandVertically()) {
                FoldedBoxCard(fold, config)
            }
        }
    }
}
