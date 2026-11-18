package com.mine.minechat.core.runtime

import com.mine.minechat.core.kernel.AgentKernel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async

class AgentRuntime internal constructor(
    val kernel: AgentKernel,
    scope: CoroutineScope,
) {
    private val ready = scope.async(start = CoroutineStart.LAZY) { kernel.recover() }

    suspend fun awaitReady(): AgentKernel {
        ready.await()
        return kernel
    }
}
