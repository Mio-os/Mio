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
 * 滚动指令集（意图，不含执行）。全列表只此五种，一律经 [ScrollDirector.send] 排队。
 */
internal sealed interface ScrollCommand {
    /**
     * 会话进入/切换定位：恢复记忆位置或收敛落底（冷启动语义）。
     * [saved] 由发送方校验（非 [SavedScroll.Bottom] 哨兵且 index < messages.size）——
     * 执行时 layoutInfo 可能还是旧列表的（布局未跟上重组），校验只能在数据新鲜的发送侧做。
     */
    data class Position(val saved: SavedScroll?) : ScrollCommand

    /** 结构变化落底（messages.size 变）：隐式指令，过 following + 手势双闸，任一不过直接丢弃。 */
    data object Settle : ScrollCommand

    /**
     * 生成中逐字钉底：观察器按**外因**点火（① chunk 到达 ② 渲染提交脉冲 ③ 底边越过锚线正向补钉，
     * 见 [FollowStateObserver] KDoc），过闸同 Settle。
     * 执行 = **合流异步 requestScrollToItem**（与增长同一次测量原子落地：零下垂零闪烁、
     * 无在飞状态手势零阻拦）；[ScrollDirector.send] 对其电平去重（第二保险）。
     * ⚠ 重点教训（2026-09-21 两轮事故）：同步强制重测 Pin × per-layout 点火 = 活锁 ANR；
     * 反应式同步 Pin × 死区带 = 先下垂后拽回 = 闪烁。触发可多源但只认外因，执行只认合流异步。
     */
    data object Pin : ScrollCommand

    /** 显式回底（FAB 点击 / 发送瞬间）：立即恢复跟随 + 收敛落底，第 1 轮无条件（用户亲自要的）。 */
    data object JumpToBottom : ScrollCommand

    /** 运动窗相对补偿专线（键盘高度增量）：仅跟随中生效；脱离阅读直接丢弃。 */
    data class ImeDelta(val px: Float) : ScrollCommand

    /** 关窗动期流式增长相对补偿（键盘七轮）：长了多少即时多滚多少。 */
    data class ImeGrowth(val px: Float) : ScrollCommand

    /** 键盘运动窗残差平滑修剪（键盘四轮）：静止后触发、50ms 摊开；每窗至多一发（钳位后残差≈0）。 */
    data class Trim(val px: Float) : ScrollCommand

    /** 翻面落位（显式，不受 following 闸）：内容下移 [contentShiftPx] 使被翻块顶回可见顶边，一次到位。 */
    data class ShiftContent(val contentShiftPx: Float) : ScrollCommand
}

