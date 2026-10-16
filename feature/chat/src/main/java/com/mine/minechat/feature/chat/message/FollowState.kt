package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

// 跟随回归带宽：底边回到锚线该范围内且停稳 → 恢复跟随；兼作回底 FAB「离底」判定阈值。
internal val followBand = 5.dp

// 补钉无进展粒度：本次缺口与「上次补钉时的缺口」相差不足 1px 视为无进展——同一未改善的缺口
// 只点火一次，缺口归位（≤ 带宽）即解锁。结构性护栏：防「点位差不可收敛」（钉了也不动）时的
// per-layout 恒真点火（历史 ANR 的触发侧形态）。
private const val pinGapProgressPx = 1f

/**
 * 列表触摸标志：任一指针在列表上按下 → touching=true，全部抬起 → false。
 * 供 [ScrollDirector] 的手势闸与取消观察哨消费（按住不动 = 钉底冻结的直觉语义，
 * 顺带保证横滑版本切换期间纵向列表不被程序滚动挪动）。
 */
@Stable
internal class ListTouchFlag {
    var touching: Boolean by mutableStateOf(false)
        internal set
}

/** 纯被动触摸观察：Initial pass、零消费、不与列表滚动/气泡点击/横滑版本任何手势打架。挂在 LazyColumn 上。 */
internal fun Modifier.trackListTouch(flag: ListTouchFlag): Modifier = pointerInput(flag) {
    awaitEachGesture {
        awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
        flag.touching = true
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.none { it.pressed }) break
        }
        flag.touching = false
    }
}

/**
 * 「贴底跟随」判定态（单写者架构 2026-09-21：纯判定，零执行——滚动执行权全归 [ScrollDirector]）。
 *
 * [following] = 「用户当前在底部」的唯一真值：
 * - [ScrollDirector] 的 Pin/Settle/ImeDelta 指令放行条件（脱离 = 一切隐式滚动一律丢弃）；
 * - 回底 FAB 显隐输入；
 * - 写入方仅两处：本态观察器（脱离/回归/生成结束）与 Director 落位后校准（Position/Jump）。
 */
internal class FollowState {
    var following: Boolean by mutableStateOf(true)
        internal set

    /**
     * IME 运动窗（2026-10-14 键盘瞬态纪律，ui-rules.md §3.9 姊妹条）：键盘 inset 变化期间为真。
     * 窗内观察器③（正向补钉）停火——补偿由 ImeDelta 前馈独占；双驱动打架 = 逐帧交替超量跳（geoIME 帧证）。
     * 写入方 = MessageListScrollEffects 的 ime 收集器（每步置真）与其静止判定循环（步进静默后发平滑
     * Trim 收残差、全静 ~150ms 置假）。本态只做判定输入，不驱动滚动——单写者纪律不变。
     */
    var imeMoving: Boolean by mutableStateOf(false)
        internal set

    /**
     * IME 关起方向（键盘五轮 2026-10-14）：本步 inset 较上步**下降**（收键盘）时为真。
     * 关起动期 ①②④ 停火：反向拽打架（关起方向 1:1 由 ImeDelta 独占，geoIME4 帧证），流式增长欠账
     * 交静止后平滑 Trim 收口。写入方 = ime 收集器（每步判向）。
     */
    var imeClosing: Boolean by mutableStateOf(false)
        internal set

    /**
     * 自家 IME 滚动在飞（键盘五轮 2026-10-14）：观察器 idle 的 isScrollInProgress 敌我识别——
     * 旧判据不分敌我，我们自己的 ImeDelta 每帧点亮它，把 ① 饿死整个动画期 → 流式增长无人跟
     * 欠账滚大，关窗复岗一枚瞬时 Pin 一帧拽平闪帧（geoIME4 f=+00 一帧 +329 实锤）。
     * 写入方 = ScrollDirector 运行环（ImeDelta 执行期置真、命令收尾置假）。
     */
    var imeScrolling: Boolean by mutableStateOf(false)
        internal set
}

/**
 * 跟随态观察器：消费列表发射帧，只做三件判定 + 一件点火，绝不碰滚动条。
 *
 * - 脱离（六版语义原样保留）：手势期（拖动开始 → 惯性结束停稳）firstVisibleItem (index, offset)
 *   出现任一「后向」帧 → following=false。firstVisible 顶部锚定、末尾流式增长完全不动它，
 *   天然免疫 chunk 增长；零阈值、唯一误触缓冲是系统 touchSlop（~8dp）。
 *   overhang < 0（Android 12+ stretch 过滚回弹）期间不判，防底部回弹误脱离。
 * - 回归：静止 + 已脱离 + overhang < [followBand] → following=true（不门控生成期——
 *   闲置滚回底部同样复位，保证后续结构指令放行判定一致）。
 * - 生成结束（true→false 边沿）→ 仍贴底才复位 following=true：留给下条用户消息的结构落底放行
 *   （发送瞬间另有 JumpToBottom 无条件兜底）；**不无条件复位**——否则读历史的用户在收尾瞬间会被
 *   补钉点火硬拽回底（2026-09-22 与补钉同批校准）。
 * - 点火：三个**外因**源，一律只置电平（onPin → Pin → 合流异步 requestScrollToItem），不驱动同步动作——
 *   **三源一律仅生成期（2026-10-15 待办 #37 边界收回）**：业务层三入口（onSwipeVersion / onEditMessage /
 *   onRegenerate）本就先挡 isGenerating ⇒ 离散内容替换只发生于非生成期、流式增长只发生于生成期——
 *   此门与业务边界同线。非生成期的一切越线来源不点火——内容增高（换版 / 编辑 / 虚拟开场白 / 图片
 *   渐载 / 统计行）与锚线抬高（输入框多行 / 附件）皆走顶锚下淌（库默认语义）；底边离锚时回底 FAB
 *   自现（[rememberJumpFabVisible] 的 !generating 支路）。
 *   ① **parts 真变（结构变更：chunk / 版本切换 / 编辑收口）**：前沿占位。
 *      渲染侧异步回灌未落地时，这枚电平会被「当时还旧的底」那次测量消费掉，所以它**不是**保证项；
 *      ⚠ 夜十六（381c642）曾以「气泡换代即拆子树 ⇒ 电平由新高度那次测量消费 ⇒ 钉底同帧」为由放行
 *      非生成期——**真机 744 帧否证**（13 闪帧过冲 +1401~+5578 全部发生；① 15/15 过冲=0，从未起
 *      保护作用），门收回；
 *   ② **渲染提交脉冲**（[RenderCommitTick]，artifact 落地那一刻；思考无 artifact，由 [ReasoningStep]
 *      在内容变化同拍补打，2026-10-10）：与「高度即将变化」因果对齐，
 *      电平必然 pending 在增长自己那次测量里 = 六版「预布局合流」语义原样复现（2026-09-22 补，根治项）；
 *   ③ **底边越过锚线**（生成期**反馈环**；越界期旧名「正向电平补钉」）：兜住前馈（①②）漏掉的
 *      流式期增长——无 parts / 无提交信号的高度变化（token 统计行、图片到达等；键盘另有 ImeDelta
 *      专线）。⚠ 原口径曾把非生成期用例（统计行 / 思考收展 / 图片 / 输入框多行抬高锚线）列为本源
 *      职责——那是越界期的写法，2026-10-16 门收回后**一并放弃**（改走顶锚下淌，见三源门注）。
 *      ⚠ 只做**正向**（内容在锚线下方增高）：内容收缩时位置由测量端自动 clamp 归位，负向分支既
 *      不可达、又会在收键盘（ImeDelta 后向滚动）时把内容再拽下去，故不设。
 *      无进展锁定：同一未改善缺口只点火一次（[pinGapProgressPx] + 归位解锁）。
 *
 * ⚠ **重点教训（2026-09-21 同日两轮事故 + 2026-09-22 复盘）**
 * ① per-layout 发射 × **同步强制重测** Pin = 正反馈活锁（Pin 落地的重测量重新满足点火条件，
 *    主线程 93% 满载烧穿输入分发 = ANR）；
 * ② 死区带（overhang 超带宽才钉）× 反应式**同步** Pin = 先下垂后拽回 = 底边闪烁；
 * ③ 触发只认 parts 增量的边沿（18-08 包）在**渲染侧异步化**后失准：parts 比 artifact 早 1~3 帧，
 *    增高落地那次测量里没有待消费电平 → 底边先下垂、下一个 chunk 才被顺手拽回（08 包实测症状）。
 * 复盘实证（反编译 foundation 1.13.0-alpha01）：`requestScrollToItem` 是**常驻电平**（无条件写
 * scrollPosition 越界值 + 主动失效测量，消费点在下一次测量 pass），不是「等别人顺带消费」的脉冲
 * ——故「窗口式每帧重发」买到的只是重复吸底，却要付队列占用 / 熄屏无帧 withFrameNanos 挂起 /
 * 反复 itemAnimator.reset() 释放入场动画三项代价。**修法因此选「点火与因对齐」而不是加触发频率。**
 *
 * **行为铁律（现行）：点火可多源，但必须全部是外因；执行只认合流异步电平；
 * per-layout 发射源只配喂纯读判定；Pin 造不出渲染提交 → 点火环在构造上不存在。**
 *
 * 触发信号 = (末条 parts, 渲染提交脉冲, 可见项结构) 三键：只用 visibleItemsInfo 会在「思考预览限高
 * 冻结列表项高度」时停发（snapshotFlow 结构相等不重发），思考阶段贴底断裂；parts 每个 delta 都在变，
 * 用它兜底。visibleItemsInfo 元素身份相等 per-layout 必发——判定（脱离/回归/复位）吃这个频率无妨
 * （纯读零成本），点火已由三源判据钳制（见上）。
 *
 * 2026-09-26 ④ B批拆包：本件只留状态基建（rememberUpdatedState **以 State 对象**透传）+
 * LaunchedEffect(listState) 声明位；效应体整段迁 [followObserverLoop]（协程拓扑/键/声明序比特级不变）。
 */
