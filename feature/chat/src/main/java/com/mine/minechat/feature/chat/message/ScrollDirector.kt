package com.mine.minechat.feature.chat.message

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

// 收敛式钉底参数：每轮等 2 帧，15 轮上限 ≈ 0.5s@60fps——
// 覆盖冷启动「估算→实测」细化与常规异步内容（图片）到达；判稳 = canScrollForward 连续 3 帧为 false。
private const val settledMaxRounds = 15
private const val settledStableFrames = 3

// 绝对底落点偏移：scrollToItem(末项, 超大 offset) 被 coerce 到 maxScrollOffset =
// 「最后一项底边 + 底部 contentPadding 对齐视口底」，等价旧 requestScrollToItem 越界 clamp。
private const val endClampOffset = 1_000_000

/**
 * 滚动总指挥——全列表**唯一**滚动写者。
 *
 * 病根回顾：旧架构五部件直写同一 LazyListState + 发了不管的 requestScrollToItem——幽灵传送
 * 窗口靠停火条约补不完（历次事故共同根源）。
 *
 * 本类以三条物理保证取代条约：
 * 1. **串行执行**：一切指令进单 Channel、单协程逐条消费——两条滚动指令不可能同时在飞；
 * 2. **同步可取消**：挂起式 scrollToItem/scroll 跑在可取消子 Job 里，取消哨一触发即掐——
 *    挂在互斥锁上的滚动不落地，「迟到钉底」从时间窗上绝育；
 * 3. **手势至上由框架兜底**：程序滚动走 Default 优先级互斥，用户拖动天然抢占取消。
 *
 * 闸门口径：隐式指令（Pin/Settle/Trim）执行前查 following + touching + isScrollInProgress + isReading，
 * 任一命中即丢；显式（Jump）第 1 轮无条件、第 2 轮起让位手势；Position 仅会话定位；
 * ReadingStart/End 只读写位电平、零滚动动作（显式用户意图，不受闸）；Position/Jump 清空读位电平。
 * ⚠ **ImeDelta 例外**：只按 following 丢弃、块内再验、余量分帧排水、下扎钳锚线（键盘九轮，见分支注）。
 * Pin 另有 [send] 侧**电平去重**——⚠ 重点教训：UNLIMITED 队列 + 串行
 * launch+join 会把自激点火放大成不落地的风暴（现结构上已无自激环）。
 * ⚠ **取消观察哨修正**：哨条件排除自家程序滚动（programScrolling），否则自己的 scrollBy 点亮
 * 该哨误杀下一枚在飞指令（geoIME 帧证）。
 */
