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

    /** 末条气泡每帧实测高度（未经下限抬高的真实内容高度）。 */
    fun onBubbleHeight(px: Float) {
        lastHeightPx = px
    }

    /**
     * 起手（思考框**自动闭合**那拍、翻状态之前调用）：以「上一帧实测高」为高度下限。
     * 此时收缩尚未发生，取到的正是闭合前的值；无实测（首帧/弹窗内）则静默不设限。
     */
    fun arm() {
        if (lastHeightPx <= 0f) return
        floorPx = lastHeightPx
    }

    /** 末条气泡换代（新消息 / 换会话）：硬复位，旧下限不得串到新气泡上。 */
    fun reset() {
        floorPx = 0f
    }
}

/**
 * 气泡高度下限修饰符：[floorPx] > 0 时，本节点报告的高度取 `max(内容高, floorPx)`，
 * 内容靠上摆放、多出来的部分留在底部（透明）。
 *
 * **必须在同一次测量里解决**：`layout` 内直接 `max(...)` 报告，不经过任何 state 回写，
 * 因此不存在「本帧量到差额、下一帧才补上」的那一帧滞后。
 * 内容长过下限后 `max` 自然取内容高 ⇒ 下限失效（闭合差额已被正文原价赎回）。
 */
internal fun Modifier.bubbleHeightFloor(floorPx: () -> Float): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val floor = floorPx()
    val h = if (floor > 0f) maxOf(placeable.height, floor.toInt()) else placeable.height
    layout(placeable.width, h) { placeable.place(0, 0) }
}
