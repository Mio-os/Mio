package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 跟随回归带宽：底边回到锚线该范围内且停稳 → 恢复跟随；兼作回底 FAB「离底」判定阈值。
internal val followBand = 5.dp

/**
 * 「贴底跟随」判定态。
 *
 * [following] = 「用户当前在底部」的唯一真值：
 * - [ScrollDirector] 的 Pin/Settle/ImeDelta 指令放行条件（脱离 = 一切隐式滚动一律丢弃）；
 * - 回底 FAB 显隐输入；
 * - 写入方仅两处：本态观察器（脱离/回归/生成结束）与 Director（落位校准 Position/Jump）。
 *   **读位不再写 following**——读位是独立的电平（[readingTokens]），避免被回归判定一帧翻回。
 */
internal class FollowState {
    var following: Boolean by mutableStateOf(true)
        internal set

    /**
     * IME 运动窗：键盘 inset 变化期间为真。
     * 窗内观察器①②停火——补偿由 ImeDelta 前馈独占；双驱动打架 = 逐帧交替超量跳（geoIME 帧证）。
     * 写入方 = MessageListScrollEffects 的 ime 收集器（每步置真）与其静止判定循环（步进静默后发平滑
     * Trim 收残差、全静 ~150ms 置假）。本态只做判定输入，不驱动滚动——单写者纪律不变。
     */
    var imeMoving: Boolean by mutableStateOf(false)
        internal set

    /**
     * IME 关起方向：本步 inset 较上步**下降**（收键盘）时为真。
     * 关起动期 ①②④ 停火：反向拽打架（关起方向 1:1 由 ImeDelta 独占，geoIME4 帧证），流式增长欠账
     * 交静止后平滑 Trim 收口。写入方 = ime 收集器（每步判向）。
     */
    var imeClosing: Boolean by mutableStateOf(false)
        internal set

    /**
     * 自家 IME 滚动在飞：观察器 idle 的 isScrollInProgress 敌我识别——
     * 旧判据不分敌我，我们自己的 ImeDelta 每帧点亮它，把 ① 饿死整个动画期 → 流式增长无人跟
     * 欠账滚大，关窗复岗一枚瞬时 Pin 一帧拽平闪帧（geoIME4 f=+00 一帧 +329 实锤）。
     * 写入方 = ScrollDirector 运行环（ImeDelta 执行期置真、命令收尾置假）。
     */
    var imeScrolling: Boolean by mutableStateOf(false)
        internal set

    /** 显式回底/重定位世代：外层每次「用户要求回底」递增，内层预览据此恢复跟尾。 */
    var followEpoch: Int by mutableStateOf(0)
        private set

    fun bumpFollowEpoch() {
        followEpoch++
    }

    /**
     * 读位电平：用户显式展开（思考链/单步/事件卡/details/摘要）或内层预览后向读位期间，
     * 组件持有的 token 集合。非空 = 用户在读 ⇒ 观察器 ①② 停火、意图④ 不发、Pin/Settle/Trim 执行丢弃。
     *
     * **不是定时器**：读得久不自动失效；由持有者收起/内层回尾/组件销毁时下发
     * [ScrollCommand.ReadingEnd] 才清。Position/Jump 会整体清空（显式换会话/回底优先）。
     */
    var readingTokens: Set<Any> by mutableStateOf(emptySet())
        private set

    /** 是否有任何组件正在读（Pin/Settle/Trim/意图④ 的统一让位判据）。 */
    val isReading: Boolean get() = readingTokens.isNotEmpty()

    fun addReading(token: Any) {
        readingTokens = readingTokens + token
    }

    fun removeReading(token: Any) {
        readingTokens = readingTokens - token
    }

