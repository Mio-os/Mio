package com.mine.minechat.core.kernel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class KernelRecovery(scope: CoroutineScope, restore: suspend () -> Unit) {
    private val restored by lazy { scope.async(start = CoroutineStart.LAZY) { restore() } }
    private val inputs = Mutex()

    suspend fun await() = restored.await()

    // 恢复前到达的输入按接收顺序等待，旧快照装入后才分配队列 ID、发布并写盘。
    suspend fun admitInput(admit: () -> Unit) = inputs.withLock {
        await()
        admit()
    }
}
