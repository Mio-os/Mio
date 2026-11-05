package com.mine.minechat.feature.chat.message.parts

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.message.ListAnchor
import com.mine.minechat.feature.chat.message.ListTouchFlag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// 一次尾钉请求：带入队时的触摸世代——排队期间用户按过屏，落地前即可判定作废
private data class PreviewPinTarget(val max: Int, val touchEpoch: Long)

// 内层预览「距尾多近算贴尾」的容差（dp）
private val previewTailBand = 24.dp

// 思考预览尾部钉住：镜像列表层跟随语义——手势期后向帧 = 有意读位 ⇒ 脱离尾钉，滚回尾部（距尾 ≤ 带宽）⇒ 恢复钉；
// 判定/执行分离（判定只投目标，执行拿锁后复查）；detached 归调用方持有、启动时只读；未测量哨兵不钉
@Composable
internal fun ReasoningPreviewTailPin(
    scrollState: ScrollState,
    loading: Boolean,
    isPreview: () -> Boolean,
    listAnchor: ListAnchor?,
    touchFlag: ListTouchFlag,
    detached: MutableState<Boolean>,
) {
    val bandPx = with(LocalDensity.current) { previewTailBand.toPx() }
    // D7：长活 effect 的读态 lambda 必须每帧取最新（按值捕获会冻结首帧）
    val latestIsPreview by rememberUpdatedState(isPreview)
    LaunchedEffect(loading, listAnchor, touchFlag, bandPx) {
        // 启动时读调用方的脱离态——不重置它（见 KDoc「所有权」段）
        var following = !detached.value
        var gestureActive = false
        var dragLifted = false
        var prevValue = scrollState.value
        var prevMax = -1 // 首拍也钉：历史/进程重启后别停在预览顶部
        var touchEpoch = 0L
        var lastFollowEpoch = listAnchor?.followEpoch() ?: 0
        // CONFLATED：只保留最新目标；同一目标重复投递也会重新触发（按下作废后回尾需要）
        val pending = Channel<PreviewPinTarget>(Channel.CONFLATED)

        fun markFollowing(value: Boolean) {
            if (following == value) return
            following = value
            detached.value = !value
        }

        // 手势电平：DragInteraction 只由触摸驱动（程序滚动不发）——敌我天然分明
        launch {
            scrollState.interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is DragInteraction.Start -> {
                        gestureActive = true
                        dragLifted = false
                    }
                    is DragInteraction.Stop, is DragInteraction.Cancel -> dragLifted = true
                }
            }
        }
        // 触摸世代：按下即作废“已排队未落地”的钉底（不必等 touchSlop）；抬起时若仍在跟随，补一次回尾
        launch {
            snapshotFlow { touchFlag.touching }.collect { touching ->
                if (touching) {
                    touchEpoch++
                } else if (following && scrollState.maxValue > scrollState.value) {
                    if (scrollState.maxValue in 1 until Constraints.Infinity) {
                        pending.trySend(PreviewPinTarget(scrollState.maxValue, touchEpoch))
                    }
                }
            }
        }
        // 外层显式回底（FAB/发送/重定位）：内层此前脱离过 ⇒ 恢复跟尾并补一次回尾（外→内唯一通道）
        launch {
            snapshotFlow { listAnchor?.followEpoch() ?: 0 }.collect { epoch ->
                if (epoch == lastFollowEpoch) return@collect
                lastFollowEpoch = epoch
                if (!following) {
                    markFollowing(true) // detached 归调用方，读位 token 由 rememberReadingToken 随之解除
                    if (scrollState.maxValue in 1 until Constraints.Infinity) {
                        pending.trySend(PreviewPinTarget(scrollState.maxValue, touchEpoch))
                    }
                }
            }
        }
        // 判定：只投目标 + 脱离/回归，绝不 suspend 在滚动上
        launch {
            snapshotFlow { scrollState.value to scrollState.maxValue }
                .collect { (value, max) ->
                    if (following && gestureActive && value < prevValue) {
                        markFollowing(false)
                        if (ProbeGate.ON) MineLog.w("ChatScroll", "预览脱离 $prevValue→$value") // TODO(debug) 结案拆
                    }
                    prevValue = value
                    if (dragLifted && !scrollState.isScrollInProgress) {
                        gestureActive = false
                        dragLifted = false
                    }
                    if (!scrollState.isScrollInProgress && !following && max - value <= bandPx) {
                        markFollowing(true)
                        if (ProbeGate.ON) MineLog.w("ChatScroll", "预览回归 value=$value max=$max") // TODO(debug) 结案拆
                    }
                    if (max != prevMax) {
                        prevMax = max
                        if (max in 1 until Constraints.Infinity) pending.trySend(PreviewPinTarget(max, touchEpoch))
                    }
                }
        }
        // 执行：拿锁后复查；用户按过屏/已脱离/已不在预览 → 放弃
        launch {
            for (target in pending) {
                if (target.max <= 0) continue
                val epoch = target.touchEpoch
                try {
                    scrollState.scroll {
                        if (!following || !loading || !latestIsPreview() || epoch != touchEpoch || touchFlag.touching) {
                            if (ProbeGate.ON) MineLog.w("ChatScroll", "尾钉让位 epoch=$epoch/$touchEpoch") // TODO(debug) 结案拆
                            return@scroll
                        }
                        val delta = target.max - scrollState.value
                        if (delta > 0) {
                            scrollBy(delta.toFloat())
                            if (ProbeGate.ON) MineLog.w("ChatScroll", "尾钉跳 →${target.max}") // TODO(debug) 结案拆
                        }
                    }
                } catch (e: CancellationException) {
                    // 用户拖动抢锁：只吞本次；父 effect 真被销毁时继续抛
                    if (!currentCoroutineContext().isActive) throw e
                }
            }
        }
        awaitCancellation()
    }
}
