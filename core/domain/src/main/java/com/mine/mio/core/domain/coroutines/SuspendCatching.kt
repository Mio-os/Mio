package com.mine.mio.core.domain.coroutines

import kotlinx.coroutines.CancellationException

// 协程安全的 runCatching：遇到 CancellationException 立即重抛以保持结构化并发取消链，其余异常包装为 Result.failure。
inline fun <R> runSuspendCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (t: Throwable) {
    Result.failure(t)
}
