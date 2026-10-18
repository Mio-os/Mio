package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlin.math.abs

// 更早页预取的触发带（条）：首可见项**下标 ≤ 此值**即视为「用户快翻到顶了」（意图⑤）
private const val olderPrefetchThreshold = 6

// IME 运动窗静止判定（毫秒）：末次 inset 变化后此时长无新步 → 关窗（键盘动画 ~300ms + 收敛余量）
private const val ImeQuietMs = 150L

// IME 步进静默判定（毫秒）：~3 帧 @120Hz——键盘动画步进间隔 ≤8ms，静默至此 = 动画到位，
// 此时即可测残差发平滑 Trim（不等全静，收完即收口；导航条回归的二次锚移由逐醒重测吸收）
private const val ImeSettleMs = 24L

// Trim 触发阈值（px）：残差小于此值不值得动——低于感知且远低于 ③ 的带宽
private const val ImeTrimMinPx = 2f

/**
 * [MessageList] 的**全部滚动副作用**（2026-09-25 Phase 3 自 MessageList.kt 整块移出：① 守 300 行硬限，
 * ② 让「声明序 = 执行序」的时序契约集中在一处可读）。
 *
 * ⚠ **本函数内七个效应的声明序即执行序，不得重排**（首帧同帧入队时按此串行）：
 *  1. **记录**（[savedScroll]）——只读观察当前槽的像素级位置，受 `positioned` 闸门控；
 *  2. **IME 补偿 + 运动窗**（2026-10-14 键盘根治）——键盘高度增量走 `ImeDelta` 指令（贴底时弹起向下滚、
 *     收起向上滚相抵）；同时驱动 **IME 运动窗**：inset 变化期置 `imeMoving`（观察器③停火、前馈独占——
 *     双驱动打架 = 逐帧交替超量跳，geoIME 帧证），步进静默后按实测越线发平滑 Trim 收残差、全静
 *     ~150ms 关窗（③复岗）；
 *  3. **意图① 定位**——进入/切换会话恢复记忆位置（无记忆/贴底哨兵/越界 → 收敛式钉底），并开 `positioned` 闸；
 *  4. **意图② 结构落底**——`messageCount` 变（增删消息）时收敛式落底；
 *  5. **意图③ 发送回底**——`awaitingFirstToken` 上升沿 = 「刚点了发送，给我看最新」；
 *  6. **意图④ 前置合流**（2026-10-14）——末条 parts 签名变且生成中 ⇒ 重组 apply 期即入队 Pin 电平，
 *     与 chunk 增长**同一次测量**落地（首帧就位，geo9 → geo10 根治项，见效应处注释）；
 *  7. **意图⑤ 更早页预取**（2026-09-27 阶段 5）——首可见项进入顶部带 ⇒ 回调上层拼接更早一页。
 *     ⚠ 它**不发任何滚动指令** ⇒ 与 1–6 的入队序无竞争，故声明序放最后不影响那条时序契约。
 *
 * 其中最要紧的一对是 ① 早于 ②：首帧两者同时入队，串行队列保证 `Position` 先跑——恢复中段后
 * `following=false`，紧随的 `Settle` 被闸丢弃，记忆位置不再被结构落底抹掉（见 [ScrollDirector]）。
 * 记录效应 1 的声明序在最前但**不发送任何指令**（只写寄存体），故与后四者无竞争。
 *
 * [savedScroll] 为 null（预览 / 未接线）= 关闭位置记忆：记录与恢复双双退化为无操作。
 * 本函数不做任何判定以外的写入——`director` 是唯一滚动执行者（单写者协议见 [MessageList] KDoc）。
 */
