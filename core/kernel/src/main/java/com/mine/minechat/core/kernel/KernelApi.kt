package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.SessionInbox
import com.mine.minechat.core.agent.TurnExecutor
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.tool.GoalAccess
import kotlinx.coroutines.flow.StateFlow

// 内核对外接口：UI 与外部事件源只用它——submit 投递运行、cancel 停止、observe 订阅状态快照。
// 内核不执行代码：请求是数据，执行体由宿主装配期注入 TurnExecutor。
interface KernelApi {

    fun submit(request: TurnRequest): RunId

    // @return true = 确实停掉了一个在飞或被取消的排队项
    fun cancel(runId: RunId): Boolean

    // @return 被取消的 run（在飞的那个；排队项一并清掉）
    fun cancelSession(sessionId: String): RunId?

    fun observe(sessionId: String): StateFlow<SessionView>

    // 等某次运行走到终局（会话删除须等生成收尾后再删行）。
    suspend fun await(runId: RunId)

    // 会话级待送达队列：管「下一轮要发的用户消息」，按会话常驻（撤回有权威状态）。
    fun inboxFor(sessionId: String): SessionInbox

    // 进程内全部在飞/排队的 run（排障与落盘用）。
    fun runs(): List<RunRecord>
    fun getRun(runId: RunId): RunRecord? = runs().firstOrNull { it.runId == runId }
    suspend fun awaitRun(runId: RunId): RunRecord? {
        await(runId)
        return getRun(runId)
    }

    // 会话删除：清掉该会话的运行记录与待送达队列；在飞 run 不在这里取消。
    fun forget(sessionId: String)

    // 该会话的 goal 读写口（工具与收口续跑共用）。
    fun goalFor(sessionId: String): GoalAccess
}
