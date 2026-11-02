package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoop
import com.mine.minechat.core.agent.AgentLoopListener
import kotlinx.coroutines.flow.StateFlow

/**
 * 内核对外接口（P1·T1.2）——**只有三个动词**，UI 与外部事件源都只用它：
 *
 * | 动词 | 语义 |
 * |---|---|
 * | [submit] | 投递一次运行，**立即返回 [RunId]**（不返回 Future/句柄）；同会话串行、跨会话并行 |
 * | [cancel] / [cancelSession] | 停止某个 run / 某会话在飞的 run；headless 下同样可用 |
 * | [observe] | 订阅某会话的状态快照（conflate，不是事件流） |
 *
 * 纪律：实现方不得把"执行"暴露成可 await 的对象——那会让调用方重新拥有时间轴。
 */
interface KernelApi<I> {

    fun submit(request: RunRequest<I>): RunId

    /** @return true = 确实停掉了一个在飞或被取消的排队项；false = 未知/已结束 */
    fun cancel(runId: RunId): Boolean

    /** @return 被取消的 run（在飞的那个；排队项一并清掉） */
    fun cancelSession(sessionId: String): RunId?

    fun observe(sessionId: String): StateFlow<SessionView>

    /**
     * 等某次运行走到终局（完成 / 失败 / 取消）。
     *
     * 为什么需要它：会话删除必须**等生成真的收尾**再删行（取消分支要走 `NonCancellable` 半截落库，
     * 不等就跑完会撞 FK）。内核拥有 job 之后，这个等待口必须由内核提供，否则调用方只能拿 Job。
     */
    suspend fun await(runId: RunId)

    /**
     * 会话级**待送达队列**（甲-1：消息权上提到内核；2026-11-02 二拍：插话与排队合一）。
     *
     * 与 run 队列的区别：run 队列管「一次运行」，这里管「下一轮要发的用户消息」。
     * 队列按会话常驻——**不随单轮循环死亡**，因此撤回有权威状态（还在队列 = 可撤 / 已送达 = 不可撤）。
     * 消费者只有一个：宿主在本轮收口后 [com.mine.minechat.core.agent.SessionInbox.takeNext] 逐条送达。
     */
    fun inboxFor(sessionId: String): com.mine.minechat.core.agent.SessionInbox

    /** 进程内全部在飞/排队的 run（排障与 P2 落盘用）。 */
    fun runs(): List<RunRecord>

    /**
     * 会话删除：清掉该会话的运行记录与待送达队列（P2）。
     * 在飞 run 不在这里取消——删除用例必须先 `cancelForSession` 并 join。
     */
    fun forget(sessionId: String)

    /** P5：该会话的 goal 读写口（goal_set/goal_complete 工具与收口续跑共用）。 */
    fun goalFor(sessionId: String): com.mine.minechat.core.domain.tool.GoalAccess
}

/**
 * 内核如何造出一条循环：由消费者注入（聊天侧注入真端口，测试注入假端口）。
 *
 * 放在这里而不是让内核自己 new，是为了让 `core:kernel` **不认识任何业务端口实现**。
 * T1.5 起额外传入 [AgentLoopListener]：内核把每个 run 的 listener 交给工厂，
 * 工厂必须把它接到 [AgentLoop] 的构造参数上（否则内核看不到 turn/step）。
 */
fun interface LoopFactory<I> {
    fun create(request: RunRequest<I>, listener: AgentLoopListener): AgentLoop<I>
}
