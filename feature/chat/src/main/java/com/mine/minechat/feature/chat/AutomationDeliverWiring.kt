package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.automation.AutomationResultNotices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal class AutomationDeliverWiring(
    private val deliverBus: AutomationResultNotices,
    private val reload: suspend (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch { deliverBus.updatedSessions.collect { reload(it) } }
    }
}
