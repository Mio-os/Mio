package com.mine.minechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.designsystem.component.LocalNavForeground

/**
 * 栈顶门控 entry decorator（手势被吞根治层，2026-10-16）。
 *
 * 每个在组合中的 entry（**含转场期间的旧页**）都会被包一层 [LocalNavForeground] provide：
 * 本 entry 的 contentKey == 回退栈顶的 contentKey → true；否则（push 了新页离场中 / 已被
 * pop 出栈退出中）→ false。页面里的 BackHandler 以该值为 enabled 门，转场期间自动松手，
 * 返回手势不再被旧页截胡（分发机制与事故全记录见 LocalNavForeground KDoc）。
 *
 * 栈顶 contentKey 经**空壳 [NavEntry] 借库缺省表达式**计算（AppNavHost 的 ChatContentKey
 * 同款姿势：contentKey 公式被库换过 1.1.5→1.2.0，跟库走才永不再静默错判）。判定读
 * [entries]（SnapshotStateList）发生在组合内 → 栈一变本层立即重组，门控切换与 push
 * 同帧落地；手势最快也要一帧之后才可能开始（系统边缘手势需要触摸序列判定），无竞争窗口。
 *
 * 实现模式对齐 nav3 官方 `rememberBackStackAwareLifecycleNavEntryDecorator`（它对已出栈
 * entry 降 lifecycle；本类不动 lifecycle 只发信号，影响面收窄到返回手势；判定同用
 * contentKey 相等而非路由实例）。返回值不加 remember 包裹——composable lambda 由编译器
 * 自动 rememberComposableLambda 化，与官方同构。
 */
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
