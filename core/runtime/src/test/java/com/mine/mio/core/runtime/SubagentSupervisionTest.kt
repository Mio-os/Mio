package com.mine.mio.core.runtime

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// 子代理持久化快照冷启动 lost 对账（T11）与无进展停滞指数退避监控（T12）单测。
class SubagentSupervisionTest {

    @Test
    fun `cold start marks stale running snapshots as lost and is idempotent`(@TempDir temp: File) = runBlocking {
        var now = 1_000L
        val oldProcess = SubagentSnapshotStore(dir = temp, processInstanceId = "proc-old", clock = { now })
        oldProcess.markRunning("child-crashed", "parent-1", "编译检查")
        oldProcess.markRunning("child-done", "parent-1", "已完成任务")
        oldProcess.markTerminal("child-done", SubagentSnapshotStore.STATUS_COMPLETED)
        File(temp, "corrupt.json").writeText("{not-json")

        now = 5_000L
        val newProcess = SubagentSnapshotStore(dir = temp, processInstanceId = "proc-new", clock = { now })
        newProcess.markRunning("child-live", "parent-1", "新进程任务")

        val notices = mutableListOf<String>()
        val firstLost = newProcess.reconcileLostOnStartup { snap ->
            notices += SubagentSnapshotStore.formatLostNotice(snap)
        }
        assertEquals(listOf("child-crashed"), firstLost.map { it.agentId })
        assertEquals(SubagentSnapshotStore.STATUS_LOST, newProcess.get("child-crashed")?.status)
        assertEquals(SubagentSnapshotStore.STATUS_COMPLETED, newProcess.get("child-done")?.status)
        assertEquals(SubagentSnapshotStore.STATUS_RUNNING, newProcess.get("child-live")?.status)
        assertEquals(1, notices.size)
        assertTrue(notices.single().contains("child-crashed"))
        assertTrue(notices.single().contains("lost"))

        // 再次冷启对账幂等，不重复报警
        val secondLost = newProcess.reconcileLostOnStartup()
        assertTrue(secondLost.isEmpty())
    }

    @Test
    fun `stall monitor uses exponential backoff, pauses during approval, and resets on progress`() = runBlocking {
        val minute = 60_000L
        var now = 0L
        var running = true
        var awaitingApproval = false
        val reports = mutableListOf<SubagentStallReport>()

        val monitor = SubagentStallMonitor(
            initialThresholdMs = 15 * minute,
            maxThresholdMs = 240 * minute,
            clock = { now },
            isStillRunning = { running },
            isAwaitingApproval = { _, _ -> awaitingApproval },
            onStallReport = { reports += it },
        )

        monitor.register("sub-1", "parent-1", "长跑任务")
        monitor.recordProgress("sub-1", activeTool = "workenv_shell")

        // 14 分钟：未达阈值
        now = 14 * minute
        assertTrue(monitor.checkOnce().isEmpty())

        // 15 分钟：第 1 次提醒
        now = 15 * minute
        monitor.checkOnce()
        assertEquals(1, reports.size)
        assertEquals(1, reports.last().reportIndex)
        assertEquals("workenv_shell", reports.last().activeTool)
        assertTrue(reports.last().formatText().contains("workenv_shell"))

        // 退避到 30 分钟：44 分钟时不触发，45 分钟时第 2 次提醒
        now = 44 * minute
        assertTrue(monitor.checkOnce().isEmpty())
        now = 45 * minute
        monitor.checkOnce()
        assertEquals(2, reports.size)

        // 退避到 60 分钟：105 分钟时第 3 次提醒
        now = 105 * minute
        monitor.checkOnce()
        assertEquals(3, reports.size)

        // 审批等待期间暂停计时：暂停 3 小时不触发第 4 次提醒
        awaitingApproval = true
        now = 106 * minute
        monitor.checkOnce()
        now = 286 * minute
        assertTrue(monitor.checkOnce().isEmpty(), "审批等待期间必须暂停停滞计时")

        // 审批结束后恢复（暂停时长 287 - 106 = 181m），累计活跃停滞仍为 106m（距离 105+120=225m 差 119m）
        awaitingApproval = false
        now = 287 * minute
        assertTrue(monitor.checkOnce().isEmpty())
        now = 287 * minute + 119 * minute
        monitor.checkOnce()
        assertEquals(4, reports.size)

        // 有新进展：清零退避，重新从 15 分钟起算
        monitor.recordProgress("sub-1", activeTool = null)
        now += 14 * minute
        assertTrue(monitor.checkOnce().isEmpty())
        now += 1 * minute
        monitor.checkOnce()
        assertEquals(5, reports.size)
        assertEquals(1, reports.last().reportIndex)

        // 已停止子代理不触发提醒
        running = false
        now += 120 * minute
        assertTrue(monitor.checkOnce().isEmpty())
    }
}
