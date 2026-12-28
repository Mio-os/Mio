package com.mine.mio.feature.regex

import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

internal const val DEFAULT_SCRIPT_NAME = "新建脚本"
internal const val ERR_REGEX_NAME_REQUIRED = "请填写显示正则名称"

internal fun formatRegexError(error: Throwable, fallback: String): String {
    val detail = error.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return detail.ifEmpty { fallback }
}

// 协程异步调用受控守卫：绝不吞 CancellationException，所有异常统一落 MineLog.w 后交由 onError 兜底。
internal inline fun <T> guardedRegexCall(
    tag: String,
    op: String,
    onError: (Exception) -> T,
    block: () -> T,
): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    MineLog.w(tag, "$op failed", e)
    onError(e)
}
