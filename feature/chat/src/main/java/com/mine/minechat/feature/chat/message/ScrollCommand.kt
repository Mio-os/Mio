package com.mine.minechat.feature.chat.message

/**
 * 滚动指令集（意图，不含执行）。全列表一律经 [ScrollDirector.send] 排队。
 * 十七拍 B批拆包（lineGate 300 硬门）：自 [ScrollDirector.kt] 整段机械平移，零语义改动；
 * 二十拍 ShiftContent（翻面落位）随代码块翻面退役删除——现十指令。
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
     * 生成中逐字钉底：观察器按**外因**点火（① chunk 到达 ② 渲染提交脉冲；③ 反馈环已退役
     * 十八拍，见 [FollowStateObserver] KDoc），过闸同 Settle。
     * 执行 = **合流异步 requestScrollToItem**（与增长同一次测量原子落地：零下垂零闪烁、
     * 无在飞状态手势零阻拦）；[ScrollDirector.send] 对其电平去重（第二保险）。
     * ⚠ 重点教训：同步强制重测 Pin × per-layout 点火 = 活锁 ANR；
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

    /**
     * 底部栏高度差预滚（二十一拍·批 2）：Todo/排队/附件条/Composer 改变 `contentPadding.bottom`
     * ⇒ 锚线移动。调用方已把 **IME 分量剥掉**（键盘那段由 [ImeDelta] 独占），这里的 px 只是
     * 「底栏自身高度差」。过 blocked 闸：脱离/触摸/滚动/读位一律丢弃。
     */
    data class BottomInsetDelta(val px: Float) : ScrollCommand

    /**
     * 读位开始（显式用户意图，不受 following/blocked 闸）：思考链/单步/事件卡/details/摘要展开，
     * 或内层预览出现后向读位时下发。[token] 由组件持有并原样回传 [ReadingEnd]。
     * 执行 = 加入 [FollowState.readingTokens]；非空期间观察器①②停火、意图④不发、Pin/Settle/Trim 丢弃。
     * 这是**电平**不是定时器：读得久不会自动恢复跟随。
     */
    data class ReadingStart(val token: Any) : ScrollCommand

    /** 读位结束：按 token 幂等移除；会话重定位/回底已清空时无副作用。 */
    data class ReadingEnd(val token: Any) : ScrollCommand
}
