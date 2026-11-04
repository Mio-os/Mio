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
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.feature.chat.message.ListAnchor
import com.mine.minechat.feature.chat.message.ListTouchFlag
import com.mine.minechat.feature.chat.message.followBand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 一次尾钉请求：带上**入队时**的触摸世代——排队期间用户按过屏，落地前即可判定作废。 */
private data class PreviewPinTarget(val max: Int, val touchEpoch: Long)

/**
 * 思考预览尾部钉住（自 ReasoningStep.kt 拆出守 300 硬门）。
 *
 * **尾钉跟随闸（2026-11-04「手往上划被拽回」案）**：镜像列表层 [FollowStateObserver] 的跟随语义——
 * 用户手势期任一「后向」帧（value 下降）= 有意读位 ⇒ **脱离尾钉**（增长期间不再钉、随便读）；
 * 滚回尾部（静止 + 距尾 ≤ [followBand]）⇒ **恢复钉**。
 *
 * **判定/执行分离（二十一拍）**：旧版在 `snapshotFlow.collect` 里直接 `scrollTo(max)`——用户拖动时
 * 它挂在 `MutatorMutex` 上等锁，收集器随之停摆；抬手后排队的那一枚照样落地 = 「抬手被拽」。现在：
 * - 判定协程只投 `pending` 目标，永不 suspend 在滚动上；
 * - 执行协程在 `scroll { }` 块**拿到锁之后**再复查 following / 预览态 / 触摸世代 / 手指在屏，
 *   期间用户按过屏（`touchEpoch` 变了）直接放弃 ⇒ 迟到的钉底不落地；
 * - [ListTouchFlag] 由预览内容区 `trackListTouch` 驱动，按下即冻结（不等 touchSlop）；
 * - 取消（用户拖动抢锁 = `MutationInterruptedException`，是 `CancellationException`）只吞掉本次滚动，
 *   不再让整只 effect 静默死亡（旧版无 catch ⇒ 尾钉与上报一起停摆且不重启）。
 *
 * **脱离态的所有权（同拍二次修正）**：`detached` 由调用方 `remember` 持有，本 effect **启动时只读**、
 * 收尾**绝不抹平**。旧版把 following 放在 effect 局部 + finally 报 `true`，而「这一步思考结束」=
 * `loading` 翻转 = 本 effect 重启 = 恰好把让位标志冲掉 ⇒ 「读到一半被自动收走」原样复发。
 * 读位 token 也不再由本件申请：调用方用
 * [com.mine.minechat.feature.chat.message.rememberReadingToken]（`active = 展开 \|\| detached`）成对持有。
 *
 * **外层联动**：预览内层 `verticalScroll` 把整口手势吃掉 ⇒ 外层零位移 ⇒ 外层后向帧脱离判定不触发
 * （外层改由 touchFlag 兜，见 [FollowStateObserver]）。外层显式回底/重定位经
 * [ListAnchor.followEpoch] 递增 ⇒ 本件据此恢复跟尾（外→内唯一通道）。
 *
 * 尾钉本体语义不变：监听 [ScrollState.maxValue]（测量落地后才刷新的值，增长多少钉多少）；
 * 不能改回 content 键效应旧写法（读旧值一拍）/「等一帧再滚」等待型写法（持续推流下逐 delta
 * 重启、永不落地）——两案历史见提交 4f6d1ddd。**未测量哨兵不钉**：ScrollState 初值/未挂接
 * 时 maxValue = `Int.MAX_VALUE`（实测起始一拍），`max in 1 until [Constraints.Infinity]` 挡掉
 * 起始瞬跳 21 亿像素的毛刺。
 */
@Composable
internal fun ReasoningPreviewTailPin(
    scrollState: ScrollState,
    loading: Boolean,
    isPreview: () -> Boolean,
    listAnchor: ListAnchor?,
    touchFlag: ListTouchFlag,
    detached: MutableState<Boolean>,
) {
    val bandPx = with(LocalDensity.current) { followBand.toPx() }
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
                    // 用户拖动抢锁（MutationInterruptedException）：只吞本次；
                    // 父 effect 真被销毁时继续抛，保证生命周期正常
                    if (!currentCoroutineContext().isActive) throw e
                }
            }
        }
        awaitCancellation()
    }
}
