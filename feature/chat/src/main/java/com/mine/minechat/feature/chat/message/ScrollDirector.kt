package com.mine.minechat.feature.chat.message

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

    /** 键盘高度增量补偿：仅跟随中生效；脱离阅读直接丢弃（读历史时键盘伸缩不该动列表）。 */
    data class ImeDelta(val px: Float) : ScrollCommand

    /**
     * 翻面落位（用户点按产生 → **显式**指令，不受 following 闸）：内容沿屏幕**下移**
     * [contentShiftPx] 像素（= 向列表前部滚），使被翻的块顶回到列表可见顶边。
     * 由 [ListAnchor] 依「块顶屏幕位置在翻面中守恒」算出，一次到位；`≤ 容差` 时上游不下发。
     * 用户随后起手拖动 → 取消观察哨照常掐掉在飞指令（同其余指令）。
     */
    data class ShiftContent(val contentShiftPx: Float) : ScrollCommand
}

/**
 * 滚动总指挥——全列表**唯一**滚动写者（单写者架构，2026-09-21 换芯）。
 *
 * 病根回顾：旧架构五个部件（跟随状态机 / 结构性落底 effect / FAB / IME 补偿 / 各自守卫）
 * 直接写同一个 LazyListState，且钉底走 requestScrollToItem 异步 API（发了不管、下一布局 pass
 * 才落地、无法召回）——「发出时守卫成立、落地时手势已开始」的幽灵传送窗口靠两两停火条约
 * 永远补不完（历次弹回/闪跳事故的共同根源）。
 *
 * 本类以三条物理保证取代条约：
 * 1. **串行执行**：一切指令进单 Channel、单协程逐条消费——两条滚动指令不可能同时在飞；
 * 2. **同步可取消**：废除 requestScrollToItem，改用挂起式 scrollToItem/scroll 跑在可取消子 Job 里；
 *    取消观察哨（触摸落屏 / 滚动开始，含拖动与惯性）一触发即 cancel 在飞指令——挂在互斥锁上的
 *    滚动不会落地，「迟到钉底」从时间窗上绝育；
 * 3. **手势至上由框架兜底**：程序滚动走 Default 优先级互斥，用户拖动天然抢占取消。
 *
 * 闸门口径：隐式指令（Pin/Settle/ImeDelta）执行前查 following + touching + isScrollInProgress，
 * 任一命中直接丢弃（不是推迟——迟到的钉底就是事故本身）；显式指令（JumpToBottom/ShiftContent）第 1 轮无条件
 * （对齐旧 FAB 语义），第 2 轮起手势让位；Position 仅会话定位用（新列表/冷启动，无手势可争）。
 * Pin 另有 [send] 侧**电平去重**（至多一枚在排队+执行中，第二保险）——⚠ 重点教训（2026-09-21 活锁 ANR）：
 * UNLIMITED 队列 + 串行 launch+join 会把上游任何自激点火放大成不落地的风暴，执行端与触发端
 * 都必须钳制（现 Pin 执行已化合流异步请求、触发已改「三源全外因 + 无进展锁定」，结构上无自激环）。
 */
internal class ScrollDirector(
    private val listState: LazyListState,
    private val followState: FollowState,
    private val touchFlag: ListTouchFlag,
) {
    private val commands = Channel<ScrollCommand>(Channel.UNLIMITED)

    // Pin 电平去重标志（主线程单线程读写：send 来自组合/观察器回调，run 循环同在主线程，无需原子类）
    private var pinQueued = false

    /** 发送意图（非挂起、永不阻塞调用方）。Pin 走去重：至多一枚在「排队 + 执行」中。 */
    fun send(command: ScrollCommand) {
        // ⚠ 重点教训（2026-09-21 活锁 ANR）：Pin 允许冗余排队 = 活锁放大器。去重后丢醒不漏醒——
        // 下一枚外因增量（chunk 到达 / 渲染提交 / 底边越线）必重新点火，与本枚是否落地无关。
        if (command is ScrollCommand.Pin) {
            if (pinQueued) return
            pinQueued = true
        }
        commands.trySend(command)
    }

    /** 显式回底（FAB 点击 / 发送瞬间）。 */
    fun jumpToBottom() = send(ScrollCommand.JumpToBottom)

    /** 主循环：由 [rememberScrollDirector] 挂在 LaunchedEffect 上，与列表同生命周期。 */
    suspend fun run() = coroutineScope {
        var executing: Job? = null
        // 取消观察哨：手指落屏 / 滚动开始（拖动或惯性）→ 掐掉在飞指令。
        // 覆盖「闸检查通过后、互斥锁获取前」用户起手的竞态——挂起中的 mutate 被 cancel 即永不落地。
        launch {
            snapshotFlow { touchFlag.touching || listState.isScrollInProgress }
                .filter { it }
                .collect { executing?.cancel() }
        }
        for (command in commands) {
            val job = launch { execute(command) }
            executing = job
            job.join()
            executing = null
            // Pin 执行完毕（含被闸丢弃/被观察哨取消）才放行下一枚——去重窗口覆盖排队+执行全程
            if (command is ScrollCommand.Pin) pinQueued = false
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
                // 合流异步钉底（⚠ 2026-09-21 两轮事故教训，行为铁律见 FollowStateObserver KDoc）：
                // requestScrollToItem 无互斥锁、无强制重测量——请求被 chunk 增长的同一次测量 pass
                // 原子消费，底边零下垂零闪烁；多请求单槽位天然合流；执行即返回 = 无在飞状态，
                // 手指落屏瞬间无物可撞 = 手势零阻拦。越界 index 由测量端 clamp 到绝对底
                // （六版 requestScrollToItem(lastIndex+5) 同款语义）。
                // 注意 blocked() 闸必不可少：requestScrollToItem 在 isScrollInProgress 时会
                // 主动取消在飞手势滚动（foundation 源码 :421-423），闸挡住即不伤手势。
                // 同步 scrollToEnd 仅 Settle/JumpToBottom/Position 用（一次性收敛，非逐字路径）。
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
                if (!followState.following || listState.isScrollInProgress) return
                listState.scroll { scrollBy(command.px) }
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

    /**
     * 收敛式落底：一次性 snap 落在「未测项按平均高度估算的 maxScrollOffset」上，高消息（>1 屏）/
     * 富内容必然停在中途；故只要 canScrollForward 重新为 true 就再钉一次，直到连续
     * [settledStableFrames] 帧为 false（真到底）才收手，轮次上限兜底。
     * explicit（FAB/发送）第 1 轮无条件照钉；隐式第 2 轮起检测到手势立即让位（取消观察哨另兜第 1 轮）。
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
