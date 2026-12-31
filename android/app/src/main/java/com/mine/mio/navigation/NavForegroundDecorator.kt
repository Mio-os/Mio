package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MorphOverlayHost

// 栈顶门控 + 页面级同窗浮层 entry decorator：
// ① 给组合中的每个 entry 提供 LocalNavForeground（是否栈顶），供 BackHandler / MorphPopup 在转场期间自动收口；
// ② 给每个 entry 挂独立的 MorphOverlayHost，弹窗只画在所属页面顶层，绝不跨页浮在新路由之上。
@Composable
internal fun rememberForegroundNavEntryDecorator(
    entries: List<NavKey>,
): NavEntryDecorator<NavKey> {
    // rememberUpdatedState：装饰器闭包捕获 State 而非列表引用，列表实例被换也能拿到最新值
    val entriesState = rememberUpdatedState(entries)
    return NavEntryDecorator(
        onPop = { },
    ) { entry ->
        val topContentKey = entriesState.value.lastOrNull()
            ?.let { NavEntry(key = it, content = {}).contentKey }
        CompositionLocalProvider(
            LocalNavForeground provides (topContentKey != null && topContentKey == entry.contentKey),
        ) {
            MorphOverlayHost {
                entry.Content()
            }
        }
    }
}

/**
 * 仅在当前栈深 > 1 且栈顶仍是调用方路由 [key] 时弹出，避免退出转场窗口内重复点击返回
 * 或并发节点切换误弹出下层页面，同时保证启动根页绝不被清空。
 */
internal fun MutableList<NavKey>.popIfTop(key: NavKey): Boolean {
    if (size > 1 && lastOrNull() == key) {
        removeLastOrNull()
        return true
    }
    return false
}
