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

// 列表原点锚（5dp 占位项，反转布局 index 0 = 视觉底）：保证「滚到底」有稳定原点落点
internal val scrollBottomAnchorSize = 5.dp
// 等待转圈缓收时长
internal const val GeneratingIndicatorExitMillis = 300

// 消息列表条目 DSL（反转布局：index 0 = 视觉底 = 原点锚 + 等待转圈，消息自新而旧向上排）。
// ⚠ 新消息插入不会自动进视口（key 锚定保旧位）——跟随时的显式回原点在 MessageListScrollEffects。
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
    // 完成折盒读位延后（仅作用末条）
    foldHold: Boolean = false,
    ttsController: TtsPlaybackController? = null,
    ttsState: TtsPlaybackState? = null,
) {
    // 头像涌动：仅命中「正在流式生成的末尾助手消息」（流式回复经 withLive 叠加恒在数据链尾）
    val lastMessageId = messages.lastOrNull()?.id
    // 原点锚 + 等待转圈同居 index 0：首字符到缓收转圈、结构恒定，避免两步回弹
    item(key = "scroll-bottom", contentType = "anchor") {
        Column {
            AnimatedVisibility(
                // 首响等待 / 轮间等待 / 流程节点进度任一为真时显示转圈
                visible = awaitingFirstToken || awaitingRound || flowNode != null,
                enter = EnterTransition.None,
                exit = shrinkVertically(tween(GeneratingIndicatorExitMillis)) +
                    fadeOut(tween(GeneratingIndicatorExitMillis)),
            ) {
                GeneratingIndicator(flowNode)
            }
            Spacer(Modifier.height(scrollBottomAnchorSize))
        }
    }
    // 反转序 = 自新而旧；key 仍是消息 id，key 锚定跨插入/翻页保位；contentType 官方口径——
    // 触发卡/普通消息分型，同型项复用组合槽（快速滚动 inflation 减半）
    itemsIndexed(
        messages.asReversed(),
        key = { _, message -> message.id },
        contentType = { _, message ->
            if (message.role == ChatRole.User && message.source != MessageSource.USER) "trigger" else "message"
        },
    ) { reversedIndex, message ->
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
            // 显示深度：从最新往回数，最新 = 0（ST script.js:1806；反转下标恰 = 显示深度）
            depth = reversedIndex,
            surging = generating && config.avatarSurge &&
                message.role == ChatRole.Assistant && message.id == lastMessageId,
            // 流式中的末条：操作行+统计行换装同构占位保持高度恒定，生成结束同帧换回真行
            streaming = generating && isLast,
            // 读位延后折：只在「末条刚结束、用户还在读」的窗口里生效
            foldHold = if (isLast) foldHold else false,
            // 朗读相位与开关（text 由气泡侧从 parts 提取——朗读面与复制面同源）
            ttsPhase = ttsPhase,
            onListen = if (ttsPhase != null && ttsController != null) {
                { text -> ttsController.toggle(message.id, text) }
            } else {
                null
            },
        )
    }
}
