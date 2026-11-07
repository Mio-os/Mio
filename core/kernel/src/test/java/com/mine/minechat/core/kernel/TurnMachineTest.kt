package com.mine.minechat.core.kernel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 回合相位状态机单测：转移表穷举 + 完整回合走查 + FLOW 重臂 + 非法事实不转移。
class TurnMachineTest {

    // 合法转移表（与 TurnMachine.TRANSITIONS 对拍；改表必改这里）
    private val legal: Map<TurnPhase, Set<TurnPhase>> = mapOf(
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

    @Test
    fun `转移表穷举：合法逐对可走，非法逐对拒绝`() {
        TurnPhase.entries.forEach { from ->
            val targets = legal.getValue(from)
            TurnPhase.entries.forEach { to ->
                assertEquals(
                    targets.contains(to),
                    TurnMachine.canTransitionTo(from, to),
                    "$from → $to 判定与表不符",
                )
            }
        }
    }

    @Test
    fun `完整回合：组装→请求→流→工具→轮间→下一轮→收口`() {
        val m = TurnMachine()
        assertEquals(TurnPhase.ASSEMBLING, m.phase)
        assertTrue(m.onStepStart())
        assertEquals(TurnPhase.AWAITING_FIRST, m.phase)
        assertTrue(m.onFirstToken())
        assertEquals(TurnPhase.STREAMING, m.phase)
        assertTrue(m.onTools())
        assertEquals(TurnPhase.TOOL_EXECUTING, m.phase)
        assertTrue(m.onRoundAwaiting())
        assertEquals(TurnPhase.AWAITING_ROUND, m.phase)
        assertTrue(m.onStepStart())
        assertEquals(TurnPhase.AWAITING_FIRST, m.phase, "下一轮请求在途")
        assertTrue(m.onFirstToken())
        assertEquals(TurnPhase.STREAMING, m.phase)
        assertTrue(m.onCompleted())
        assertEquals(TurnPhase.COMPLETED, m.phase)
    }

    @Test
    fun `FLOW 重臂：终态后新回合回 ASSEMBLING`() {
        val m = TurnMachine()
        m.onStepStart(); m.onFirstToken(); m.onCompleted()
        assertEquals(TurnPhase.COMPLETED, m.phase)
        assertTrue(m.onTurnStart(), "终态可重臂")
        assertEquals(TurnPhase.ASSEMBLING, m.phase)
        assertTrue(m.onStepStart())
        assertEquals(TurnPhase.AWAITING_FIRST, m.phase)
    }

    @Test
    fun `失败重臂：FAILED 后新回合回 ASSEMBLING`() {
        val m = TurnMachine()
        m.onStepStart(); m.onFailed()
        assertEquals(TurnPhase.FAILED, m.phase)
        assertTrue(m.onTurnStart())
        assertEquals(TurnPhase.ASSEMBLING, m.phase)
    }

    @Test
    fun `非法事实不转移且返回 false`() {
        val m = TurnMachine()
        m.onStepStart(); m.onFirstToken()
        // STREAMING 上直接报轮间（端口契约违规）：保持原相位
        assertFalse(m.onRoundAwaiting())
        assertEquals(TurnPhase.STREAMING, m.phase)
        // 终态后的事实（重臂除外）一律拒绝
        m.onCompleted()
        assertFalse(m.onFirstToken())
        assertFalse(m.onStepStart())
        assertEquals(TurnPhase.COMPLETED, m.phase)
    }

    @Test
    fun `自指事实返回 false 不转移`() {
        val m = TurnMachine()
        assertFalse(m.onTurnStart(), "初始即 ASSEMBLING，重复开局是自指")
        assertEquals(TurnPhase.ASSEMBLING, m.phase)
        m.onStepStart()
        assertFalse(m.onStepStart())
        assertEquals(TurnPhase.AWAITING_FIRST, m.phase)
    }

    @Test
    fun `工具执行中失败：TOOL_EXECUTING 直达 FAILED`() {
        val m = TurnMachine()
        m.onStepStart(); m.onTools()
        assertTrue(m.onFailed())
        assertEquals(TurnPhase.FAILED, m.phase)
    }

    @Test
    fun `步 0 插话回退收段：ASSEMBLING 直达 COMPLETED`() {
        val m = TurnMachine()
        assertTrue(m.onCompleted())
        assertEquals(TurnPhase.COMPLETED, m.phase)
    }
}
