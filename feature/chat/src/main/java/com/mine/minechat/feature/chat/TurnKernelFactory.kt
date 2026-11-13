package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import kotlinx.coroutines.launch

// 生产装配：内核 + 文件 store + 启动对账（异步发起不阻塞返回）。
// D1：作用域内核 store 独立目录（session-log/scoped）——与 app 单例内核不再同写一个
// runs.jsonl（两个 FileKernelStore 实例各自 rewriteRuns 只写自己的 records，互擦行 =
// 排队任务重启后凭空消失）；事件日志（s<id>.jsonl）仍同根互不相扰。
internal fun createTurnKernel(
    scope: kotlinx.coroutines.CoroutineScope,
    filesDir: java.io.File,
): AgentKernel {
    val store = com.mine.minechat.core.kernel.FileKernelStore(java.io.File(filesDir, "session-log/scoped"), scope)
    return AgentKernel(scope, store).also { kernel ->
        scope.launch { kernel.recover() }
    }
}
