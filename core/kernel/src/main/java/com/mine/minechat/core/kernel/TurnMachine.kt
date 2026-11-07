package com.mine.minechat.core.kernel

// 回合相位枚举：KernelLive 相位的单一真相——UI 的等首字/轮间等待从这派生，散装布尔已退役。
enum class TurnPhase {
    // 回合组装中（run 开跑到首个步请求前；FLOW 场景 = 节点协作装配段）
    ASSEMBLING,
    // 本轮请求在途、尚无内容
    AWAITING_FIRST,
    // 本轮已有内容增量
    STREAMING,
    // 工具批执行中
    TOOL_EXECUTING,
    // 工具回填完、下一轮请求在途
    AWAITING_ROUND,
    // 终态：回合正常收口
    COMPLETED,
    // 终态：回合失败
    FAILED,
}

// 回合相位状态机：合法转移表单一权威；事实驱动 = AgentLoopListener 回调（RunProgress）。
// 非法事实不转移（保持上一合法相位）——上报口纪律不抛；取消不经相位（run 级终局清在飞态）。
class TurnMachine(initial: TurnPhase = TurnPhase.ASSEMBLING) {

    var phase: TurnPhase = initial
        private set

    // 新回合开始（onTurnStart）：任意相位回 ASSEMBLING——FLOW 一 run 多回合，终态可重臂。
    fun onTurnStart() = move(TurnPhase.ASSEMBLING)

    // 步请求在途（onStepStart）
    fun onStepStart() = move(TurnPhase.AWAITING_FIRST)

    // 本轮首个内容增量（onFirstToken）
    fun onFirstToken() = move(TurnPhase.STREAMING)

    // 工具批开跑（onTools）
    fun onTools() = move(TurnPhase.TOOL_EXECUTING)

    // 工具批回填完（onRoundAwaiting）
    fun onRoundAwaiting() = move(TurnPhase.AWAITING_ROUND)

    // 回合正常收口（onCompleted）
    fun onCompleted() = move(TurnPhase.COMPLETED)

    // 回合失败（onTurnFailed）
    fun onFailed() = move(TurnPhase.FAILED)

    // 转移尝试：自指或非法返回 false（消费方据此免重发布）。
    private fun move(target: TurnPhase): Boolean {
        if (target == phase || !canTransitionTo(phase, target)) return false
        phase = target
        return true
    }

    companion object {
        // 合法转移表（单一权威；穷举单测锁死）。
        private val TRANSITIONS: Map<TurnPhase, Set<TurnPhase>> = mapOf(
            TurnPhase.ASSEMBLING to setOf(TurnPhase.AWAITING_FIRST, TurnPhase.COMPLETED, TurnPhase.FAILED),
            TurnPhase.AWAITING_FIRST to setOf(
                TurnPhase.STREAMING, TurnPhase.TOOL_EXECUTING, TurnPhase.COMPLETED, TurnPhase.FAILED,
            ),
            TurnPhase.STREAMING to setOf(
                TurnPhase.AWAITING_FIRST, TurnPhase.TOOL_EXECUTING, TurnPhase.COMPLETED, TurnPhase.FAILED,
            ),
            TurnPhase.TOOL_EXECUTING to setOf(TurnPhase.AWAITING_ROUND, TurnPhase.FAILED),
            TurnPhase.AWAITING_ROUND to setOf(TurnPhase.AWAITING_FIRST, TurnPhase.COMPLETED, TurnPhase.FAILED),
            TurnPhase.COMPLETED to setOf(TurnPhase.ASSEMBLING),
            TurnPhase.FAILED to setOf(TurnPhase.ASSEMBLING),
        )

        fun canTransitionTo(from: TurnPhase, to: TurnPhase): Boolean = to in (TRANSITIONS[from] ?: emptySet())
    }
}
