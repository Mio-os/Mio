package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.MessageSource
import com.mine.minechat.feature.chat.voice.TtsPlaybackController
import com.mine.minechat.feature.chat.voice.TtsPlaybackPhase
import com.mine.minechat.feature.chat.voice.TtsPlaybackState

// 列表末尾锚点（5dp 占位项）：保证「滚到底」有稳定末项落点
internal val scrollBottomAnchorSize = 5.dp
// 等待转圈缓收时长（ui-rules.md §3.9）：转圈瞬消 = 内容收缩单帧 clamp 下沉；缓收把下沉摊平成 ~3px/帧
internal const val GeneratingIndicatorExitMillis = 300

/**
 * 条目 DSL（自 MessageList.kt 拆出守 300 硬门，2026-11-04）：
 * 消息气泡（含显示深度 / 头像涌动 / 流式 chrome 门控 / 末条朗读相位）+
 * 末尾滚动锚点（等待转圈同居、首字符到缓收）。
 */
internal fun LazyListScope.messageItems(
    messages: List<ChatMessage>,
    versions: Map<String, List<String>>,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    awaitingRound: Boolean,
    flowNode: String?,
    config: MessageDisplayConfig,
    skin: DisplaySkinHandle?,
    macroEvaluator: DisplayMacroEvaluator?,
    onRegenerate: (String) -> Unit,
    onSwipeVersion: (String, Int) -> Unit,
    onDelete: (String) -> Unit,
    onEdit: (String, String) -> Unit,
    // 测量期读取（批 5）：避免 floorRelease 动画每帧把整列表拖进重组
    bubbleFloorPx: () -> Float = { 0f },
    bubbleSlackPx: () -> Float = { 0f },
    // 完成折盒被读位延后（只作用于末条：历史消息早已折好，不能因当前在读而重新摊开）
    foldHold: Boolean = false,
    listAnchor: ListAnchor? = null,
    ttsController: TtsPlaybackController? = null,
    ttsState: TtsPlaybackState? = null,
) {
    // 头像涌动：仅命中「正在流式生成的末尾助手消息」（流式回复经 withLive 叠加恒在列表末尾）
    val lastMessageId = messages.lastOrNull()?.id
    itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
        // 事件驱动唤醒（role=User 但 source≠user：定时/目标续跑/子代理回报/后台作业/外部调用）：
        // 渲染触发卡（DSH turn-trigger）——不走气泡 chrome（无操作/统计/朗读行），下方回复照常气泡
        if (message.role == ChatRole.User && message.source != MessageSource.USER) {
            EventTriggerCard(message = message, config = config)
            return@itemsIndexed
        }
        val isLast = message.id == lastMessageId
        // 相位只给末条（null = 不显示听按钮）；非本条的加载/播放中一律视作空闲
        val ttsPhase = if (isLast && !generating && ttsController != null) {
            if (ttsState?.activeMessageId == message.id) ttsState.phase else TtsPlaybackPhase.Idle
        } else {
            null
        }
        MessageBubble(
            message = message,
            versions = versions[message.id],
            onRegenerate = onRegenerate,
            onSwipeVersion = onSwipeVersion,
            onDelete = onDelete,
            onEdit = onEdit,
            config = config,
            skin = skin,
            macroEvaluator = macroEvaluator,
            // 显示深度：从最新往回数，最新 = 0（ST script.js:1806；≠ prompt 语境最新 = 1）
            depth = messages.size - index - 1,
            surging = generating && config.avatarSurge &&
                message.role == ChatRole.Assistant && message.id == lastMessageId,
            // 流式中的末条（不限角色：用户消息短暂成末条的窗口被发送期发射粒度天然避开——占位与
            // generating 同拍落屏）：操作行+统计行换装同构占位（甲案 2026-11-02 高度恒定），生成
            // 结束同帧换回真行——收尾底边零位移，机制见 MessageBubble 行组注释
            streaming = generating && isLast,
            // 读位延后折：只在「末条刚结束、用户还在读」的窗口里生效
            foldHold = if (isLast) foldHold else false,
            // 异步高度落地（图片解码完成等）→ 一次贴底；只给末条接线
            onAsyncHeightLanded = if (isLast) {
                { listAnchor?.heightLanded() }
            } else {
                null
            },
            // 末条气泡：实测高上报（保底器的取样源）+ 高度保底（顶边钉死的物理承载）
            onMeasuredHeight = if (isLast) {
                { px -> listAnchor?.reportBubbleHeight(px) }
            } else {
                null
            },
            heightFloorPx = { if (isLast) bubbleFloorPx() else 0f },
            heightSlackPx = { if (isLast) bubbleSlackPx() else 0f },
            // 朗读相位与开关（text 由气泡侧从 parts 提取——朗读面与复制面同源）
            ttsPhase = ttsPhase,
            onListen = if (ttsPhase != null && ttsController != null) {
                { text -> ttsController.toggle(message.id, text) }
            } else {
                null
            },
        )
    }
    // 列表末尾锚点 + 等待转圈同居一个**常驻** item：
    // 旧形态（转圈独立 item、首字符到瞬删）+ 消息瞬插 = 测端 clamp 下沉与插入 settle 上拽的两步回弹
    // （用户目视「下沉一下再弹回」）。改常驻后：首字符到 → 转圈在本 item 内 shrink 缓收（下沉摊平，
    // 接收期旋转由胶囊描边接管）；生成结束本 item 收回纯锚点态，零结构变化。enter = None：发送瞬间
    // 的出现保持即时形态（与意图③ 回底滚动同拍吸收，不引入新入场节奏）。
    // slack 同住本 item：垫高与转圈共处末尾，结构恒定（不新增 item ⇒ 下标坐标系不变）。
    item(key = "scroll-bottom") {
        Column {
            AnimatedVisibility(
                // 首响等待 || 轮间等待（工具循环：工具跑完 → 下一轮首 delta，含轮间压缩耗时）
                // || #65 流程节点进度（#64 P6：首字到达后 awaitingFirstToken 由内核熄灭——FLOW 期间
                //    转圈行由 flowNode 接管，继续显示当前节点名直至 run 终局）
                visible = awaitingFirstToken || awaitingRound || flowNode != null,
                enter = EnterTransition.None,
                exit = shrinkVertically(tween(GeneratingIndicatorExitMillis)) +
                    fadeOut(tween(GeneratingIndicatorExitMillis)),
            ) {
                GeneratingIndicator(flowNode)
            }
            // 末尾锚点（5dp 占位项）保证「滚到底」有稳定末项落点。
            Spacer(Modifier.height(scrollBottomAnchorSize))
        }
    }
}
