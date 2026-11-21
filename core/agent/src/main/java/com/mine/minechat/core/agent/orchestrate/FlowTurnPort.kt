package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.domain.session.SessionResolution

// FLOW 执行口（服务化方案 T9.3 FlowTurnPort——只接口化不搬家）：流程模式 run 的执行体缝，
// 实现留宿主侧（feature:chat FlowTurnService——FlowEngine/会话缓存/审计接线是宿主装配面）；
// 管道分派层经本口够到它，core 不认识 FlowEngine。
// 重跑用原轮之前的历史，成功后可在旧回复的版本组追加结果。
data class FlowReplay(val replaceReplyId: String?)

fun interface FlowTurnPort {
    // FLOW run 执行体：UI 主路径带 persistedUserId（用户行已落库）；程序化/外部不带——实现自己落用户行。
    suspend fun execute(
        request: TurnRequest.Send,
        listener: AgentLoopListener,
        identity: TurnIdentity,
        resolution: SessionResolution.Resolved,
        replay: FlowReplay?,
        receipts: ReceiptDelivery?,
    )
}
