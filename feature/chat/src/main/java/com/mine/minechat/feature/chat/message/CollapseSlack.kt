package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

/**
 * 收缩保底高度——「思考框闭合期间，顶边一格都不许动」的物理承载（2026-10-29 用户令）。
 *
 * **病根**：列表是底锚语义（正文底边钉在锚线）。思考框自动闭合时末条气泡变矮 δ，
 * LazyList 会把 `scrollPosition` 夹回新的 max（`LazyListMeasureKt` 的 clamp 分支）——
 * **这一步与我们的 Pin 无关，库自己就做了**，物理含义 = 内容整体**往下挪 δ**
 * ⇒ 框顶连同上方全部历史一起下沉，用户目视定性为「窗口在弹动」。
 * 因此「停火 Pin」挡不住，必须在**总高**上做文章。
 *
 * **解法**：给末条气泡一个**高度下限**——闭合前多高，闭合期间就仍然报多高。
 * 气泡内容真实变矮，但布局节点报告的高度不变 ⇒ 内容总高不变 ⇒ 库无 clamp ⇒ 顶点零位移。
 * 空出来的那段在气泡底部（外层 Column 无背景，透明），随后被流式正文长回来**原价赎回**：
 * 内容一旦长回保底值（或超过），`max(保底, 实测)` 自然取实测 ⇒ 保底自动失效，无需任何定时器。
 *
 * **为什么不用「末尾垫高」型实现**：那种写法要等本帧测量完成才知道差额，下一帧才生效——
 * 一帧的滞后在最坏情况下仍是 ~20px 的抖动，等于把「大幅下坠」换成「小幅哆嗦」。
 * 高度下限住在**同一次测量**里（[layout] 内直接比大小），零滞后、零状态回写。
 *
 * 用户要的「从底部向上闭合、顶部不动」是它的直接产物：框底边上抬 δ，δ 落在气泡底部的
 * 透明区里，随正文长回来自然消失。
 *
 * **取样口径（2026-11-04 收窄）**：下限**不再无条件冻结整条气泡高**，只补「本次自动闭合
 * 自己的收缩差额」——见 [slackPx]。旧口径（floor = 闭合前气泡实测高）在「气泡另有更粗的增高
 * 来源」时会失效：用户先把 20+ 步思考链手动展开（气泡 ~2000px），期间某个尾步刚好 Preview→
 * Collapsed 起手 ⇒ 下限被定格在 2000px；用户随后点「收起」把链收掉（内容只剩 ~400px），
 * 气泡仍报 2000px ⇒ 底部悬 1600px 透明空洞，末尾转圈被顶到最远（真机用户报送的现象）。
 * 差额口径下 `min(floor, 内容高 + slack)` 让「超出本次闭合能解释的部分」一律不许撑 ⇒
 * 空洞上限 = 一次预览区的高度（≤100dp 钳制 + 行高），不再是整条气泡高。
 */
@Stable
internal class CollapseSlack {

    /** 末条气泡最近一次实测高度（px）：闭合起手时它就是「闭合前高度」的取样源。 */
    private var lastHeightPx = 0f

    /**
     * 末条气泡的高度下限（px）；0 = 无下限（常态：布局按内容自然高度）。
     * 闭合起手时定格为闭合前高度；内容长回该值后自动失效（见 [bubbleHeightFloor]）。
     */
    var floorPx by mutableFloatStateOf(0f)
        private set

    /**
     * 本次起手要补的**收缩差额**（px）= 发起自动闭合那个思考步骤自报的自身高度。
     * 它给下限加一道「最多只能比内容高这么多」的帽子：实测内容一旦缩到 `floor - slack` 以下，
     * 说明这次收缩远超本次闭合能解释的量（用户手动收起了整条链等），多余的下限一律不认。
     * 0 = 未取到差额 ⇒ 帽子不生效（退回旧口径，保底照旧不给新行为）。
     */
    var slackPx by mutableFloatStateOf(0f)
        private set

    /** 末条气泡每帧实测高度（未经下限抬高的真实内容高度）。 */
    fun onBubbleHeight(px: Float) {
        lastHeightPx = px
    }

    /**
     * 起手（思考框**自动闭合**那拍、翻状态之前调用）：以「上一帧实测高」为高度下限。
     * 此时收缩尚未发生，取到的正是闭合前的值；无实测（首帧/弹窗内）则静默不设限。
     *
     * [slack] = 发起收缩那一步自报的自身高度（≈ 即将消失的高度）。不传/传 0 时帽子不生效，
     * 行为与旧口径逐字一致（缺测量数据的路径不引入新行为）。
     */
    fun arm(slack: Float = 0f) {
        if (lastHeightPx <= 0f) return
        slackPx = slack.coerceAtLeast(0f)
        floorPx = lastHeightPx
    }

    /** 末条气泡换代（新消息 / 换会话）：硬复位，旧下限不得串到新气泡上。 */
    fun reset() {
        floorPx = 0f
        slackPx = 0f
    }
}

/**
 * 气泡高度下限修饰符：[floorPx] > 0 时，本节点报告的高度取 `max(内容高, 有效下限)`，
 * 内容靠上摆放、多出来的部分留在底部（透明）。
 *
 * **有效下限 = `min(floor, 内容高 + slack)`**（slack 见 [CollapseSlack.slackPx]）：下限只允许
 * 比内容多出「本次自动闭合自报的那点差额」，超出部分不认——否则用户手动收起展开中的整条思考链
 * 时，下限会拿一条早就过期的「闭合前气泡高」把气泡撑出一大片空白（见 [CollapseSlack] KDoc）。
 *
 * **必须在同一次测量里解决**：`layout` 内直接比大小并报告，不经过任何 state 回写，
 * 因此不存在「本帧量到差额、下一帧才补上」的那一帧滞后。
 * 内容长过下限后 `max` 自然取内容高 ⇒ 下限失效（闭合差额已被正文原价赎回）。
 */
internal fun Modifier.bubbleHeightFloor(floorPx: () -> Float, slackPx: () -> Float): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val floor = floorPx()
        val h = if (floor > 0f) {
            val slack = slackPx()
            // slack <= 0 = 未取到差额 ⇒ 帽子不生效（旧口径逐字保留）
            val effective = if (slack > 0f) minOf(floor, placeable.height + slack) else floor
            maxOf(placeable.height, effective.toInt())
        } else {
            placeable.height
        }
        layout(placeable.width, h) { placeable.place(0, 0) }
    }
