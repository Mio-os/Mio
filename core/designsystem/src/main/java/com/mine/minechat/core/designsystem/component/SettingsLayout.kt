package com.mine.minechat.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.PageLayoutMode

// 全局公共骨架导航样式（MainActivity 根层下发，默认 Simple 简洁模式）
val LocalPageLayoutMode = compositionLocalOf { PageLayoutMode.Simple }

// 悬浮透明顶栏总让位高（状态栏 + 悬浮顶栏 + 大标题占位）；
// 由 SettingsTabsPage 各页签及 SettingsPage(contentScrollable = false) 的内部滚动容器作为顶部内衬消费，
// 实现真全出血穿顶栏、短页零假滚、切页不掉位。
val LocalSettingsTabsTopInset = compositionLocalOf { 0.dp }

// 真实滚动标题追踪器（SettingsPage 与 SettingsTabsPage 共用）：
// onPreScroll 零拦截（内容一屏能放下时一像素不多滚、底部零多余空白），
// 仅依据子滚动容器的真实滚动量 1:1 推进大标题淡出与顶部独立标题胶囊浮现；
// 切页签保持顶部胶囊状态不强行回弹，回到页顶下拉可重新展开大标题。
@Composable
internal fun rememberRealScrollTitleTracker(
    activePageProvider: () -> Int,
    largeTitlePx: Float,
): Pair<Float, NestedScrollConnection> {
    var titleScrollPx by remember { mutableFloatStateOf(0f) }
    val pageScrollOffsets = remember { mutableMapOf<Int, Float>() }
    val latestActivePage by rememberUpdatedState(activePageProvider)
    val connection = remember(largeTitlePx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val page = latestActivePage()
                val prev = pageScrollOffsets[page] ?: 0f
                val next = (prev - consumed.y).coerceAtLeast(0f)
                pageScrollOffsets[page] = next
                when {
                    consumed.y < 0f -> {
                        titleScrollPx = (titleScrollPx - consumed.y).coerceIn(0f, largeTitlePx)
                    }
                    consumed.y > 0f && next < largeTitlePx -> {
                        titleScrollPx = next.coerceIn(0f, largeTitlePx)
                    }
                    consumed.y == 0f && available.y > 0f && titleScrollPx > 0f -> {
                        titleScrollPx = (titleScrollPx - available.y).coerceIn(0f, largeTitlePx)
                    }
                }
                return Offset.Zero
            }
        }
    }
    return titleScrollPx to connection
}
