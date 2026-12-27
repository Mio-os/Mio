package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioPageChrome
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.roundToInt

private val TopLevelExpandedHeaderHeight = 64.dp
private val TopLevelCollapsedHeaderHeight = 52.dp
private const val TopLevelSimpleTitleDividerAlpha = 0.45f
private val ZeroCollapseProgress: () -> Float = { 0f }

// Home 家族 4 个顶层页签（主页 / 桌宠 / 创作库 / 设置）统一公共骨架：
// - 不自建 Scaffold，不覆盖外层 HomeScreen 底色与玻璃采样源；
// - 无返回钮，统一大标题起排位置、可选右侧操作槽、IME 与悬浮底栏避让；
// - 自动跟随当前骨相 LocalMioStyleKit.pageChrome（Classic 经典折叠顶栏 / Floating 透明悬浮胶囊顶栏）；
// - 支持整页滚动（contentScrollable = true）与自持滚动/居中容器（contentScrollable = false，如瀑布流与桌宠）。
@Composable
fun TopLevelPage(
    title: String,
    bottomOverlayInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
    topBarActions: @Composable RowScope.() -> Unit = {},
    contentScrollable: Boolean = true,
    collapsible: Boolean = true,
    applyHorizontalPadding: Boolean = true,
    content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
) {
    val totalBottomInset = bottomOverlayInset + Dimens.pageBottomInset
    if (LocalMioStyleKit.current.pageChrome == MioPageChrome.Floating) {
        AdvancedTopLevelPage(
            title = title,
            totalBottomInset = totalBottomInset,
            modifier = modifier,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            applyHorizontalPadding = applyHorizontalPadding,
            content = content,
        )
    } else {
        SimpleTopLevelPage(
            title = title,
            totalBottomInset = totalBottomInset,
            modifier = modifier,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            applyHorizontalPadding = applyHorizontalPadding,
            content = content,
        )
    }
}

@Composable
internal fun SimpleTopLevelPage(
    title: String,
    totalBottomInset: Dp,
    modifier: Modifier,
    topBarActions: @Composable RowScope.() -> Unit,
    contentScrollable: Boolean,
    collapsible: Boolean,
    applyHorizontalPadding: Boolean,
    content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val largeTitleHeight = topLevelLargeTitleHeight()
    val collapsePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = collapsePx.roundToInt()
    val scrollState = if (contentScrollable) rememberScrollState() else null
    val titleState = if (!contentScrollable && collapsible) rememberCollapsibleTitleState(collapsePx) else null
    val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, collapsePx) {
        when {
            !collapsible -> ZeroCollapseProgress
            scrollState != null -> ({ (scrollState.value / collapsePx).coerceIn(0f, 1f) })
            titleState != null -> ({ titleState.collapseProgress })
            else -> ZeroCollapseProgress
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .then(if (titleState != null) Modifier.nestedScroll(titleState.nestedScrollConnection) else Modifier),
    ) {
        SimpleTopLevelHeader(
            title = title,
            collapseProgress = collapseProgress,
            collapsible = collapsible,
            topBarActions = topBarActions,
        )
        val sidePadding = if (applyHorizontalPadding) Dimens.pageSideInset else 0.dp
        if (scrollState != null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(scrollState)
                    .padding(
                        start = sidePadding,
                        end = sidePadding,
                        top = if (collapsible) 0.dp else Dimens.spacingS,
                        bottom = totalBottomInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
            ) {
                if (collapsible) {
                    TopLevelLargeTitleHeader(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        modifier = if (applyHorizontalPadding) Modifier else Modifier.padding(horizontal = Dimens.pageSideInset),
                    )
                }
                content(0.dp, totalBottomInset)
            }
        } else if (titleState != null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .imePadding()
                    .clipToBounds(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.placeRelative(0, extraPx - titleState.scrollPx.roundToInt())
                            }
                        }
                        .padding(horizontal = sidePadding),
                ) {
                    content(Dimens.spacingS, totalBottomInset)
                }
                TopLevelLargeTitleHeader(
                    title = title,
                    collapseProgress = collapseProgress,
                    height = largeTitleHeight,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(horizontal = Dimens.pageSideInset)
                        .graphicsLayer { translationY = -titleState.scrollPx },
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .imePadding()
                    .padding(horizontal = sidePadding),
            ) {
                content(Dimens.spacingS, totalBottomInset)
            }
        }
    }
}