/**
 * 滚动总指挥——全列表**唯一**滚动写者（单写者架构，2026-09-21 换芯）。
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
 * 闸门口径：隐式指令（Pin/Settle）执行前查 following + touching + isScrollInProgress，任一命中即丢；
 * 显式（Jump/Shift）第 1 轮无条件、第 2 轮起让位手势；Position 仅会话定位。
 * ⚠ **ImeDelta 例外**：只按 following 丢弃、块内再验、余量分帧排水、下扎钳锚线（键盘九轮，见分支注）。
 * Pin 另有 [send] 侧**电平去重**——⚠ 重点教训（2026-09-21 活锁 ANR）：UNLIMITED 队列 + 串行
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
        // ⚠ 重点教训（2026-09-21 活锁 ANR）：Pin 冗余排队 = 活锁放大器；去重后丢醒不漏醒——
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
                if (saved != null) {
                    listState.scrollToItem(saved.index, saved.offset)
                } else {
                    settle(explicit = false)
                }
                // 落位校准：钉死在底 = 跟随；恢复到中段 = 脱离（后续结构指令不许动列表）
                followState.following = !listState.canScrollForward
            }

            ScrollCommand.Settle -> {
                if (blocked()) return
                settle(explicit = false)
            }

            ScrollCommand.Pin -> {
                if (blocked()) return
                // 合流异步钉底（⚠ 2026-09-21 事故教训，铁律见 FollowStateObserver KDoc）：请求被
                // chunk 增长的同一次测量 pass 原子消费，执行即返回 = 手势零阻拦；blocked() 闸挡
                // isScrollInProgress 时取消在飞手势（foundation :421-423）。同步式仅 Settle/Jump/Position。
                val count = listState.layoutInfo.totalItemsCount
                if (count > 0) {
                    listState.requestScrollToItem(count + 4)
                    // TODO(debug) 取证（结案后删）：记 Pin 下发时刻 —— 与逐帧几何对齐即知
                    // 「补偿是当拍原子落地还是晚一帧」
                    com.mine.minechat.feature.chat.message.FrameGeometryProbe.notePin()
                }
            }

            ScrollCommand.JumpToBottom -> {
                followState.following = true
                settle(explicit = true)
            }

            is ScrollCommand.ImeDelta -> {
                // 只按 following 丢弃（口径见类 KDoc）：块内再验防排队期间用户翻走
                if (!followState.following) {
                    // TODO(debug) 键盘窗取证（结案后删）：真丢弃（脱离阅读）
                    com.mine.minechat.feature.chat.message.FrameGeometryImeProbe.noteImeDrop()
                    return
                }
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
                // TODO(debug) 键盘窗取证（结案后删）：记 ImeDelta 挂起滚动执行完时刻（frame 行 imeD后=Nms）
                com.mine.minechat.feature.chat.message.FrameGeometryImeProbe.noteImeDeltaExec()
            }

            is ScrollCommand.ImeGrowth -> {
                // 关窗动期流式增长相对补偿（键盘七轮）：max 已随增长长出，正向有空间不钳，无需排水
                if (!followState.following) return
                listState.scrollBy(command.px)
            }

            is ScrollCommand.Trim -> {
                // 平滑修剪：blocked 照旧（迟到的修剪同「迟到的钉底」事故类）；~50px/50ms ≈ 12px/帧 < 20px/帧
                if (blocked()) return
                listState.animateScrollBy(command.px, tween(durationMillis = 50))
            }

            is ScrollCommand.ShiftContent -> {
                // 显式指令（用户刚双击完）：不受 following 闸——翻面发生在读历史中途，
                // 若按隐式口径丢弃，症状（块顶留在屏外、人被甩到更下面的内容）原样保留。
                // 负号 = 内容下移：scrollBy 正值向列表前部推进（内容上移），此处要反向。
                listState.scroll { scrollBy(-command.contentShiftPx) }
                // 落位校准：**直接判脱离**，不用 canScrollForward（那是上一趟测量的结果，
                // 此刻必陈旧——settle() 也要等两帧才敢读）。可证明：原语只在「块顶在可见顶边之上」
                // 下发，此时列表已上滚过 dy，target = 当前偏移 − dy ∈ [0, max] 必被完整消费
                // （内容短于视口时 max=0、块顶不可能在可见顶边之上 ⇒ 本分支不可达），
                // 故落位后必在列表中部 ⇒ 跟随为假。不校准则流式下一枚 Pin 会把用户从翻面处拽回底。
                followState.following = false
            }
        }
    }

    /** 隐式指令统一闸：脱离跟随 / 手指在屏 / 滚动进行中（拖动或惯性）→ 一律丢弃。 */
    private fun blocked(): Boolean =
        !followState.following || touchFlag.touching || listState.isScrollInProgress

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
        // TODO(debug) 时序取证（结案后删）：落底开跑/收手 + 轮数——判「settle 是否盖住整个动画期」
        // （常数：每轮等 2 帧，滚动 120Hz ⇒ 15 轮 ≈ 250ms；思考动画 ≈300ms ⇒ 可能绰绰有余地追全程）
        com.mine.minechat.feature.chat.message.parts.ThinkingTimeline.settleStart(explicit)
        var stable = 0
        var round = 0
        while (stable < settledStableFrames && round < settledMaxRounds) {
            round++
            scrollToEnd()
            // 每轮等 2 帧：第 1 帧让滚动被布局消费，第 2 帧读布局后的 canScrollForward
            withFrameNanos {}
            withFrameNanos {}
            if ((round > 1 || !explicit) && listState.isScrollInProgress) {
                com.mine.minechat.feature.chat.message.parts.ThinkingTimeline.settleEnd(round, explicit)
                return
            }
            if (listState.canScrollForward) stable = 0 else stable++
        }
        com.mine.minechat.feature.chat.message.parts.ThinkingTimeline.settleEnd(round, explicit)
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
