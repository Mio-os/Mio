package com.mine.mio.core.kernel

import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.RunSource

// 内核公开类型：RunId / SessionView 等对外契约（RunSource 住 core:model，供工具面读唤醒源）。

// 一次运行的稳定标识（UUID 字符串）。
@JvmInline
value class RunId(val value: String)

// 会话级状态（兼容视图；新代码优先读 SessionMode / SessionView.isBusy）。
enum class SessionState { IDLE, RUNNING, QUEUED }

// 会话调度状态机（唯一真相）：把「用户停止」「临时维护」「销毁」与「运行/准备」正交拆开。
enum class SessionMode { IDLE, PREPARING, RUNNING, STOPPING, STOPPED, SUSPENDED, DESTROYED }

// 会话进入 STOPPED（冻结自动续跑）的原因。
enum class StopReason { USER_STOP, CRASH_RECOVERED, RECEIPT_COMMIT_FAILED }

// 实时交互入口（runInteractive）的确定性结果。
sealed interface InteractiveResult {
    data class Started(val runId: RunId) : InteractiveResult
    data class Rejected(val reason: RejectReason) : InteractiveResult
}

enum class RejectReason { BUSY, SUSPENDED, DESTROYED, CANCELLED_BY_STOP, NOTHING_TO_RUN }

// 运行级状态（INTERRUPTED = 进程死时未收尾，启动对账补记）。
enum class RunState { RUNNING, COMPLETED, FAILED, CANCELLED, QUEUED, INTERRUPTED, SKIPPED }

// UI 与运行时共用读口：某会话此刻的状态快照。
data class SessionView(
    val sessionId: String,
    val mode: SessionMode = SessionMode.IDLE,
    val stopReason: StopReason? = null,
    val activeRunId: RunId? = null,
    val pendingCount: Int = 0,
    // 在飞回合号（0 = 无在飞）
    val activeTurn: Int = 0,
    // 在飞步号（0 = 尚未进入第一步）
    val activeStep: Int = 0,
    // 在飞 run 的唤醒源（无活跃 run 时为 null）
    val activeSource: RunSource? = null,
) {
    /** UI 与命令门卫唯一共享的忙判据（不再把 STOPPED/邮箱待发误判为忙）。 */
    val isBusy: Boolean get() = mode == SessionMode.PREPARING ||
        mode == SessionMode.RUNNING || mode == SessionMode.STOPPING || mode == SessionMode.SUSPENDED

    /** 是否处于冻结态（允许编辑/重试/删除，但暂停自动续跑延迟任务）。 */
    val isStopped: Boolean get() = mode == SessionMode.STOPPED

    /** 该会话上一轮是否进程中断（等价于 STOPPED + CRASH_RECOVERED）。 */
    val interrupted: Boolean get() = mode == SessionMode.STOPPED && stopReason == StopReason.CRASH_RECOVERED

    /** 兼容状态投影：仅 RUNNING/STOPPING 为 RUNNING，其余回 IDLE（退役假死态 QUEUED）。 */
    val state: SessionState get() = when (mode) {
        SessionMode.RUNNING, SessionMode.STOPPING -> SessionState.RUNNING
        else -> SessionState.IDLE
    }

    /** 兼容字段：待送达延迟项数量（统一邮箱 + 少量非 Send 排队项）。 */
    val queued: Int get() = pendingCount
}

// 单次运行的记录（进程内 + 落盘）。
data class RunRecord(
    val runId: RunId,
    val sessionId: String,
    val source: RunSource,
    val state: RunState,
    val startedAt: Long,
    // 最近一次上报的回合/步（结束保留，供排障与恢复）
    val turn: Int = 0,
    val step: Int = 0,
    // 终局产物：助手消息的 DB id（null = 未收口）
    val resultMessageId: String? = null,
    val failureCode: String? = null,
    // 已为所选待发登记本轮，供启动恢复核对尚未更新的收件箱快照。
    val handoffInputId: String? = null,
)

// 会话在飞态的内核单一真相（run 级回合相位）——UI 只派生不写；内核只管「跑到哪个相位」。
data class KernelLive(
    val runId: RunId,
    // UI 气泡锚（null = 无 UI 锚的程序化轮）
    val replyId: String? = null,
    // 回合相位（T8.1 状态机单一真相：等首字/轮间等待由 UI 从这派生）
    val phase: TurnPhase = TurnPhase.ASSEMBLING,
    // 流程 Run 当前节点名
    val flowNode: String? = null,
    // 瞬态重试事实（null = 不在重试）：UI 在转圈旁显「重试 n/m · 原因」；离开等首字相位即清
    val retry: KernelRetry? = null,
    val output: AgentOutputKind? = null,
    // 当前正在执行的可插拔钩子/阶段活动（null = 无进行中活动）。
    val activity: KernelActivity? = null,
)

// 当前在飞回合内可插拔钩子的实时活动事实。
data class KernelActivity(
    val hookId: String,
    val stage: String,
    val label: String,
)

// 一次瞬态重试：第 attempt 次（上限 maxAttempts）+ 人话原因 + 本次退避时长。
// 只上报事实，文案拼装归 UI（feature:chat）。
data class KernelRetry(
    val attempt: Int,
    val maxAttempts: Int,
    val reason: String,
    val delayMs: Long,
)

// 会话快照（#81 T10.3）：第二消费者中途接入的起手式——状态视图 + 在飞相位 + 时间线一次拿全；
// 热订阅接 wireEvents（seq 单调做接续点），跨进程/重启基线读 core:session 事件日志重建（不另建第二事件真相）。
data class SessionSnapshot(
    val view: SessionView,
    val live: KernelLive?,
    val timeline: List<ChatMessage>,
)
