package com.mine.minechat.core.runtime

import com.mine.minechat.core.kernel.AgentKernel

class AgentRuntime internal constructor(
    val kernel: AgentKernel,
) {
    suspend fun awaitReady(): AgentKernel {
        kernel.recover()
        return kernel
    }
}
