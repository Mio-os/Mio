package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

/**
 * 列表交互上报通道（internal，feature 内闭环）：上游组件「报交互意图」，滚动执行权独家归
 * [ScrollDirector]（单写者铁律）——组件永不直接碰滚动条。
 *
 * 历史：2026-10-09 台账 #31 出生时是**翻面落位原语**（代码块双击翻面砍高度 → LazyList 锚点越界
 * 换位 → 请求列表层把块顶对齐可见顶边 = 一次像素上滚补偿）。2026-10-18 二十拍**翻面整体退役**
 * （长按复制取代；方向语义十八拍统一为全顶锚后，翻面的「内容上滚」是最后的例外源）——落位
 * 职责（alignTop / reportBlockTop / trackListTop / WindowY / ShiftContent 指令）全链拆除，
 * 本类只剩**用户读位意图上报**（十八拍：思考卡点开 → [UserReading] 指令 → 观察器①②停火窗）。
 * 类名保留（改名另案）：现语义 = 「列表锚定用户阅读位」的上报口。
 */
internal class ListAnchor(private val onUserReading: () -> Unit = {}) {

    /**
     * 用户读位意图（十七拍 2026-10-18 / 十八拍改静默窗）：思考卡展开/收起等**用户点开**的交互前
     * 上报——用户在读这里，展开期钉底点火停火（[ScrollCommand.UserReading] 落 [FollowState]
     * 读位静默窗）。未接线（弹窗/Preview）时空转零副作用。
     */
    fun userReadingIntent() {
        onUserReading()
    }
}

/** 列表层 provide 一份；未包裹时为 null（@Preview / 弹层内）⇒ 消费方自动空转、零副作用。 */
internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }
