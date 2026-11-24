package com.mine.mio.core.kernel

import com.mine.mio.core.agent.SessionInbox
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.domain.tool.GoalAccess
import kotlinx.coroutines.flow.StateFlow

// 内核对外接口：UI/运行时与外部事件源只通过它提交实时/延迟任务、控制启停与维护、观察状态快照。
// 内核不执行业务代码：请求是数据，执行体由宿主装配期注入 TurnExecutor。
interface KernelApi {

    /**
     * 实时交互入口（唯一能解除 STOPPED 冻结态的通道）：
     * 占槽(PREPARING) → 若旧轮正在 STOPPING 则等待退净 → 执行 prepare → 未被二次停止则立即启动。
     */
    suspend fun runInteractive(
        sessionId: String,
        token: String,
        prepare: suspend () -> TurnRequest?,
    ): InteractiveResult

    /** 抢占空闲直跑（仅 IDLE 且未停止/未维护/未占槽时立即启动，绝不入队）。 */
    fun tryStartIfIdle(request: TurnRequest): RunId?

    /** 通用提交（延迟任务/外部事件/低层直投；忙或已停止时进入统一邮箱或非 Send 队列，不解除硬停止态）。 */
    fun submit(request: TurnRequest): RunId

    /** 停止单次运行（在途取消协程；邮箱/队列中则摘除并标 CANCELLED）。 */
    fun cancel(runId: RunId): Boolean

    /** 取消在飞 run（程序化取消，不置用户停止态）。 */
    fun cancelSession(sessionId: String): RunId?

    /** 用户主动停止会话：取消在飞 + 撤销预约/交接 + 置 STOPPED(USER_STOP) 冻结自动续跑。 */
    fun stopSession(sessionId: String): RunId?

    /** 显式解除 STOPPED 冻结态并尝试恢复消费邮箱。 */
    fun resumeSession(sessionId: String)

    /** 停止当前 run 并在退净后无缝直启指定待发项。 */
    fun interruptAndRunPending(sessionId: String, expectedRunId: RunId, pendingId: String): Boolean

    /** 临时维护态（切工作区/改目录）：停并等退净 → 执行 block → finally 必还原先前模式，可选清陈旧绑定项。 */
    suspend fun withSessionSuspended(
        sessionIds: Set<String>,
        staleBindingFilter: ((String) -> String?)? = null,
        block: suspend () -> Unit,
    )

    /** 原子销毁会话集合：停并等全部活跃 run 退净 → 执行清理回调 → 回收内核全部内存与持久化状态。 */
    suspend fun destroySessions(sessionIds: Set<String>, afterStopped: suspend () -> Unit = {})

    fun observe(sessionId: String): StateFlow<SessionView>

    /** 等某次运行走到终局。 */
    suspend fun await(runId: RunId)

    /** 会话级统一待送达邮箱（Steer / 排队用户输入 / 子代理回执 / 后台回投）。 */
    fun inboxFor(sessionId: String): SessionInbox

    fun runs(): List<RunRecord>
    fun getRun(runId: RunId): RunRecord? = runs().firstOrNull { it.runId == runId }
    suspend fun awaitRun(runId: RunId): RunRecord? {
        await(runId)
        return getRun(runId)
    }

    /** 立即遗忘会话（非挂起清场；推荐优先使用 destroySessions）。 */
    fun forget(sessionId: String)

    /** 该会话的 goal 读写口（工具与收口续跑共用）。 */
    fun goalFor(sessionId: String): GoalAccess
}