    fun clearReading() {
        readingTokens = emptySet()
    }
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
 * 补钉点火硬拽回底。
 * - 点火：**二个外因源**，一律只置电平（onPin → Pin → 合流异步
 *   requestScrollToItem），不驱动同步动作。
 * **仅生成期**：
 *   业务层三入口（onSwipeVersion / onEditMessage / onRegenerate）先挡 isGenerating ⇒ 门与业务边界同线；
 *   非生成期一切越线来源（内容增高/锚线抬高）走顶锚下淌，底边离锚时回底 FAB 自现（!generating 支路）。
 *   ① **parts 真变**（chunk / 版本切换 / 编辑收口）→ 前沿占位（非保证项：回灌未落地时电平被旧底消费）。
 *   ② **渲染提交脉冲**（[RenderCommitTick]；思考无 artifact 由 [ReasoningStep] 同拍补打）→ 电平必然
 * pending 在增长自己那次测量里。
 *   ③ **已退役**（原「底边越过锚线反馈环」）：逐帧 gap 点火 × 展开动画 = 多枚 Pin 落动画中段 =
 *      「视口传送 + 抖」主犯（G 路实证单帧跨 7 项；十六/十七拍两轮对症补丁均未根治——三补丁线
 *      触发，该反馈环整体退役）。漏掉的无信号增高走顶锚下淌（库默认语义），方向语义一线。
 *
 * ⚠ **重点教训**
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
 * ④ B批拆包：本件只留状态基建（rememberUpdatedState **以 State 对象**透传）+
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
 * 观察器效应体。**整段一个单元平移**——含双 launch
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
                    if (ProbeGate.ON) MineLog.w("ChatScroll", "列表手势起 跟随=${followState.following}") // TODO(debug) ChatScroll 取证，结案拆
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> dragLifted = true
            }
        }
    }
    launch {
        // 点火判据基线 = 起手快照（不拿 null 当基线：进会话首帧若恰好 idle 会白发一枚钉底）
        var prevParts: List<ChatMessagePart>? = latestMessages.value.lastOrNull()?.parts
        var prevRevision = renderTick.revision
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

                // 零阈值脱离：任一后向帧即用户有意离底。
                // 手势判据 = 外层 DragInteraction **或**手指在屏：嵌套滚动（内层预览吃完手势后把余量
                // 交给父列表）不产生父层 DragInteraction，只看 gestureActive 会永久漏判（N5）。
                // ⚠ 但 touchFlag 一路要排除键盘运动窗：关窗方向 ImeDelta 是**自家**后向滚动，
                // 手指恰好压在屏上（长按复制/内层拖拽残留）时会误判成用户离底（D-3）。
                val firstIndex = listState.firstVisibleItemIndex
                val firstOffset = listState.firstVisibleItemScrollOffset
                val pIndex = prevFirstIndex
                val pOffset = prevFirstOffset
                prevFirstIndex = firstIndex
                prevFirstOffset = firstOffset
                val userDriven = gestureActive || (touchFlag.touching && !followState.imeMoving)
                if (followState.following && userDriven && pIndex >= 0 && overhang >= 0f) {
                    val backward = firstIndex < pIndex ||
                        (firstIndex == pIndex && firstOffset < pOffset)
                    if (backward) {
                        followState.following = false
                        if (ProbeGate.ON) MineLog.w("ChatScroll", "脱离 过冲=${overhang.toInt()}") // TODO(debug) ChatScroll 取证，结案拆
                    }
                }

                if (dragLifted && !listState.isScrollInProgress) {
                    gestureActive = false
                    dragLifted = false
                }
                if (!listState.isScrollInProgress && !followState.following && overhang < bandPx) {
                    followState.following = true
                    if (ProbeGate.ON) MineLog.w("ChatScroll", "回归 过冲=${overhang.toInt()}") // TODO(debug) ChatScroll 取证，结案拆
                }
                // 生成结束复位只在「用户当下确实贴底」时做：否则读历史的用户在收尾瞬间会被
                // 补钉点火硬拽回底
                if (prevGenerating && !generatingState.value && overhang < bandPx) followState.following = true
                prevGenerating = generatingState.value

                // 点火二源（全部外因，只置电平；见主件 KDoc 行为铁律）。⚠ 键盘五轮：
                // isScrollInProgress 敌我识别——自家 IME 滚动不饿 ①；关起动期 ①② 停火（反向拽打架，
                // 欠账交静止后平滑 Trim；开方向①②与增量同向协同，geoIME2 实证放行）
                // **③ 反馈环已退役**：逐帧 gap 点火 × 展开动画 = 多枚
                // Pin 落动画中段 = 「视口传送 + 抖」主犯（G 路实证单帧跨 7 项）；漏掉的无信号增高
                // 走顶锚下淌（库默认语义），换取方向语义一线。
                // **读位电平（2026-11-04 二十一拍）**：用户展开/内层读位期间 ①② 全停火——展开动画 +
                // 读位期视口纹丝不动；收起/回尾才恢复（不是 1.5s 定时器，读得久不会自动失效）。
                val imeHoldFire = followState.imeMoving && followState.imeClosing
                val idle = followState.following && !gestureActive && !followState.isReading &&
                    !(listState.isScrollInProgress && !followState.imeScrolling) && !touchFlag.touching
                var fire = false
                var src = ' '
                // ① parts 真变 = 结构变更（chunk / 换版 / 编辑收口）——**仅生成期**（待办 #37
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
                // ——**仅生成期**：非生成期的提交脉冲增高与换版同构
                // （离散结构替换），一并收回；实测它在换版闪里 13 次带过冲点火，是拉回参与者之一
                if (revision != prevRevision) {
                    prevRevision = revision
                    if (generatingState.value && idle && !imeHoldFire) { fire = true; src = '②' }
                }
                if (fire) {
                    // TODO(debug) 点火留痕——**用户令留观不回收**（待办 #37 根治验证后仍保留；
                    // 输出随全局 ProbeGate 收口、默认关）：源号 + 当时底边过冲量。生成期点火属正常
                    // （流式跟手）；非生成期若再现即回归信号——翻闸取证即得。
                    MineLog.w("RichRepro", "点火$src: 过冲=${overhang.toInt()} 跟随=${followState.following}")
                    onPin()
                }
            }
    }
}
