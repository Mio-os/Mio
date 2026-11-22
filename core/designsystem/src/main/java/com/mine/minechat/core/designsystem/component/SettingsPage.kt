package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
import com.mine.minechat.core.model.PageLayoutMode

// 设置页内容内大标题的额外左缩进（外层已含 pageSideInset 16dp，加 4dp 对齐 SettingsTabsPage 的 20dp）
private val ScrollableLargeTitleExtraStart = 4.dp

// 设置页统一骨架：按 LocalPageLayoutMode 在简洁（折叠顶栏）与进阶（透明悬浮顶栏）间分流。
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
    if (LocalPageLayoutMode.current == PageLayoutMode.Simple) {
        SimpleSettingsPage(title, onBack, bottomBar, topBarActions, contentScrollable, collapsible, content)
        return
    }
    val pageBg = solidColor(SchemeColorSlot.SurfaceContainer)
    val glassBackdrop = if (LocalSurfaceEngine.current.isGlass) {
        rememberLayerBackdrop {
            drawRect(pageBg)
            drawContent()
        }
    } else null
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topClearance = statusBarTop + SettingsFloatingTopBarHeight

    Scaffold(
        containerColor = pageBg,
        contentWindowInsets = WindowInsets(0),
        bottomBar = bottomBar ?: {},
    ) { innerPadding ->
        val bottomInset = if (bottomBar != null) {
            innerPadding.calculateBottomPadding() + Dimens.pageBottomInset
        } else {
            navBarBottom + Dimens.pageBottomInset
        }
        val backdropMod = if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier
        Box(modifier = Modifier.fillMaxSize()) {
            val collapseProgress = if (contentScrollable) {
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
            SettingsFloatingTopBar(
                title = title,
                onBack = onBack,
                collapseProgress = collapseProgress,
                topBarActions = topBarActions,
                glassBackdrop = glassBackdrop,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

// 整页滚动分支：padding 位于 verticalScroll 之后，短页一像素不多滚，长页全出血穿顶栏
@Composable
private fun ScrollableSettingsBody(
    title: String,
    collapsible: Boolean,
    topClearance: Dp,
    bottomInset: Dp,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
): Float {
    val scrollState = rememberScrollState()
    val largeTitlePx = with(LocalDensity.current) { SettingsFloatingLargeTitleHeight.toPx() }.coerceAtLeast(1f)
    val collapseProgress by remember(scrollState, collapsible, largeTitlePx) {
        derivedStateOf {
            if (!collapsible) 1f else (scrollState.value / largeTitlePx).coerceIn(0f, 1f)
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(scrollState)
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
                startPadding = ScrollableLargeTitleExtraStart,
            )
        }
        content()
    }
    return collapseProgress
}

// 高度有界分支：
// · collapsible = true（自持列表/空态居中）：同 SettingsTabsPage，通过 LocalSettingsTabsTopInset 下发顶部内衬，
//   用真实滚动追踪器 1:1 推动悬浮大标题淡出，零假滚、零多余空白；
// · collapsible = false（编辑器/选择器）：常驻标题胶囊，内容从 topClearance 下方起排，避免首行被返回钮遮挡。
@Composable
private fun BoundedSettingsBody(
    title: String,
    collapsible: Boolean,
    topClearance: Dp,
    bottomInset: Dp,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
): Float {
    if (!collapsible) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .imePadding()
                .padding(
                    start = Dimens.pageSideInset,
                    end = Dimens.pageSideInset,
                    top = topClearance,
                    bottom = bottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            content = content,
        )
        return 1f
    }
    val largeTitlePx = with(LocalDensity.current) { SettingsFloatingLargeTitleHeight.toPx() }.coerceAtLeast(1f)
    val (titleScrollPx, nestedScrollConnection) = rememberRealScrollTitleTracker(
        activePageProvider = { 0 },
        largeTitlePx = largeTitlePx,
    )
    val collapseProgress = (titleScrollPx / largeTitlePx).coerceIn(0f, 1f)
    val headerTotalInset = topClearance + SettingsFloatingLargeTitleHeight
    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection),
    ) {
        CompositionLocalProvider(LocalSettingsTabsTopInset provides headerTotalInset) {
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
        if (collapseProgress < 1f) {
            SettingsFloatingLargeTitle(
                title = title,
                collapseProgress = collapseProgress,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = topClearance)
                    .graphicsLayer { translationY = -titleScrollPx },
            )
        }
    }
    return collapseProgress
}

@Preview(showBackground = true)
@Composable
private fun SettingsPagePreview() {
    MineChatTheme {
        SettingsPage(title = "偏好设置", onBack = {}) {
            CardGroup(title = { androidx.compose.material3.Text("示例分组") }) {
                item(headlineContent = { androidx.compose.material3.Text("条目一") })
                item(headlineContent = { androidx.compose.material3.Text("条目二") })
            }
        }
    }
}
