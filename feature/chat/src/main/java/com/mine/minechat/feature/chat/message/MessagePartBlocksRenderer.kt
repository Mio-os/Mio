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

// 完成过渡状态：随 fold 实例重建
private class FoldTransition {
    var graceOn by mutableStateOf(true)
    var exitDone by mutableStateOf(false)
}

// 思考/正文/附件分组渲染：流式期恒不折、全直显（key 保块实例跨追加稳定）；
// 完成态收进 FoldedBoxCard（点击弹窗懒列表），离场块走 grace 缓收；读位期间 foldHold=true 按流式态直显
@Composable
internal fun MessagePartBlocks(
    renderParts: List<ChatMessagePart>, isUser: Boolean, config: MessageDisplayConfig, messageId: String, streaming: Boolean,
    foldHold: Boolean = false,
) {
    // 分组是纯函数 ⇒ remember 掉内容没变的重组；流式期 parts 变照常重算
    // 读位期间按流式态渲染（foldHold）⇒ 收起/回尾后再折
    val effectiveStreaming = streaming || foldHold
    val blocks = remember(renderParts) { renderParts.groupMessageParts() }
    val fold = remember(blocks, effectiveStreaming) { blocks.foldBlocks(effectiveStreaming) }
    // 首次组合时盒子是否已在（冷启动/滚动回场）⇒ 满高直渲染零动画；活着期间才长出才播缓入
    val boxPreexisting = remember { fold != null }
    // 离场集 = 本次进盒的全部块；历史首组合（boxPreexisting）不播离场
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
        // 流式期 / 读位延后折 / 无可折内容：全直显。key 保块实例跨追加稳定（前插不丢展开态）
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
