package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import kotlinx.coroutines.launch

/**
 * P2 生产装配：内核 + 文件 store（与事件日志同源目录）+ 启动对账。
 *
 * P7 收官（2026-11-03）：DirectTurnPorts / turnJobLoopFactory / turnJobKernel 已随
 * [TurnJob] 闭包退役——内核不再把请求包成「单步假循环」执行，只把 [com.mine.minechat.core.kernel.TurnRequest]
 * 数据交给宿主注入的 TurnExecutor（装配见 ChatGenerationHostActions.wireKernelFacade）。
 *
 * 对账在返回前只**发起**、不阻塞（读盘在 `Dispatchers.IO`）：UI 可以先看到空视图，
 * 恢复完成后 `observe` 的 conflate 流自然更新；`interrupted` 标记随之上屏。
 */
internal fun createTurnKernel(
    scope: kotlinx.coroutines.CoroutineScope,
    filesDir: java.io.File,
): AgentKernel {
    val store = com.mine.minechat.core.kernel.FileKernelStore(java.io.File(filesDir, "session-log"), scope)
    return AgentKernel(scope, store).also { kernel ->
        scope.launch { kernel.recover() }
    }
}
