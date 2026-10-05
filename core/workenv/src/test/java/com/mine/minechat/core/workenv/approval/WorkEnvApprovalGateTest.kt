package com.mine.minechat.core.workenv.approval

import com.mine.minechat.core.domain.tool.ToolApprovalDecision
import com.mine.minechat.core.domain.tool.ToolApprovalRequest
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 审批闸门五态（M2方案 §3.5）：挂卡/三选返回/放行记忆直通与键隔离/取消传播撤卡/撤卡后 resolve 静默。
 * 每例新 gate 实例（JUnit5 per-method），无跨例状态。
 */
class WorkEnvApprovalGateTest {

    private val gate = WorkEnvApprovalGate()

    private fun request(id: String, envId: String = "env-1", tool: String = "workenv_shell") =
        ToolApprovalRequest(id, envId, tool, "ls -la", System.currentTimeMillis())

    /** 等挂卡出现（runBlocking 同线程事件循环：yield 让出执行权给 launch 的协程跑到挂起点）。 */
    private suspend fun awaitCard(): ToolApprovalRequest {
        while (gate.pending.first().isEmpty()) yield()
        return gate.pending.first().single()
    }

    @Test
    fun `挂卡等待_ALLOW 判定返回且 finally 撤卡`() = runBlocking {
        var decision: ToolApprovalDecision? = null
        val job = launch { decision = gate.awaitApproval(request("r1")) }
        assertEquals("r1", awaitCard().id) // 队列 = 到达序，队首即弹窗项
        gate.resolve("r1", ToolApprovalDecision.ALLOW)
        job.join()
        assertEquals(ToolApprovalDecision.ALLOW, decision)
        assertTrue(gate.pending.first().isEmpty()) // 判定落地即撤卡
    }

    @Test
    fun `DENY 判定返回拒绝`() = runBlocking {
        var decision: ToolApprovalDecision? = null
        val job = launch { decision = gate.awaitApproval(request("r2")) }
        awaitCard()
        gate.resolve("r2", ToolApprovalDecision.DENY)
        job.join()
        assertEquals(ToolApprovalDecision.DENY, decision)
        assertTrue(gate.pending.first().isEmpty())
    }

    @Test
    fun `ALLOW_PROCESS 记忆放行_同键再请求直通不挂卡`() = runBlocking {
        val first = launch { gate.awaitApproval(request("r3")) }
        awaitCard()
        gate.resolve("r3", ToolApprovalDecision.ALLOW_PROCESS)
        first.join()
        assertTrue(gate.isProcessAllowed("env-1", "workenv_shell"))

        // 同「工作区+工具」再来：直通返回 ALLOW、pending 恒空（withTimeout 兜底，回归时挂死即红）
        var second: ToolApprovalDecision? = null
        withTimeout(2_000) { second = gate.awaitApproval(request("r4")) }
        assertEquals(ToolApprovalDecision.ALLOW, second)
        assertTrue(gate.pending.first().isEmpty())
    }

    @Test
    fun `放行记忆按工作区加工具键隔离_异工具照常挂卡`() = runBlocking {
        val first = launch { gate.awaitApproval(request("k1")) }
        awaitCard()
        gate.resolve("k1", ToolApprovalDecision.ALLOW_PROCESS)
        first.join()

        var decision: ToolApprovalDecision? = null
        val second = launch { decision = gate.awaitApproval(request("k2", tool = "workenv_write_file")) }
        assertEquals("k2", awaitCard().id) // 键不同 = 不放行，仍出卡
        gate.resolve("k2", ToolApprovalDecision.ALLOW)
        second.join()
        assertEquals(ToolApprovalDecision.ALLOW, decision)
        assertFalse(gate.isProcessAllowed("env-1", "workenv_write_file")) // ALLOW 单次不入记忆
    }

    @Test
    fun `取消传播_finally 撤卡_撤卡后 resolve 静默忽略`() = runBlocking {
        val job = launch { gate.awaitApproval(request("r6")) }
        awaitCard()
        job.cancelAndJoin() // 用户停止生成 = 调用链取消 → 挂起点即取消点
        assertTrue(gate.pending.first().isEmpty()) // 弹卡即撤（接口契约）
        gate.resolve("r6", ToolApprovalDecision.ALLOW) // 已撤卡 = 静默忽略不抛
        assertTrue(gate.pending.first().isEmpty())
    }
}
