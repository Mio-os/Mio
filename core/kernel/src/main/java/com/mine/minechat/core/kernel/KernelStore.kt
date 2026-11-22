package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.model.Goal

// 内核持久化契约：给宿主提供 run 记录与 inbox/goal 快照的落盘读写口（启动对账用）。
interface KernelStore {

    // 启动时读全量快照；损坏行/文件跳过，不抛。
    suspend fun load(): KernelSnapshot

    // 运行记录变更（覆盖式，按 runId 最后一条为准）。
    fun saveRun(record: RunRecord)

    // 主库实现将终态与最终回复保存到同一事务，返回时可以发布终态。
    suspend fun commitTerminal(record: RunRecord, reply: (suspend () -> Unit)?) {
        reply?.invoke()
        saveRun(record)
    }

    // 会话 inbox 全量快照（覆盖写）。
    fun saveInbox(sessionId: String, items: List<PendingInput>)

    // 会话删除：清掉它的 run 记录与 inbox（可选能力，默认 no-op）。
    fun forgetSession(sessionId: String) = Unit

    // goal 覆盖写（null = 清除）。
    fun saveGoal(sessionId: String, goal: Goal?) = Unit

    companion object {
        // 默认空实现（测试 / 无持久化装配）。
        val Noop: KernelStore = object : KernelStore {
            override suspend fun load(): KernelSnapshot = KernelSnapshot(emptyList(), emptyMap(), emptyMap())
            override fun saveRun(record: RunRecord) = Unit
            override fun saveInbox(sessionId: String, items: List<PendingInput>) = Unit
        }
    }
}

// 启动快照：全部历史 run 记录 + 各会话待送达队列 + 各会话 goal。
data class KernelSnapshot(
    val runs: List<RunRecord>,
    val inboxes: Map<String, List<PendingInput>>,
    val goals: Map<String, Goal> = emptyMap(),
)
