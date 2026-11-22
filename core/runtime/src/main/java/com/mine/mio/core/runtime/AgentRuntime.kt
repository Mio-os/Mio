package com.mine.mio.core.runtime

import com.mine.mio.core.kernel.AgentKernel

class AgentRuntime internal constructor(
    val kernel: AgentKernel,
) {
    suspend fun awaitReady(): AgentKernel {
        kernel.recover()
        return kernel
    }
}
