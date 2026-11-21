package com.mine.minechat.core.tools.util

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Response

// 可取消的阻塞 HTTP（工具层共用）：OkHttp 不理线程中断，取消唯一手段 = call.cancel() 掐 socket——
// 看门狗协程在调用方被取消时掐 call，唤醒阻塞中的 execute（与 ChatStreamRepositoryImpl 的
// SSE 看门狗同构：watchdog 挂在 IO 池的另一根线程上，不占阻塞中的这根）。
suspend fun Call.executeCancellable(): Response = coroutineScope {
    val watchdog = launch {
        try {
            awaitCancellation()
        } finally {
            runCatching { cancel() }
        }
    }
    try {
        execute()
    } finally {
        watchdog.cancel()
    }
}
