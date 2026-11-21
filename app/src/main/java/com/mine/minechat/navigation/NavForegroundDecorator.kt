package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.designsystem.component.LocalNavForeground

// 栈顶门控 entry decorator：给组合中的每个 entry 提供 LocalNavForeground（是否栈顶），
// 供页面 BackHandler 在转场期间自动失效；栈顶 contentKey 借空壳 NavEntry 的库缺省表达式计算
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
            entry.Content()
        }
    }
}
