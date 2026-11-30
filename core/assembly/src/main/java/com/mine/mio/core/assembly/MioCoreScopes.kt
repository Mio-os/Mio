package com.mine.mio.core.assembly

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 统一内核后台协程作用域（Android 与 Windows/Linux 节点共用）。
 */
class MioCoreScopes {
    val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun shutdown(ioTimeoutMs: Long = 3_000L) {
        runCatching { runtimeScope.cancel() }
        runCatching {
            runBlocking {
                withTimeoutOrNull(ioTimeoutMs) {
                    ioScope.coroutineContext.job.cancelAndJoin()
                }
            }
        }
    }
}
