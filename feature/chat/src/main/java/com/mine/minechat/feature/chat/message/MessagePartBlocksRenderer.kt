package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

/**
 * 思考/正文/附件分组渲染：
 * 块间 spacedBy Column 的唯一子件——子件把各块直接发射进父 Column，行距语义不变。
 * 块装箱（档案 = design/功能/块装箱/方案.md〔冻结〕；语义现值 = 2026-11-04 DSH 对齐修订）：
 * 流式期恒不折（过程块全直显、key 保块实例跨追加稳定）；完成态全收只留最终正文块
 * （[FoldedBoxCard]，点击弹窗懒列表），完成瞬间的离场块走 grace 缓收（守「消失一律缓收」）。
 *
 * 2026-10-29 自 `MessageBubble.kt` **纯搬运**（该件撞 lineGate 单 .kt 300 行硬门，加末条气泡
 * 高度上报后 316 行）：本文件只含分组渲染这一件事。
 */
@Composable
internal fun MessagePartBlocks(
    renderParts: List<ChatMessagePart>, isUser: Boolean, config: MessageDisplayConfig, messageId: String, streaming: Boolean,
) {
    // 分组是纯函数（唯一输入就是 renderParts 本身）⇒ remember 掉「内容没变」的重组（换肤表/显示配置/
    // 主题变化引起的重组）；流式期 parts 变 ⇒ 上方 renderParts 换实例 ⇒ 照常重算（本气泡每 delta 一次）。
    // streaming 翻 false（生成收尾落库）那拍：fold 切完成态（全收只留最终正文）⇒ grace 缓收兜跳变。
    val blocks = remember(renderParts) { renderParts.groupMessageParts() }
    val fold = remember(blocks, streaming) { blocks.foldBlocks(streaming) }

    // —— 缓收状态（无条件组合，fold null↔有切换不重置）——「当前可见块集合」的跟踪含 fold==null 分支
    //（blocks 全可见）：纯链从「无盒」切「出盒」（中断收尾那拍）同样吃到吸入动画。
    // boxPreexisting：首次组合时盒子是否已在（冷启动/滚动回场）⇒ 常驻直渲染零动画（盒=普通容器）；
    // 首次组合没有、活着期间才长出（流式生长/停止出盒）才播缓入——首现条款只管真·首现。
    val boxPreexisting = remember { fold != null }
    var boxShown by remember { mutableStateOf(false) }
    var graceOn by remember { mutableStateOf(true) }
    var leavingBlocks by remember { mutableStateOf<List<MessagePartBlock>>(emptyList()) }
    var lastVisibleKeys by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(fold) {
        if (fold != null) boxShown = true
        val nowKeys = (fold?.inline ?: blocks).map { it.foldKey() }.toSet()
        val leaving = lastVisibleKeys - nowKeys
        lastVisibleKeys = nowKeys
        if (leaving.isNotEmpty()) {
            leavingBlocks = blocks.filter { it.foldKey() in leaving }
            graceOn = true
            try {
                delay(GraceMillis)
                graceOn = false               // 离场块开始收缩动画
                delay(GraceExitMillis)
            } finally {
                // 十九拍：流式期下一个 delta 到达 ⇒ fold 换实例 ⇒ 本
                // 协程在 delay 中被取消 ⇒ 收尾清账从未执行 ⇒ 离场副本（已进盒的块）悬挂直排 =
                // 「盒里一份 + 原位一份」；下一拍 lastVisibleKeys 已更新 → leaving 空 → 无人再清，
                // 直到气泡滚出视口 remember 重置才自愈（用户实证「等一会儿就进去了」）。
                // 修：取消也要结算——打断即快进摘除（流式进盒观感 = 直排块消失 + 盒卡同拍展开，
                // 与顶锚下推语义一致；悬挂双份比截断动画恶劣一万倍）。
                leavingBlocks = emptyList()
            }
        } else {
            // fold 切换但无新离场：清上一拍被打断悬挂的账本（防御纵深）
            leavingBlocks = emptyList()
            graceOn = false
        }
    }

    if (fold == null) {
        // 流式期（2026-11-04 起恒不折）或无可折内容：全直显。key 保块实例跨追加稳定——
        // 长生成中块序前插时（新链卡落位）用户点开的思考卡不丢展开态（位置匹配会错位重建）。
        blocks.forEach { key(it.foldKey()) { PartBlockItem(it, isUser, config, messageId) } }
        return
    }
    leavingBlocks.forEach { block ->
        key(block.foldKey()) {
            AnimatedVisibility(visible = graceOn, exit = shrinkVertically()) {
                PartBlockItem(block, isUser, config, messageId)
            }
        }
    }
    fold.inline.forEachIndexed { index, block ->
        if (index == fold.boxAt) {
            AnimatedVisibility(visible = boxPreexisting || boxShown, enter = expandVertically()) {
                FoldedBoxCard(fold, config)
            }
        }
        key(block.foldKey()) { PartBlockItem(block, isUser, config, messageId) }
    }
    if (fold.boxAt == fold.inline.size) {
        AnimatedVisibility(visible = boxPreexisting || boxShown, enter = expandVertically()) {
            FoldedBoxCard(fold, config)
        }
    }
}
