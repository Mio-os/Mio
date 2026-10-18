package com.mine.minechat.feature.chat.message

/**
 * 滚动指令集（意图，不含执行）。全列表一律经 [ScrollDirector.send] 排队。
 * 2026-10-18 十七拍 B批拆包（lineGate 300 硬门）：自 [ScrollDirector.kt] 整段机械平移，零语义改动。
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

    /** 运动窗相对补偿专线（键盘高度增量）：仅跟随中生效；脱离阅读直接丢弃。 */
    data class ImeDelta(val px: Float) : ScrollCommand

    /** 关窗动期流式增长相对补偿（键盘七轮）：长了多少即时多滚多少。 */
    data class ImeGrowth(val px: Float) : ScrollCommand

    /** 键盘运动窗残差平滑修剪（键盘四轮）：静止后触发、50ms 摊开；每窗至多一发（钳位后残差≈0）。 */
    data class Trim(val px: Float) : ScrollCommand

    /** 翻面落位（显式，不受 following 闸）：内容下移 [contentShiftPx] 使被翻块顶回可见顶边，一次到位。 */
    data class ShiftContent(val contentShiftPx: Float) : ScrollCommand

    /**
     * 用户读位意图（显式，不受 following 闸——它**置** following）：思考卡展开/收起等用户点开的
     * 高度变化前下发。语义 = 用户在读这里——后续增长不得点火钉底传送（十七拍：生成期展开思考卡
     * ⇒ 反馈环③把视口传送到底部「往上弹抖」的真凶；[FollowStateObserver] 三源全过 following 闸，
     * 一旗即静默）。落位交给 LazyList 顶锚默认语义（卡顶纹丝不动、内容下推）。
     */
    data object UserReading : ScrollCommand
}