@Composable
internal fun FollowStateObserver(
    listState: LazyListState,
    followState: FollowState,
    messages: List<ChatMessage>,
    generating: Boolean,
    bottomPaddingPx: Float,
    touchFlag: ListTouchFlag,
    renderTick: RenderCommitTick,
    onPin: () -> Unit,
) {
    // State 对象透传（不 `by` 值委托）：长活 effect 闭包必须**每帧读最新**，按值捕获会冻结首帧
    // （CursorFollowTextField ④ 同款三律）；消费端在 followObserverLoop 内以 `.value` 读取
    val generatingState = rememberUpdatedState(generating)
    val latestMessages = rememberUpdatedState(messages)
    // 锚线随键盘/输入框高度变化（innerPadding.bottom），每帧读最新值——长活 effect 闭包捕获旧值会锚线漂移
    val latestPadding = rememberUpdatedState(bottomPaddingPx)
    val density = LocalDensity.current
    val bandPx = with(density) { followBand.toPx() }

    LaunchedEffect(listState) {
        followObserverLoop(listState, followState, latestMessages, generatingState, latestPadding, bandPx, touchFlag, renderTick, onPin)
    }
}

/**
 * 观察器效应体（2026-09-26 ④ B批拆包自 [FollowStateObserver]）。**整段一个单元平移**——含双 launch
 * 与五个共享闭包变量（gestureActive/dragLifted/prevFirstIndex/prevFirstOffset/prevGenerating），
 * 不得再拆散：共享闭包语义 + 主件 KDoc 的两轮事故教训约束的是整段。
 * 在 `LaunchedEffect(listState)` 块内调用 ⇒ 本扩展的 CoroutineScope 接收者即效应作用域本身，
 * 内部 launch 子协程的解析、取消传播与原版比特级一致；[latestMessages]/[generatingState]/[latestPadding]
 * 以 State 对象 `.value` 消费，与原 `by` 委托逐帧读最新语义等价。
 */
private suspend fun CoroutineScope.followObserverLoop(
    listState: LazyListState,
    followState: FollowState,
    latestMessages: State<List<ChatMessage>>,
    generatingState: State<Boolean>,
    latestPadding: State<Float>,
    bandPx: Float,
    touchFlag: ListTouchFlag,
    renderTick: RenderCommitTick,
    onPin: () -> Unit,
) {
    var gestureActive = false // 拖动开始 → 完全停稳（含惯性段）之间
    var dragLifted = false    // 手指已抬起，等惯性结束才收手势（按住不动期间不清）
    var prevFirstIndex = -1
    var prevFirstOffset = -1
    var prevGenerating = false

    launch {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    gestureActive = true
                    dragLifted = false
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> dragLifted = true
            }
        }
    }
    launch {
        // 点火判据基线 = 起手快照（不拿 null 当基线：进会话首帧若恰好 idle 会白发一枚钉底）
        var prevParts: List<ChatMessagePart>? = latestMessages.value.lastOrNull()?.parts
        var prevRevision = renderTick.revision
        var firedGap = Float.NaN // 上次补钉时的缺口；NaN = 已归位/未开锁
        snapshotFlow {
            Triple(
                latestMessages.value.lastOrNull()?.parts,
                renderTick.revision,
                listState.layoutInfo.visibleItemsInfo,
            )
        }
            .collect { (parts, revision, visible) ->
                val info = listState.layoutInfo
                val last = visible.lastOrNull() ?: return@collect
                val overhang = (last.offset + last.size) - (info.viewportEndOffset - latestPadding.value)

                // 零阈值脱离：任一后向帧即用户有意离底
                val firstIndex = listState.firstVisibleItemIndex
                val firstOffset = listState.firstVisibleItemScrollOffset
                val pIndex = prevFirstIndex
                val pOffset = prevFirstOffset
                prevFirstIndex = firstIndex
                prevFirstOffset = firstOffset
                if (followState.following && gestureActive && pIndex >= 0 && overhang >= 0f) {
                    val backward = firstIndex < pIndex ||
                        (firstIndex == pIndex && firstOffset < pOffset)
                    if (backward) followState.following = false
                }

                if (dragLifted && !listState.isScrollInProgress) {
                    gestureActive = false
                    dragLifted = false
                }
                if (!listState.isScrollInProgress && !followState.following && overhang < bandPx) {
                    followState.following = true
                }
                // 生成结束复位只在「用户当下确实贴底」时做：否则读历史的用户在收尾瞬间会被
                // 补钉点火硬拽回底（2026-09-22 与补钉同批校准）
                if (prevGenerating && !generatingState.value && overhang < bandPx) followState.following = true
                prevGenerating = generatingState.value

                // 点火三源（全部外因，只置电平；见主件 KDoc 行为铁律）。⚠ 键盘五轮（2026-10-14）：
                // isScrollInProgress 敌我识别——自家 IME 滚动不饿 ①；关起动期 ①② 停火（反向拽打架，
                // 欠账交静止后平滑 Trim；开方向①②与增量同向协同，geoIME2 实证放行）
                val imeHoldFire = followState.imeMoving && followState.imeClosing
                val idle = followState.following && !gestureActive &&
                    !(listState.isScrollInProgress && !followState.imeScrolling) && !touchFlag.touching
                var fire = false
                var src = ' '
                // ① parts 真变 = 结构变更（chunk / 换版 / 编辑收口）——**仅生成期**（2026-10-15 待办 #37
                // 边界收回）。夜十六（381c642）曾放行非生成期，理由「气泡换代即拆子树 ⇒ 电平由新高度那次
                // 测量消费 ⇒ 钉底同帧」——**真机 744 帧否证**：13 闪帧过冲 +1401~+5578 全部发生、
                // ① 15/15 过冲=0（电平全被旧底消费，从未起保护作用）⇒ 门收回。业务层三入口
                // （onSwipeVersion / onEditMessage / onRegenerate）本就先挡 isGenerating ⇒ 此门与业务
                // 边界同线；非生成期 parts 变化不点火，走顶锚下淌（库默认语义）
                if (parts != prevParts) {
                    prevParts = parts
                    if (generatingState.value && idle && !imeHoldFire) { fire = true; src = '①' }
                }
                // ② 渲染提交脉冲（artifact 落地）：与高度变化同拍 → 电平必 pending 在增长那次测量里
                // ——**仅生成期**（2026-10-15 待办 #37 与①同门）：非生成期的提交脉冲增高与换版同构
                // （离散结构替换），一并收回；实测它在换版闪里 13 次带过冲点火，是拉回参与者之一
                if (revision != prevRevision) {
                    prevRevision = revision
                    if (generatingState.value && idle && !imeHoldFire) { fire = true; src = '②' }
                }
                // ③ 生成期反馈环（越界期旧名「正向电平补钉」）：兜住前馈（①②）漏掉的流式期增高——
                // 无 parts / 无提交信号的高度变化。键盘另有 ImeDelta 专线，且动期**停火**：imeMoving 窗内
                // 本源静默、前馈独占，静止后由运动窗关沿的残差修剪收口（2026-10-14 键盘根治，双驱动
                // 打架帧证见 ui-rules §3.9 证据块）；无进展锁定——同一未改善的缺口只点火一次，缺口归位
                // （≤ 带宽）即解锁。
                // **仅生成期**（2026-10-15 待办 #37 边界收回）：本源在越界期是换版闪的拉回真凶（点火
                // 归因 18/18 过冲>0、纯反应式——永远在越线出现之后才动）。非生成期的一切越线来源（图片
                // 渐载 / 统计行 / 思考收展 / 输入框多行抬高锚线）不点火，走顶锚下淌；IME 通路（ImeDelta /
                // ImeGrowth / Trim / imeHoldFire）不受此门影响，键盘刚性照旧
                if (overhang <= bandPx) {
                    firedGap = Float.NaN
                } else if (generatingState.value && idle && !followState.imeMoving &&
                    (firedGap.isNaN() || abs(overhang - firedGap) > pinGapProgressPx)
                ) {
                    firedGap = overhang
                    fire = true; src = '③'
                }
                if (fire) {
                    // TODO(debug) 点火留痕——**用户令留观不回收**（2026-10-16 待办 #37 根治验证后仍保留）：
                    // 源号 + 当时底边过冲量。生成期点火属正常（流式跟手）；非生成期若再现即回归信号。
                    MineLog.w("RichRepro", "点火$src: 过冲=${overhang.toInt()} 跟随=${followState.following}")
                    onPin()
                }
            }
    }
}
