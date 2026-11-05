package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.ChatMessage

// 跟随回归带宽：底边回到锚线该范围内且停稳 → 恢复跟随；兼作回底 FAB「离底」判定阈值。
//
// **软阈值，不是精确对齐**（2026-11-05 对齐行业：MUI X Chat buffer 默认 150px、multica 120px，
// 按本机密度折算取 24dp ≈ 96px 量级）。旧值 5dp 过敏感：一帧正常的流式增长（fontScale 大时
// 单行就能超 5dp）会被判成「用户离底」而停掉跟随，随后又被回归判定拉回——自造抖动。
// 带宽越紧 ≠ 越精确，只等于越容易误判；它只是容错区，不承担「顶边对齐」职责。
internal val followBand = 24.dp

/**
 * 「贴底跟随」判定态（纯状态，零执行；执行权全归 [ScrollDirector]）。
 *
 * [following] = 「用户当前在底部」的几何真值，写入方仅观察器（脱离/回归/生成结束）与 Director
 * （Position/Jump 落位校准）。**读位不再写 following**——读位是独立的电平（[readingTokens]），
 * 否则会被无条件回归在下一个发射翻回（十九拍现场）。
 */
internal class FollowState {
    var following: Boolean by mutableStateOf(true)
        internal set

    /**
     * IME 运动窗：键盘 inset 变化期间为真。窗内观察器①②停火（补偿由 ImeDelta 前馈独占）；
     * 静止判定循环在步进静默后发平滑 Trim，全静 ~150ms 置假。
     */
    var imeMoving: Boolean by mutableStateOf(false)
        internal set

    /** IME 关起方向：本步 inset 较上步下降（收键盘）时为真；关起动期 ①②④ 停火（反向拽打架）。 */
    var imeClosing: Boolean by mutableStateOf(false)
        internal set

    /** 自家 IME 滚动在飞：观察器 idle 的 isScrollInProgress 敌我识别（自家滚动不饿 ①）。 */
    var imeScrolling: Boolean by mutableStateOf(false)
        internal set

    /** 显式回底/重定位世代：外层每次「用户要求回底」递增，内层预览据此恢复跟尾。 */
    var followEpoch: Int by mutableStateOf(0)
        private set

    fun bumpFollowEpoch() {
        followEpoch++
    }

    /**
     * 会话定位已**真正落位**（批 5）：由 Director 在 Position 执行完后置位，记录效应据此开闸。
     * 旧版发送侧入队即置 ⇒ 记录效应可能用恢复前的位置覆盖 SavedScroll。
     */
    var positioned: Boolean by mutableStateOf(false)
        private set

    fun markPositioned() {
        positioned = true
    }

    fun resetPositioned() {
        positioned = false
    }

    /**
     * 读位电平：用户显式展开（思考链/单步/事件卡/details/摘要）或内层预览后向读位期间，
     * 组件持有的 token 集合。非空 = 用户在读 ⇒ 观察器 ①② 停火、意图④ 不发、Pin/Settle/Trim 丢弃。
     *
     * **不是定时器**：读得久不自动失效；由持有者收起/回尾/组件销毁时下发 [ScrollCommand.ReadingEnd]
     * 才清。Position/Jump 会整体清空（显式换会话/回底优先）。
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
 * 跟随态观察器：消费列表发射帧，只做判定 + 点火，绝不碰滚动条。
 *
 * - **脱离**：手势期（DragInteraction 或手指在屏、且非 IME 运动窗）firstVisibleItem 出现任一
 *   「后向」帧 → following=false。firstVisible 顶部锚定、末尾流式增长完全不动它，天然免疫 chunk 增长；
 *   overhang < 0（Android 12+ stretch 回弹）期间不判。
 * - **回归**：静止 + 已脱离 + overhang < [followBand] → following=true（不门控生成期）。
 * - **生成结束**（true→false）→ 仍贴底才复位（读历史的人不被收尾瞬间硬拽回底）。
 * - **点火二源**（仅生成期，全部外因，只置电平）：① parts 真变 ② [RenderCommitTick] 渲染提交脉冲。
 *   ③ 反馈环（逐帧 gap）已退役——「视口传送 + 抖」主犯。
 * - **读位电平**：用户展开/内层读位期间 ①② 全停火，收起/回尾才恢复（不是 1.5s 定时器）。
 * - **读位毕不归位**（2026-11-05 用户拍板 B）：旧「补一次落底」已删——它会在收起那拍把欠下的
 *   整段展开高度一次性还清 = 整页瞬跳。恢复跟随只走两条路：① 用户自己下拉回到底（回归判定接上）；
 *   ② 仍在跟随区时下一次内容增长自然钉回。
 *
 * ⚠ 铁律：per-layout 发射源只配喂纯读判定；Pin 造不出渲染提交 → 点火环在构造上不存在。
 * 效应体已拆至 [followObserverLoop]（2026-11-05 守 300 硬门，整段平移）。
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
    // State 对象透传（不 `by` 值委托）：长活 effect 闭包必须每帧读最新，按值捕获会冻结首帧。
    val generatingState = rememberUpdatedState(generating)
    val latestMessages = rememberUpdatedState(messages)
    val latestPadding = rememberUpdatedState(bottomPaddingPx)
    val density = LocalDensity.current
    val bandPx = with(density) { followBand.toPx() }

    LaunchedEffect(listState) {
        followObserverLoop(
            listState, followState, latestMessages, generatingState, latestPadding,
            bandPx, touchFlag, renderTick, onPin,
        )
    }
}
