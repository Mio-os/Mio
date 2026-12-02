package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.model.PageLayoutMode

// 全局公共骨架导航样式（MainActivity 根层下发，默认 Simple 简洁模式）
val LocalPageLayoutMode = compositionLocalOf { PageLayoutMode.Simple }

// 悬浮透明顶栏当前让位高（状态栏 + 悬浮顶栏 + 未收起的大标题余高）；
// 随折叠进度从「顶栏 + 大标题」平滑收缩至「顶栏」，由页签页及自持列表消费为顶部内衬。
val LocalSettingsTabsTopInset = compositionLocalOf { 0.dp }

// 可折叠大标题状态机（SettingsPage 与 SettingsTabsPage 共用）：
// 上滑在 onPreScroll 优先收起大标题（短页、空态、长页均可顺滑推到顶栏下方）；
// 下滑待子滚动容器回顶后，由 onPostScroll 用剩余下拉量平滑展开大标题。
@Stable
internal class CollapsibleTitleState(
    val largeTitlePx: Float,
    initialScrollPx: Float = 0f,
) {
    var scrollPx by mutableFloatStateOf(initialScrollPx.coerceIn(0f, largeTitlePx))
        private set

    val collapseProgress: Float
        get() = (scrollPx / largeTitlePx).coerceIn(0f, 1f)

    fun consumeUp(availableY: Float): Float {
        if (availableY >= 0f || scrollPx >= largeTitlePx) return 0f
        val next = (scrollPx - availableY).coerceIn(0f, largeTitlePx)
        val consumedY = scrollPx - next
        scrollPx = next
        return consumedY
    }

    fun consumeDown(availableY: Float): Float {
        if (availableY <= 0f || scrollPx <= 0f) return 0f
        val next = (scrollPx - availableY).coerceIn(0f, largeTitlePx)
        val consumedY = scrollPx - next
        scrollPx = next
        return consumedY
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val consumedY = consumeUp(available.y)
            return if (consumedY != 0f) Offset(0f, consumedY) else Offset.Zero
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            val consumedY = consumeDown(available.y)
            return if (consumedY != 0f) Offset(0f, consumedY) else Offset.Zero
        }
    }
}

@Composable
internal fun rememberCollapsibleTitleState(largeTitlePx: Float): CollapsibleTitleState {
    val safeLimit = largeTitlePx.coerceAtLeast(1f)
    return rememberSaveable(
        safeLimit,
        saver = Saver(
            save = { it.collapseProgress },
            restore = { savedProgress ->
                CollapsibleTitleState(safeLimit, savedProgress.coerceIn(0f, 1f) * safeLimit)
            },
        ),
    ) {
        CollapsibleTitleState(safeLimit)
    }
}

// 进阶透明顶栏公共底座（SettingsPage 与 SettingsTabsPage 唯一共享壳）：
// 统一底色、玻璃采样层、状态栏/导航栏安全区、悬浮顶栏与可选悬浮覆盖层（如底部页签条）。
@Composable
internal fun SettingsFloatingScaffold(
    title: String,
    onBack: () -> Unit,
    topBarActions: @Composable RowScope.() -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    overlay: @Composable BoxScope.(glassBackdrop: Backdrop?) -> Unit = {},
    body: @Composable BoxScope.(topClearance: Dp, bottomInset: Dp, backdropModifier: Modifier) -> Float,
) {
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
            val collapseProgress = body(topClearance, bottomInset, backdropMod)
            SettingsFloatingTopBar(
                title = title,
                onBack = onBack,
                collapseProgress = collapseProgress,
                topBarActions = topBarActions,
                glassBackdrop = glassBackdrop,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            overlay(glassBackdrop)
        }
    }
}

// 共享折叠内容体（SettingsTabsPage 与 SettingsPage(contentScrollable = false, collapsible = true) 共用）：
// 下发随折叠进度动态收缩的 LocalSettingsTabsTopInset，并在上层同步平移淡出大标题。
@Composable
internal fun SettingsCollapsibleBody(
    title: String,
    topClearance: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) : Float {
    val density = LocalDensity.current
    val largeTitlePx = with(density) { SettingsFloatingLargeTitleHeight.toPx() }.coerceAtLeast(1f)
    val titleState = rememberCollapsibleTitleState(largeTitlePx)
    val collapseProgress = titleState.collapseProgress
    val remainingTitleInset = with(density) { (largeTitlePx - titleState.scrollPx).toDp() }
    val effectiveTopInset = topClearance + remainingTitleInset

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .nestedScroll(titleState.nestedScrollConnection),
    ) {
        CompositionLocalProvider(LocalSettingsTabsTopInset provides effectiveTopInset) {
            content()
        }
        if (collapseProgress < 1f) {
            SettingsFloatingLargeTitle(
                title = title,
                collapseProgress = collapseProgress,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = topClearance)
                    .graphicsLayer { translationY = -titleState.scrollPx },
            )
        }
    }
    return collapseProgress
}
