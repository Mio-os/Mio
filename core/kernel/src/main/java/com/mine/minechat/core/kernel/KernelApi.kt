package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoop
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
     * 会话级**消息队列**（甲-1：消息权上提到内核）。
     *
     * 与 run 队列的区别：run 队列管「一次运行」，这里管「一轮之内的插话 / 回合后的排队」。
     * 队列按会话常驻——**不随单轮循环死亡**，因此撤回有权威状态（QUEUED 可撤 / 已消费即不可撤）。
     */
    fun inboxFor(sessionId: String): com.mine.minechat.core.agent.SessionInbox

    /** 插话；返回条目 id（供撤回）。没有在飞 run 时仍入队，下一轮开始时被领取。 */
    fun steer(sessionId: String, message: com.mine.minechat.core.model.PromptMessage, preview: String): String

    /** 撤回一条尚未被消费的插话；false = 已被下一步取走（收不回来）。 */
    fun undoSteer(sessionId: String, id: String): Boolean

    /** 回合后排队：本轮收口后自动开新一轮。 */
    fun followUp(sessionId: String, preview: String, run: suspend () -> Unit): String

    /** 进程内全部在飞/排队的 run（排障与 P2 落盘用）。 */
    fun runs(): List<RunRecord>
}

/**
 * 内核如何造出一条循环：由消费者注入（聊天侧注入真端口，测试注入假端口）。
 *
 * 放在这里而不是让内核自己 new，是为了让 `core:kernel` **不认识任何业务端口实现**。
 */
fun interface LoopFactory<I> {
    fun create(request: RunRequest<I>): AgentLoop<I>
}
