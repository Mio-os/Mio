package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.model.Goal

/**
 * 内核持久化契约（P2·T2.1）：**run 记录**与**会话 inbox 快照**。
 *
 * 边界（方案 §3 P2 / 施工计划 §8）：
 * - 只落「内核拥有的运行态」——runId / session / source / state / turn / step / startedAt，以及待送达输入；
 * - **不落模型输入**（`I` 是消费者闭包，不可序列化）——所以恢复只能"标记中断"，不能自动续跑；
 * - 写口必须**非阻塞**（`trySend` 语义）：磁盘写失败只能记日志，绝不能拖慢/打断生成（同 M0 日志纪律）。
 *
 * 读口只在启动对账用一次（[AgentKernel.recover]）。
 */
interface KernelStore {

    /** 启动时读全量快照；损坏行/文件跳过，不抛。 */
    suspend fun load(): KernelSnapshot

    /** 运行记录变更（覆盖式，按 runId 最后一条为准）。 */
    fun saveRun(record: RunRecord)

    /** 会话 inbox 全量快照（队列很小，覆盖写）。 */
    fun saveInbox(sessionId: String, items: List<PendingInput>)

    /** 会话删除：清掉它的 run 记录与 inbox（可选能力，默认 no-op）。 */
    fun forgetSession(sessionId: String) = Unit

    /** P5：goal 覆盖写（null = 清除）。 */
    fun saveGoal(sessionId: String, goal: Goal?) = Unit

    companion object {
        /** 默认空实现（测试 / 无持久化装配）。 */
        val Noop: KernelStore = object : KernelStore {
            override suspend fun load(): KernelSnapshot = KernelSnapshot(emptyList(), emptyMap(), emptyMap())
            override fun saveRun(record: RunRecord) = Unit
            override fun saveInbox(sessionId: String, items: List<PendingInput>) = Unit
        }
    }
}

/** 启动快照：全部历史 run 记录 + 各会话待送达队列 + 各会话 goal。 */
data class KernelSnapshot(
    val runs: List<RunRecord>,
    val inboxes: Map<String, List<PendingInput>>,
    val goals: Map<String, Goal> = emptyMap(),
)
