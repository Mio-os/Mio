package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioPageChrome

// 设置页内容内大标题的额外左缩进（外层已含 pageSideInset 16dp，加 4dp 对齐 SettingsTabsPage 的 20dp）
private val ScrollableLargeTitleExtraStart = 4.dp

// 设置页统一骨架：按当前骨相 LocalMioStyleKit.pageChrome 在经典折叠顶栏与透明悬浮顶栏间分流。
@Composable
fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    topBarActions: @Composable RowScope.() -> Unit = {},
    contentScrollable: Boolean = true,
    collapsible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalMioStyleKit.current.pageChrome == MioPageChrome.Classic) {
        SimpleSettingsPage(title, onBack, bottomBar, topBarActions, contentScrollable, collapsible, content)
        return
    }
    FloatingSettingsPage(title, onBack, bottomBar, topBarActions, contentScrollable, collapsible, content)
}

@Composable
internal fun FloatingSettingsPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)?,
    topBarActions: @Composable RowScope.() -> Unit,
    contentScrollable: Boolean,
    collapsible: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsFloatingScaffold(
        title = title,
        onBack = onBack,
        topBarActions = topBarActions,
        bottomBar = bottomBar,
    ) { topClearance, bottomInset, backdropMod ->
        if (contentScrollable) {
            ScrollableSettingsBody(
                title = title,
                collapsible = collapsible,
                topClearance = topClearance,
                bottomInset = bottomInset,
                modifier = backdropMod,
                content = content,
            )
        } else {
            BoundedSettingsBody(
                title = title,
                collapsible = collapsible,
                topClearance = topClearance,
                bottomInset = bottomInset,
                modifier = backdropMod,
                content = content,
            )
        }
    }
}

// 整页滚动分支：保底高度 = 视口高 + 大标题高，短页也能顺滑收起大标题并靠顶，长页继续全出血穿顶栏。
// 滚动进度仅通过 lambda 延迟读取，组合期零监听 scrollState.value。
@Composable
private fun ScrollableSettingsBody(
    title: String,
    collapsible: Boolean,
    topClearance: Dp,
    bottomInset: Dp,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
): () -> Float {
    val scrollState = rememberScrollState()
    val largeTitleHeight = settingsFloatingLargeTitleHeight()
    val largeTitlePx = with(LocalDensity.current) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val collapseProgress: () -> Float = remember(scrollState, collapsible, largeTitlePx) {
        { if (!collapsible) 1f else (scrollState.value / largeTitlePx).coerceIn(0f, 1f) }
    }
    // layerBackdrop 挂在普通 Box 而非 BoxWithConstraints（SubcomposeLayout）上，避免二次录制冲突
    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val minScrollableHeight = if (collapsible) {
                maxHeight + largeTitleHeight
            } else {
                maxHeight
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .heightIn(min = minScrollableHeight)
                    .padding(
                        start = Dimens.pageSideInset,
                        end = Dimens.pageSideInset,
                        top = topClearance,
                        bottom = bottomInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            ) {
                if (collapsible) {
                    SettingsFloatingLargeTitle(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        startPadding = ScrollableLargeTitleExtraStart,
                    )
                }
                content()
            }
        }
    }
    return collapseProgress
}

// 高度有界分支：
// · collapsible = true（自持列表/空态居中）：复用共享 SettingsCollapsibleBody，短页与空态均可推收大标题；
// · collapsible = false（编辑器/选择器）：常驻标题胶囊，下发 LocalSettingsTabsTopInset = topClearance，
//   由内部滚动容器以 contentPadding 承接顶部让位，实现全出血穿行悬浮顶栏。
@Composable
private fun BoundedSettingsBody(
    title: String,
    collapsible: Boolean,
    topClearance: Dp,
    bottomInset: Dp,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
): () -> Float {
    if (!collapsible) {
        CompositionLocalProvider(LocalSettingsTabsTopInset provides topClearance) {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .imePadding()
                    .padding(
                        start = Dimens.pageSideInset,
                        end = Dimens.pageSideInset,
                        bottom = bottomInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                content = content,
            )
        }
        return AlwaysCollapsedProgress
    }
    return SettingsCollapsibleBody(
        title = title,
        topClearance = topClearance,
    ) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(
                    start = Dimens.pageSideInset,
                    end = Dimens.pageSideInset,
                    bottom = bottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            content = content,
        )
    }
}

private val AlwaysCollapsedProgress: () -> Float = { 1f }

@Preview(showBackground = true)
@Composable
private fun SettingsPagePreview() {
    MioTheme {
        SettingsPage(title = "偏好设置", onBack = {}) {
            CardGroup(title = { androidx.compose.material3.Text("示例分组") }) {
                item(headlineContent = { androidx.compose.material3.Text("条目一") })
                item(headlineContent = { androidx.compose.material3.Text("条目二") })
            }
        }
    }
}
