package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import kotlinx.coroutines.launch

// 生产装配：内核 + 文件 store（与事件日志同源目录）+ 启动对账（异步发起不阻塞返回）
internal fun createTurnKernel(
    scope: kotlinx.coroutines.CoroutineScope,
    filesDir: java.io.File,
): AgentKernel {
    val store = com.mine.minechat.core.kernel.FileKernelStore(java.io.File(filesDir, "session-log"), scope)
    return AgentKernel(scope, store).also { kernel ->
        scope.launch { kernel.recover() }
    }
}