@Composable
internal fun MessageListScrollEffects(
    listState: LazyListState,
    sid: String,
    messageCount: Int,
    savedScroll: SavedScrollStore?,
    director: ScrollDirector,
    followState: FollowState,
    bottomPaddingPx: Float,
    awaitingFirstToken: Boolean,
    generating: Boolean,
    liveParts: List<ChatMessagePart>?,
    hasOlder: Boolean,
    onLoadOlder: () -> Unit,
) {
    val density = LocalDensity.current
    val bandPx = with(density) { followBand.toPx() }

    // 「恢复已跑过」闸：由下面的意图① 置位、被下面记录效应消费（理由见记录处注释）；按会话重置。
    // 用普通 State 而非 rememberSaveable：它是一次性的帧内时序闸，跨进程恢复无意义。
    var positioned by remember(sid) { mutableStateOf(false) }

    // 持续记录当前槽的像素级滚动位置（首可见项索引 + 项内偏移）到共享寄存体（供切回时恢复）；
    // 贴底（overhang ≤ 带宽）时记 SavedScroll.Bottom 哨兵——切回直接收敛式钉底而非恢复中间位置。
    // 只读观察，不碰滚动条。drop(1) 丢弃启动残留值（首帧布局前 visibleItemsInfo 为空）
    // ⚠ `positioned` 闸（2026-09-25 Phase 3）：恢复效应跑过之前一律不写回。本记录效应**声明序在恢复效应之前**，
    //   `sid` 变化时先于恢复启动 ⇒ 若此时列表已非空但尚未完成一次真实布局（layoutInfo 为空、last == null），
    //   会写一枚 SavedScroll.Bottom 把刚 seed 进来的位置冲掉（= 切回/重启被拽到底的根因）。
    //   闸用 filter 而非在效应首行 return：位置由恢复效应置位，`return@LaunchedEffect` 会把这个收集器永久停掉。
    if (savedScroll != null) {
        LaunchedEffect(listState, sid, bottomPaddingPx) {
            snapshotFlow {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()
                val overhang = last?.let {
                    (it.offset + it.size) - (info.viewportEndOffset - bottomPaddingPx)
                } ?: 0f
                if (last == null || overhang <= bandPx) {
                    SavedScroll.Bottom
                } else {
                    SavedScroll(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                }
            }
                .drop(1)
                .filter { positioned }
                .collect { savedScroll[sid] = it }
        }
    }

    // 键盘弹起/收起按高度「增量」补偿滚动（对齐 rikkahub ui/hooks/ImeAutoScroller 同源设计）：贴底时
    // 弹起向下滚、收起向上滚相抵，底边始终钉住输入框上方。走 ImeDelta 指令过 Director 闸——脱离阅读
    // 直接丢弃（旧版无条件 scrollBy 读历史时键盘伸缩会硬拽列表，一并根治）
    // ⚠ IME 运动窗（2026-10-14 键盘抖动根治 · ui-rules 键盘瞬态纪律）：inset 每变一步置 imeMoving
    // + 判向置 imeClosing。窗内观察器③停火（前馈独占——双驱动打架 = 逐帧交替超量跳，geoIME 帧证）；
    // 步进静默后由下方静止判定循环按实测越线发平滑 Trim 收残差。并发边缘：流式 + **开方向**①②照常
    // （同向协同，geoIME2 实证）；**关起方向** ①②④ 停火（反向拽打架），增长欠账交 Trim 收口。
    val ime = WindowInsets.ime
    var imeHeight by remember { mutableIntStateOf(0) }
    val imeLastDeltaNanos = remember { mutableLongStateOf(0L) }
    LaunchedEffect(density) {
        snapshotFlow { ime.getBottom(density) }
            .collect { keyboardHeight ->
                if (keyboardHeight != imeHeight) {
                    // TODO(debug) 键盘窗取证（结案后删）：报 inset 变化 + 发送时刻（与执行标记分离，丢没丢一目了然）
                    FrameGeometryImeProbe.noteImeInset(keyboardHeight)
                    FrameGeometryImeProbe.noteImeSend()
                    followState.imeMoving = true
                    // 关起方向标记（键盘五轮）：动期 ①②④ 停火判据，见 FollowState.imeClosing KDoc
                    followState.imeClosing = keyboardHeight < imeHeight
                    imeLastDeltaNanos.longValue = System.nanoTime()
                    director.send(ScrollCommand.ImeDelta((keyboardHeight - imeHeight).toFloat()))
                    imeHeight = keyboardHeight
                }
            }
    }
    // 运动窗静止判定两级（2026-10-14 键盘四轮）：① 步进静默 ~24ms = 动画到位 → 按实测越线条件发
    // Trim（animateScrollBy 平滑收口，替代旧「关沿一枚瞬时 Pin」的终跳——用户目验「收完闪一帧」）。
    // ⚠ 键盘六轮：**每运动窗至多发一发**（闩锁 + 新步进重新武装）——连弹观感治理；时长 50ms（导演侧）。
    // ② 全静 ~150ms → 关窗（观察器③复岗）。
    val latestPadding by rememberUpdatedState(bottomPaddingPx)
    LaunchedEffect(density) {
        var trimmed = false // 本运动窗已坐正标记：步进又来（silence < ImeSettleMs）即复位
        while (true) {
            delay(ImeSettleMs)
            if (!followState.imeMoving) continue
            val silenceMs = (System.nanoTime() - imeLastDeltaNanos.longValue) / 1_000_000
            if (silenceMs < ImeSettleMs) trimmed = false
            if (!trimmed && silenceMs >= ImeSettleMs && followState.following) {
                val info = listState.layoutInfo
                val last = info.visibleItemsInfo.lastOrNull()
                val residual = last?.let {
                    ((it.offset + it.size) - (info.viewportEndOffset - latestPadding)).toFloat()
                } ?: 0f
                if (abs(residual) > ImeTrimMinPx) {
                    director.send(ScrollCommand.Trim(residual))
                    trimmed = true
                }
            }
            if (silenceMs >= ImeQuietMs) followState.imeMoving = false
        }
    }

    // 关窗动期增长相对补偿（键盘七轮 2026-10-14）：流式增长不攒账——长了多少即时多滚多少（走
    // ImeGrowth 专线：同 following 丢弃口径，但**无掐 Trim 特权**——那是键盘增量的排他语义，避免
    // 流式增量把收口修剪掐死）。正文底边速度 = 键盘速度（原 D+X 叠加 → D），快速连击的「冲撞 +
    // 回弹」消失。增长信号 = 倒数第二可见项 (index,size)：末项是底部哨兵不增长、正文才是长高的
    // 那个；不用越线——关窗期锚线随 padding 滞后 1~2 帧，跟它振荡。开窗期照旧走 ①②④ 钉底（同向
    // 协同，geoIME2 实证），此处不抢活。
    LaunchedEffect(density) {
        var prevIndex = -1
        var prevSize = 0
        snapshotFlow {
            val vis = listState.layoutInfo.visibleItemsInfo
            when {
                vis.size >= 2 -> vis[vis.size - 2].let { it.index to it.size }
                vis.isNotEmpty() -> vis[0].let { it.index to it.size }
                else -> -1 to 0
            }
        }.collect { (index, size) ->
            if (index != prevIndex) {
                // 新块落下（思考→正文等）：新块尺寸即本次增长；上一块末稍欠口量级极小，交关窗 Trim
                if (prevIndex >= 0 && index > prevIndex && size > 1 &&
                    followState.imeMoving && followState.imeClosing && followState.following
                ) director.send(ScrollCommand.ImeGrowth(size.toFloat()))
                prevIndex = index
                prevSize = size
            } else if (size != prevSize) {
                if (size - prevSize > 1 &&
                    followState.imeMoving && followState.imeClosing && followState.following
                ) director.send(ScrollCommand.ImeGrowth((size - prevSize).toFloat()))
                prevSize = size
            }
        }
    }

    // 意图① 会话定位：进入/切换会话恢复记忆位置（无记忆/贴底哨兵/越界 → 收敛式钉底），
    // 落位后校准 following（恢复到中段 = 脱离）。校验在发送侧做（Director 执行时 layoutInfo 可能还是旧列表）。
    // 声明序必须早于意图②（见本函数 KDoc）。
    LaunchedEffect(sid, messageCount > 0) {
        if (messageCount == 0) return@LaunchedEffect
        val valid = savedScroll?.get(sid)
            ?.takeIf { it != SavedScroll.Bottom && it.index < messageCount }
        director.send(ScrollCommand.Position(valid))
        // 开闸（一次性）：恢复意图已入队 ⇒ 记录效应此后写的都是「用户真滚动出来的位置」。
        // 只在此处置位，不在任何布局回调里置位——见记录效应处的时序说明。
        positioned = true
    }

    // 意图② 结构性变化落底（增删消息，size 变）：隐式指令，执行前过 following + 手势双闸——
    // 生成中逐字拼装不改 size 不触发此处（逐字跟随走意图④ Pin），惯性滑动中一律丢弃（弹回根治点）。
    LaunchedEffect(sid, messageCount) {
        if (messageCount == 0) return@LaunchedEffect
        director.send(ScrollCommand.Settle)
    }

    // 意图③ 发送瞬间显式回底：awaitingFirstToken 上升沿 = 用户「刚点了发送，给我看最新」的明确意图，
    // 立即恢复跟随 + 收敛式落底（接替旧版「非生成期 following 恒真」电平复位的发送兜底职责）。
    LaunchedEffect(awaitingFirstToken) {
        if (awaitingFirstToken) {
            // TODO(debug) 时序取证（结案后删）：开新一轮时间轴（清上一轮）——点发送/继续 = 零点，
            // 与录屏对齐；日志尾部一段即对应最后一次操作，不必人工翻找。
            com.mine.minechat.feature.chat.message.parts.ThinkingTimeline.send()
            director.jumpToBottom()
        }
    }

    // 意图④ 前置合流（2026-10-14 首帧就位，geo9 → geo10）：末条 parts 签名参数效应——chunk 落屏的那次
    // 重组（apply 期）即把 Pin 电平入队，requestScrollToItem pending 在**增长自己**的测量 pass 里被消费
    // ⇒ 首帧即正确位置 + 上文同帧被顶上去（rikkahub 观感；用户 2026-10-14 裁定「首帧就不对」的对症项）。
    // 时序学意图② settle（geo7 实证：参数效应同帧原子、f=0 越线=0），不学观察器 parts 源（geo9 实证：
    // snapshotFlow 重组后再派发一跳，f=+01 才补正 = 首帧探底可见）。只管生成期流式；编辑/图片等非流式
    // 高度变化（③ 反馈环 2026-10-18 十八拍退役后）走顶锚下淌（库默认语义）。执行侧双闸 + Pin 电平
    // 去重照旧（[ScrollDirector]），纯加一外因源。
    LaunchedEffect(sid, liveParts) {
        // 键盘五轮：关起动期停火（反向拽打架）——增长欠账交静止后平滑 Trim；开方向照旧合流
        if (generating && !liveParts.isNullOrEmpty() &&
            !(followState.imeMoving && followState.imeClosing)
        ) director.send(ScrollCommand.Pin)
    }

    // 意图⑤ 更早页预取（2026-09-27 阶段 5 分页）：首可见项进入顶部阈值带 ⇒ 请上层拼接更早一页。
    // 只发业务回调、不发滚动指令 ⇒ 与上面五个效应的入队序无竞争（故声明序放最后不影响时序契约）。
    // 触发取「进入阈值带的**上升沿**」（filter{it}.distinctUntilChanged()）而非电平：拼接会把窗口长高、
    // 首可见项随之下移出带，此时电平若再发一次就是连环加载；上升沿则「翻完一页仍在带内」静默等待，
    // 等用户再往上滚（或窗口长高顶出带外）后自动重新武装。`hasOlder` 转 false（无更早页 / 窗口已铺满）
    // 时效应整体失效，不空转。
    // onLoadOlder 刻意**不进 key**：重组时它可能是新引用（`viewModel::onLoadOlder` 这类绑定引用不保证同一性），
    // 进 key 会让效应重启并立刻补发一次 ⇒ 又变回连环加载。故取最新引用而非重启。
    val loadOlder by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(listState, sid, hasOlder) {
        if (!hasOlder) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= olderPrefetchThreshold }
            .filter { it }
            .distinctUntilChanged()
            .collect { loadOlder() }
    }
}