// 经典顶栏保持固定高度（可折叠 52dp / 固定大标题 64dp），小标题与分隔线常驻上树并仅在绘制期变透明，零高度重排。
@Composable
private fun SimpleTopLevelHeader(
    title: String,
    collapseProgress: () -> Float,
    collapsible: Boolean,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    val headerHeight = if (collapsible) TopLevelCollapsedHeaderHeight else TopLevelExpandedHeaderHeight
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = headerHeight)
                .padding(horizontal = Dimens.pageSideInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (collapsible) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer {
                            alpha = ((collapseProgress() - 0.3f) / 0.7f).coerceIn(0f, 1f)
                        },
                    )
                } else {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
                content = topBarActions,
            )
        }
        if (collapsible) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.graphicsLayer {
                    alpha = TopLevelSimpleTitleDividerAlpha * collapseProgress()
                },
            )
        }
    }
}

@Composable
internal fun AdvancedTopLevelPage(
    title: String,
    totalBottomInset: Dp,
    modifier: Modifier,
    topBarActions: @Composable RowScope.() -> Unit,
    contentScrollable: Boolean,
    collapsible: Boolean,
    applyHorizontalPadding: Boolean,
    content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor(MaterialTheme.colorScheme.surfaceContainerLow)
    // 顶层页签自持独立玻璃采样源：仅挂在内层内容兄弟节点上，严禁采样外层 HomeScreen 的 layerBackdrop（防自引用 RenderThread SIGSEGV）
    val glassBackdrop = rememberNavGlassBackdrop(pageBg)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val largeTitleHeight = topLevelLargeTitleHeight()
    val collapsePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = collapsePx.roundToInt()
    val sidePadding = if (applyHorizontalPadding) Dimens.pageSideInset else 0.dp
    val floatingClearance = statusBarTop + TopLevelFloatingBarHeight

    val scrollState = if (contentScrollable) rememberScrollState() else null
    val titleState = if (!contentScrollable && collapsible) rememberCollapsibleTitleState(collapsePx) else null
    val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, collapsePx) {
        when {
            !collapsible -> ZeroCollapseProgress
            scrollState != null -> ({ (scrollState.value / collapsePx).coerceIn(0f, 1f) })
            titleState != null -> ({ titleState.collapseProgress })
            else -> ZeroCollapseProgress
        }
    }

    val contentBackdropMod = if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(if (titleState != null) Modifier.nestedScroll(titleState.nestedScrollConnection) else Modifier),
    ) {
        Box(modifier = Modifier.fillMaxSize().then(contentBackdropMod)) {
            if (scrollState != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .verticalScroll(scrollState)
                        .padding(
                            start = sidePadding,
                            end = sidePadding,
                            top = statusBarTop + TopLevelFloatingBarTopSpacing,
                            bottom = totalBottomInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                ) {
                    TopLevelLargeTitleHeader(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                    )
                    content(0.dp, totalBottomInset)
                }
            } else if (collapsible && titleState != null) {
                val fixedTopInset = floatingClearance + largeTitleHeight
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .layout { measurable, constraints ->
                            val childConstraints = if (constraints.hasBoundedHeight) {
                                val h = constraints.maxHeight + extraPx
                                constraints.copy(minHeight = h, maxHeight = h)
                            } else {
                                constraints
                            }
                            val placeable = measurable.measure(childConstraints)
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.placeRelative(0, -titleState.scrollPx.roundToInt())
                            }
                        }
                        .padding(horizontal = sidePadding),
                ) {
                    content(fixedTopInset, totalBottomInset)
                }
                TopLevelLargeTitleHeader(
                    title = title,
                    collapseProgress = collapseProgress,
                    height = largeTitleHeight,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = Dimens.pageSideInset,
                            end = Dimens.pageSideInset,
                            top = statusBarTop + TopLevelFloatingBarTopSpacing,
                        )
                        .graphicsLayer { translationY = -titleState.scrollPx },
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                        .padding(
                            start = sidePadding,
                            end = sidePadding,
                            top = statusBarTop + TopLevelFloatingBarTopSpacing,
                        ),
                ) {
                    TopLevelLargeTitleHeader(
                        title = title,
                        collapseProgress = ZeroCollapseProgress,
                        height = largeTitleHeight,
                    )
                    content(Dimens.spacingS, totalBottomInset)
                }
            }
        }

        TopLevelFloatingOverlayBar(
            title = title,
            collapseProgress = collapseProgress,
            topBarActions = topBarActions,
            glassBackdrop = glassBackdrop,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 700)
@Composable
private fun TopLevelPagePreview() {
    MioTheme {
        TopLevelPage(title = "Mio", bottomOverlayInset = 80.dp) { _, _ ->
            CardGroup {
                item(headlineContent = { Text("顶层页面统一骨架预览") })
            }
        }
    }
}
