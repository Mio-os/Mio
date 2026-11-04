package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

/**
 * 列表交互上报通道（internal，feature 内闭环）：上游组件「报意图/报实测」，滚动执行权独家归
 * [ScrollDirector]（单写者铁律）——组件永不直接碰滚动条。
 *
 * 历史：台账 #31 出生时是**翻面落位原语**（代码块双击翻面砍高度 → LazyList 锚点越界
 * 换位 → 请求列表层把块顶对齐可见顶边 = 一次像素上滚补偿）。二十拍**翻面整体退役**
 * （长按复制取代；方向语义十八拍统一为全顶锚后，翻面的「内容上滚」是最后的例外源）——落位
 * 职责（alignTop / reportBlockTop / trackListTop / WindowY / ShiftContent 指令）全链拆除，
 * 本类现收三条上报，全部围绕「**顶边一格不许动**」（2026-10-29 用户裁定）：
 * - [userReadingIntent]（十八拍）：思考卡**用户点开** → [ScrollCommand.UserReading] → 1.5s 读位窗；
 * - [collapseIntent]：思考框**自动闭合** → [CollapseSlack.arm]，末尾垫高补掉变矮差额；
 * - [reportBubbleHeight]：末条气泡实测高 → 垫高器逐帧跟随（长回收缩前高度即自动退场）。
 */
internal class ListAnchor(
    private val onUserReading: () -> Unit = {},
    private val onCollapse: (Float) -> Unit = {},
    private val onBubbleHeight: (Float) -> Unit = {},
) {

    /**
     * 用户读位意图：思考卡展开/收起等**用户点开**的交互前
     * 上报——用户在读这里，展开期钉底点火停火（[ScrollCommand.UserReading] 落 [FollowState]
     * 读位静默窗）。未接线（弹窗/Preview）时空转零副作用。
     */
    fun userReadingIntent() {
        onUserReading()
    }

    /**
     * 自动收紧意图：思考框**自动闭合**那拍（`Preview` → `Collapsed`，非用户点开）上报。
     * 列表层据此把末条气泡的收缩差额补成高度下限——总高不变 ⇒ LazyList 无 clamp ⇒
     * 框顶与上文历史零位移，闭合视觉只由框内顶锚完成（卡顶钉死、底边向上收）。
     *
     * [selfHeightPx] = 发起闭合那一步**自身**的内容高（即将消失的那段）。列表层用它给下限
     * 加帽子（最多只能比内容高这么多），拦掉「用户手动收起整条展开链时，旧下限把气泡撑空」
     * 那类超出本次闭合的增高；0/未测 = 帽子不生效（旧口径）。
     */
    fun collapseIntent(selfHeightPx: Float = 0f) {
        onCollapse(selfHeightPx)
    }

    /** 末条气泡实测高度（px）上报：垫高器据此把差额补回，正文长回原高时自然退场。 */
    fun reportBubbleHeight(px: Float) {
        onBubbleHeight(px)
    }
}

/** 列表层 provide 一份；未包裹时为 null（@Preview / 弹层内）⇒ 消费方自动空转、零副作用。 */
internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }
