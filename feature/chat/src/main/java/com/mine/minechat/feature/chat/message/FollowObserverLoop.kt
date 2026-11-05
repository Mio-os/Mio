package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 跟随态观察器效应体（2026-11-05 自 [FollowState.kt] 拆出守 300 硬门；**整段原样平移**：
 * 双 launch / 五个共享闭包变量 / 协程拓扑与声明序不变）。
 *
 * 判定三项 + 点火二源见 [FollowStateObserver] KDoc；本文件只承载逐帧判定本体。
 * [latestMessages] / [generatingState] / [latestPadding] 以 State 对象 `.value` 消费，
 * 与 `by` 委托逐帧读最新语义等价（长活 effect 不得按值捕获）。
 */
internal suspend fun CoroutineScope.followObserverLoop(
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
                    if (ProbeGate.ON) MineLog.w("ChatScroll", "列表手势起 跟随=${followState.following}")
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

                // ── 脱离判据（2026-11-05 二修：补「几何离底」这一路）──────────────────────────
                // 旧版只认 `userDriven && 后向帧`，于是**点按展开**整段漏判：点开思考卡 = 按下即抬，
                // 展开发生在抬手之后 ⇒ userDriven=false ⇒ following 恒真。读位期间 ①② 本就停火（当场
                // 不拽），但**收起那一拍读位结束**、following 仍为 true，下一次 chunk 一来 ①② 立即点火
                // Pin ⇒ 把视口从你正在读的位置拽回底部 = 那一下跳。
                //
                // 正解 = 行业口径（MUI buffer / multica live-end / use-stick-to-bottom）：**按距离判，
                // 不区分位移来源**。判据 = 「底边在带宽之外 **且** 此刻没有东西会把它追平」：
                //   · 流式生成中（未读）⇒ 点火①② 每次 chunk 都会 Pin，底边下一次测量就追平 ⇒ 不算离底；
                //   · 读位中 / 非生成期 ⇒ Pin 被丢弃或根本没有点火源 ⇒ 谁也不会追平 ⇒ 判离底。
                // 手势判据 = DragInteraction **或**手指在屏：嵌套滚动（内层预览吃完手势后把余量交给
                // 父列表）不产生父层 DragInteraction，只看 gestureActive 会永久漏判（N5）。
                // ⚠ touchFlag 排除键盘运动窗：关窗方向 ImeDelta 是自家后向滚动，手指压屏时会误判（D-3）。
                val firstIndex = listState.firstVisibleItemIndex
                val firstOffset = listState.firstVisibleItemScrollOffset
                val pIndex = prevFirstIndex
                val pOffset = prevFirstOffset
                prevFirstIndex = firstIndex
                prevFirstOffset = firstOffset
                val userDriven = gestureActive || (touchFlag.touching && !followState.imeMoving)
                if (followState.following && overhang >= 0f) {
                    // ① 零阈值后向帧：轻微上滑（还没超带宽）也算有意离底
                    val backward = userDriven && pIndex >= 0 && (
                        firstIndex < pIndex || (firstIndex == pIndex && firstOffset < pOffset)
                        )
                    // ② 几何离底：底边在带宽之外，且**此刻没有东西会把它追平**。
                    // 两种"不会追平"的情形：
                    //   · `isReading` —— 读位期间 Pin 被 blocked() 丢弃（展开思考卡正是此类）；
                    //   · `!generating` —— 非生成期根本没有 Pin 点火源（生成结束后展开历史消息）。
                    // 反过来，生成期且不在读 = 流式跟手，Pin 下一次测量就追平，**不算离底**
                    // （否则连续几个大 chunk 各超一帧就会把正常跟手误判成离底）。
                    // 键盘运动窗排除：那段锚线自己会动，由 ImeDelta 前馈独占（D-3）。
                    val pushedOut = overhang > bandPx && !followState.imeMoving &&
                        (followState.isReading || !generatingState.value)
                    if (backward || pushedOut) {
                        followState.following = false
                        if (ProbeGate.ON) {
                            val why = if (pushedOut) "几何" else "后向"
                            MineLog.w("ChatScroll", "脱离[$why] 过冲=${overhang.toInt()}")
                        }
                    }
                }

                if (dragLifted && !listState.isScrollInProgress) {
                    gestureActive = false
                    dragLifted = false
                }
                // 回归：底边回到带宽内 + 已停稳 ⇒ 恢复跟随。**收起思考卡正是走这条**：
                // 收起到「底边重新进入带宽」的那一拍即重新跟，无需用户再下拉。
                // 读位中点收起也照此恢复——收起动作本身就是"读位结束"的表达（用户已不在读）。
                // 但：跟着的手指还没抬起时不恢复（否则会在手指压屏时发 Pin，被 blocked 丢掉后
                // 又立刻恢复，产生一次空转）。
                if (!listState.isScrollInProgress && !followState.following && overhang < bandPx &&
                    !touchFlag.touching
                ) {
                    followState.following = true
                    if (ProbeGate.ON) MineLog.w("ChatScroll", "回归 过冲=${overhang.toInt()}")
                }
                // 生成结束复位只在「用户当下确实贴底」时做：否则读历史的用户在收尾瞬间会被补钉硬拽回底
                if (prevGenerating && !generatingState.value && overhang < bandPx) followState.following = true
                prevGenerating = generatingState.value

                // 读位毕**不补钉**（2026-11-05 用户拍板 B，D4 取消）：收起那拍手指还在屏上，
                // 补 Pin 会把读位期间欠下的整段展开高度一次还清 = 整页瞬跳。
                // 恢复跟随只认「回归判定」（用户自己下拉回到底，见上方 overhang < bandPx 分支）。

                // 点火二源（全部外因，只置电平）。键盘五轮：isScrollInProgress 敌我识别——自家 IME 滚动
                // 不饿 ①；关起动期 ①② 停火（反向拽打架，欠账交静止后平滑 Trim；开方向同向协同）。
                // **③ 反馈环已退役**：逐帧 gap 点火 × 展开动画 = 多枚 Pin 落动画中段 = 「视口传送 + 抖」。
                // **读位电平**：展开/内层读位期间 ①② 全停火（收起/回尾才恢复，不是定时器）。
                val imeHoldFire = followState.imeMoving && followState.imeClosing
                val idle = followState.following && !gestureActive && !followState.isReading &&
                    !(listState.isScrollInProgress && !followState.imeScrolling) && !touchFlag.touching
                var fire = false
                var src = ' '
                // ① parts 真变 = 结构变更（chunk / 换版 / 编辑收口）——仅生成期；非生成期走顶锚下淌。
                if (parts != prevParts) {
                    prevParts = parts
                    if (generatingState.value && idle && !imeHoldFire) { fire = true; src = '①' }
                }
                // ② 渲染提交脉冲（artifact 落地）：与高度变化同拍 → 电平必 pending 在增长那次测量里。
                if (revision != prevRevision) {
                    prevRevision = revision
                    if (generatingState.value && idle && !imeHoldFire) { fire = true; src = '②' }
                }
                if (fire) {
                    // 点火留痕（用户令留观不回收；输出随 ProbeGate 收口）：源号 + 当时底边过冲量。
                    MineLog.w("RichRepro", "点火$src: 过冲=${overhang.toInt()} 跟随=${followState.following}")
                    onPin()
                }
            }
    }
}
