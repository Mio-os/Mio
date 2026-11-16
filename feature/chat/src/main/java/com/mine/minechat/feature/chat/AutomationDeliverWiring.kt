package com.mine.minechat.feature.chat

import com.mine.minechat.core.automation.engine.AutomationDeliverBus
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

// 自动化 Deliver 轨接线：收 AutomationDeliverBus.requests → 交内核（source=SCHEDULE 同款通道）。
// prompt 已由编排器框定 [自动化] 前缀；提交成功即完成（受理 = 送达，内核排队执行）。
internal class AutomationDeliverWiring(
    private val deliverBus: AutomationDeliverBus,
    private val programmatic: ChatProgrammaticTurns,
    private val reload: suspend (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch { deliverBus.updatedSessions.collect { reload(it) } }
        scope.launch {
            deliverBus.requests.collect { request ->
                programmatic.submit(
                    sessionId = request.sessionId,
                    parts = listOf(ChatMessagePart.Text(request.prompt)),
                    source = RunSource.SCHEDULE,
                    automationTaskId = request.taskId.takeUnless { request.useFrozenConfig },
                )
            }
        }
    }
}