internal class ScrollDirector(
    private val listState: LazyListState,
    private val followState: FollowState,
    private val touchFlag: ListTouchFlag,
) {
    private val commands = Channel<ScrollCommand>(Channel.UNLIMITED)

    // Pin/Trim 电平去重标志 + 在飞命令协程/Trim 电平 + 自家程序滚动标志（主线程单线程读写，无需原子类）
    private var pinQueued = false
    private var trimQueued = false
    private var executingJob: Job? = null
    private var trimming = false
    private var programScrolling = false

    /** 发送意图（非挂起、永不阻塞调用方）。Pin / Trim 走电平去重：至多一枚在「排队 + 执行」中。 */
    fun send(command: ScrollCommand) {
        if (ProbeGate.ON) MineLog.w("ChatScroll", "指令 ${command::class.simpleName}") // TODO(debug) ChatScroll 取证，结案拆
        // ⚠ 重点教训：Pin 冗余排队 = 活锁放大器；去重后丢醒不漏醒——
        // 下一枚外因增量必重新点火，与本枚是否落地无关。
        if (command is ScrollCommand.Pin) {
            if (pinQueued) return
            pinQueued = true
        }
        if (command is ScrollCommand.Trim) {
            if (trimQueued) return
            trimQueued = true
        }
        // 键盘七轮：增量到达 = 在飞 Trim 残差过期，掐掉让路（动画占队列 50ms → 排队增量一帧爆发冲撞）
        if (command is ScrollCommand.ImeDelta && trimming) executingJob?.cancel()
        commands.trySend(command)
    }

    /** 显式回底（FAB 点击 / 发送瞬间）。 */
    fun jumpToBottom() = send(ScrollCommand.JumpToBottom)

    /** 主循环：由 [rememberScrollDirector] 挂在 LaunchedEffect 上，与列表同生命周期。 */
    suspend fun run() = coroutineScope {
        // 取消观察哨：手指落屏 / **用户侧**滚动开始 → 掐掉在飞指令。⚠ isScrollInProgress 排除自家
        // 程序滚动（programScrolling），否则自己的 scrollBy 点亮此哨误杀下一枚（geoIME 帧证）。
        launch {
            snapshotFlow { touchFlag.touching || (listState.isScrollInProgress && !programScrolling) }
                .filter { it }
                .collect { executingJob?.cancel() }
        }
        for (command in commands) {
            val job = launch {
                programScrolling = true
                try {
                    execute(command)
                } finally {
                    programScrolling = false
                }
            }
            executingJob = job
            trimming = command is ScrollCommand.Trim
            job.join()
            executingJob = null
            trimming = false
            // Pin/Trim 执行完毕（含被取消）才放行下一枚——去重窗口覆盖排队+执行全程
            if (command is ScrollCommand.Pin) pinQueued = false
            if (command is ScrollCommand.Trim) trimQueued = false
            followState.imeScrolling = false // IME 敌我复位：命令收尾必经（含取消路径）
        }
    }

    private suspend fun execute(command: ScrollCommand) {
        when (command) {
            is ScrollCommand.Position -> {
                val saved = command.saved
                followState.clearReading() // 换会话/重定位 = 上一处的读位令牌作废
                followState.bumpFollowEpoch()
                if (saved != null) {
                    listState.scrollToItem(saved.index, saved.offset)
                } else {
                    settle(explicit = false)
                }
                // 落位校准：钉死在底 = 跟随；恢复到中段 = 脱离（后续结构指令不许动列表）
                followState.following = !listState.canScrollForward
                // 批 5：定位真正落地后才开记录闸（旧版发送侧入队即置，可能用旧位置覆盖记忆）
                followState.markPositioned()
            }

            ScrollCommand.Settle -> {
                if (blocked()) {
                    probeDrop("Settle")
                    return
                }
                settle(explicit = false)
            }

            is ScrollCommand.ReadingStart -> {
                followState.addReading(command.token)
                if (ProbeGate.ON) MineLog.w("ChatScroll", "读位起 数=${followState.readingTokens.size}") // TODO(debug) ChatScroll 取证，结案拆
            }

            is ScrollCommand.ReadingEnd -> {
                followState.removeReading(command.token)
                if (ProbeGate.ON) MineLog.w("ChatScroll", "读位止 数=${followState.readingTokens.size}") // TODO(debug) ChatScroll 取证，结案拆
                // 读位毕**不补落底**（2026-11-05 拍板 B）：补 = 把读位期间欠的整段高度一次还清 = 整页瞬跳。
                // 恢复只靠「用户下拉回到底」或「仍在跟随区时下一次增长」（观察器回归判定/点火①②）。
            }

            ScrollCommand.Pin -> {
                if (blocked()) {
                    probeDrop("Pin")
                    return
                }
                if (ProbeGate.ON) MineLog.w("ChatScroll", "Pin落") // TODO(debug) ChatScroll 取证，结案拆
                // 合流异步钉底：请求被
                // chunk 增长的同一次测量 pass 原子消费，执行即返回 = 手势零阻拦；blocked() 闸挡
                // isScrollInProgress 时取消在飞手势（foundation :421-423）。同步式仅 Settle/Jump/Position。
                val count = listState.layoutInfo.totalItemsCount
                if (count > 0) {
                    listState.requestScrollToItem(count + 4)
                }
            }

            ScrollCommand.JumpToBottom -> {
                if (ProbeGate.ON) MineLog.w("ChatScroll", "回底执行") // TODO(debug) ChatScroll 取证，结案拆
                followState.clearReading() // 显式回底 = 用户不要在展开处读了，读位令牌统一作废
                followState.bumpFollowEpoch() // 通知内层预览也恢复跟尾（外→内唯一通道）
                followState.following = true
                settle(explicit = true)
            }

            is ScrollCommand.ImeDelta -> {
                // 只按 following 丢弃（口径见类 KDoc）：块内再验防排队期间用户翻走
                if (!followState.following) return
                // 键盘九轮（根除，geoIME8 帧证）：补偿按原始 inset 即时落、布局锚线（contentPadding
                // 收缩）迟 1~3 帧——下扎方向正文 = 锚线 + 补偿，实测比键盘多扎 356px 伸进输入栏
                // 底下、收口 Trim 拽回 = 冲撞+回弹（换向/起步/尾段三触发面同源）。钳位后正文与
                // 锚线锁步（落后键盘 1~2 帧，与开窗方向对称）；上向（开窗追锚）不钳。余量分帧排水。
                followState.imeScrolling = true // 观察器 idle 敌我识别（键盘五轮：自家滚动不饿 ①）
                var remaining = command.px
                var guard = 0
                while (abs(remaining) > 0.5f && guard < 3 && followState.following) {
                    if (remaining < 0) remaining = clampToAnchor(remaining)
                    if (abs(remaining) <= 0.5f) break
                    val consumed = listState.scrollBy(remaining)
                    remaining -= consumed
                    if (abs(remaining) > 0.5f) withFrameNanos { }
                    guard++
                }
            }

            is ScrollCommand.ImeGrowth -> {
                // 关窗动期流式增长相对补偿（键盘七轮）：max 已随增长长出，正向有空间不钳，无需排水
                if (!followState.following) return
                listState.scrollBy(command.px)
            }

            is ScrollCommand.BottomInsetDelta -> {
                if (blocked()) {
                    probeDrop("BottomInset")
                    return
                }
                listState.scrollBy(command.px)
            }

            is ScrollCommand.Trim -> {
                // 平滑修剪：blocked 照旧（迟到的修剪同「迟到的钉底」事故类）；~50px/50ms ≈ 12px/帧 < 20px/帧
                if (blocked()) {
                    probeDrop("Trim")
                    return
                }
                listState.animateScrollBy(command.px, tween(durationMillis = 50))
            }

            // ShiftContent（翻面落位）已随二十拍退役：代码块翻面删除（长按复制取代）后唯一发送者
            // 消失，指令与分支一并拆除——方向语义纯一线（全顶锚 + 显式落底）。
        }
    }

    /** 隐式指令统一闸：脱离跟随 / 手指在屏 / 滚动进行中 / 正在读 → 一律丢弃。 */
    private fun blocked(): Boolean =
        !followState.following || touchFlag.touching || listState.isScrollInProgress || followState.isReading

    /** TODO(debug) ChatScroll 取证（随全局 [ProbeGate]，结案拆）：隐式指令被闸丢弃时打点三项闸值。 */
    private fun probeDrop(name: String) {
        if (!ProbeGate.ON) return
        MineLog.w(
            "ChatScroll",
            "${name}丢弃 跟随=${followState.following} 摸=${touchFlag.touching} 滚=${listState.isScrollInProgress}",
        )
    }

    /** 键盘九轮：下扎增量的锚线钳——同帧 layoutInfo 里正文底边到锚线（viewportEnd−afterPadding）的
     *  上方余量 = 本帧可下扎极限；余量尽则零（锚线/后续帧自走，不预付——D+X 叠加的 X 全断）。 */
    private fun clampToAnchor(px: Float): Float {
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return px
        val headroom =
            (info.viewportEndOffset - info.afterContentPadding - last.offset - last.size).toFloat()
        return if (headroom >= 0f) max(px, -headroom) else 0f
    }

    /**
     * 收敛式落底：snap 落在估算 max 上，canScrollForward 为 true 就再钉，连续 [settledStableFrames]
     * 帧到底才收手。explicit 第 1 轮无条件；隐式第 2 轮起让位手势。
     */
    private suspend fun settle(explicit: Boolean) {
        var stable = 0
        var round = 0
        while (stable < settledStableFrames && round < settledMaxRounds) {
            round++
            scrollToEnd()
            // 每轮等 2 帧：第 1 帧让滚动被布局消费，第 2 帧读布局后的 canScrollForward
            withFrameNanos {}
            withFrameNanos {}
            if ((round > 1 || !explicit) && listState.isScrollInProgress) return
            if (listState.canScrollForward) stable = 0 else stable++
        }
    }

    /** 绝对底：末项 + 超大 offset 被 coerce 到 maxScrollOffset（含底部 contentPadding），无过滚副作用。 */
    private suspend fun scrollToEnd() {
        val count = listState.layoutInfo.totalItemsCount
        if (count <= 0) return
        listState.scrollToItem(count - 1, endClampOffset)
    }
}

/** 装配：Director 实例随 listState 记忆，主循环挂 LaunchedEffect（重组不重启、列表销毁即停）。 */
@Composable
internal fun rememberScrollDirector(
    listState: LazyListState,
    followState: FollowState,
    touchFlag: ListTouchFlag,
): ScrollDirector {
    val director = remember(listState) { ScrollDirector(listState, followState, touchFlag) }
    LaunchedEffect(director) { director.run() }
    return director
}
