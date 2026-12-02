package com.mine.mio.core.contentui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 块级/卡片级统一稳定准备原语（SWR：Stale-While-Revalidate）。
 * - 同步命中 [syncGet] 时当帧 0ms 直返，不启协程、不触发额外重组；
 * - 未命中时经非状态保底槽持续持有同一 [ownerKey] 的上一帧有效值，绝不归 null 闪占位，也绝不在组合期写 MutableState；
 * - [ownerKey] 切换时自动清空旧槽，防止跨消息/跨卡片串内容。
 */
@Composable
fun <V : Any> rememberStablePrepared(
    ownerKey: Any?,
    vararg requestKeys: Any?,
    dispatcher: CoroutineDispatcher = ContentPreparationDispatcher,
    enabled: Boolean = true,
    syncGet: () -> V? = { null },
    prepare: suspend (previous: V?) -> V?,
): V? {
    if (!enabled) return null
    val immediate = syncGet()
    val revision = remember(ownerKey) { mutableIntStateOf(0) }
    val sticky = remember(ownerKey) { arrayOfNulls<Any>(1) }
    if (immediate != null) {
        sticky[0] = immediate
    }
    LaunchedEffect(keys = arrayOf(ownerKey, immediate == null, *requestKeys)) {
        if (immediate != null) return@LaunchedEffect
        @Suppress("UNCHECKED_CAST")
        val previous = sticky[0] as? V
        val ready = withContext(dispatcher) { prepare(previous) }
        sticky[0] = ready
        revision.intValue++
    }
    // 订阅异步完成通知；仅写于 LaunchedEffect 内，组合期只读，零无限重组风险。
    revision.intValue
    @Suppress("UNCHECKED_CAST")
    return immediate ?: (sticky[0] as? V)
}
