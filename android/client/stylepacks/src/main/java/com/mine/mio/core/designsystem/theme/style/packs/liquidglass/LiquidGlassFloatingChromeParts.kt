package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.component.rememberNavGlassBackdrop
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioTween
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val LgTabsBottomBarTransitionMillis = 200
private val LgSegmentTabBottomMargin = 14.dp
private val LgSegmentTabActionGap = 10.dp
private val LgScrollableLargeTitleExtraStart = 4.dp
private val LgAlwaysCollapsedProgress: () -> Float = { 1f }

@Stable
internal class LiquidGlassCollapsibleTitleState(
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
internal fun rememberLiquidGlassCollapsibleTitleState(largeTitlePx: Float): LiquidGlassCollapsibleTitleState {
    val safeLimit = largeTitlePx.coerceAtLeast(1f)
    return rememberSaveable(
        safeLimit,
        saver = Saver(
            save = { it.collapseProgress },
            restore = { savedProgress ->
                LiquidGlassCollapsibleTitleState(safeLimit, savedProgress.coerceIn(0f, 1f) * safeLimit)
            },
        ),
    ) {
        LiquidGlassCollapsibleTitleState(safeLimit)
    }
}

internal sealed interface LiquidGlassTabsDragCommand {
    data class Drag(val pixels: Float) : LiquidGlassTabsDragCommand
    data class Settle(val targetPage: Int) : LiquidGlassTabsDragCommand
}

internal suspend fun consumeLiquidGlassTabsDragCommands(
    pagerState: PagerState,
    commands: Channel<LiquidGlassTabsDragCommand>,
    instantCut: () -> Boolean = { false },
    settleSpec: () -> AnimationSpec<Float> = { TabPagerScrollSpec },
) = coroutineScope {
    var settleJob: Job? = null
    for (first in commands) {
        var pendingDrag = 0f
        var pendingSettle: Int? = null
        when (first) {
            is LiquidGlassTabsDragCommand.Drag -> pendingDrag += first.pixels
            is LiquidGlassTabsDragCommand.Settle -> pendingSettle = first.targetPage
        }
        while (true) {
            val next = commands.tryReceive().getOrNull() ?: break
            when (next) {
                is LiquidGlassTabsDragCommand.Drag -> {
                    pendingDrag += next.pixels
                    pendingSettle = null
                }
                is LiquidGlassTabsDragCommand.Settle -> pendingSettle = next.targetPage
            }
        }
        if (pendingDrag != 0f || pendingSettle != null) {
            settleJob?.cancel()
            settleJob = null
        }
        if (pendingDrag != 0f) {
            try {
                pagerState.scroll { scrollBy(pendingDrag) }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
        if (pendingSettle != null) {
            val target = pendingSettle
            settleJob = launch {
                try {
                    if (instantCut()) {
                        pagerState.scrollToPage(target)
                    } else {
                        pagerState.animateScrollToPage(target, animationSpec = settleSpec())
                    }
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }
        }
    }
}

@Composable
internal fun LiquidGlassSettingsFloatingScaffold(
    title: String,
    onBack: () -> Unit,
    topBarActions: @Composable RowScope.() -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    overlay: @Composable BoxScope.(glassBackdrop: Backdrop?) -> Unit = {},
    body: @Composable BoxScope.(topClearance: Dp, bottomInset: Dp, backdropModifier: Modifier) -> () -> Float,
) {
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
    val glassBackdrop = rememberNavGlassBackdrop(pageBg)
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topClearance = statusBarTop + LiquidGlassSettingsFloatingTopBarHeight

    LiquidGlassPageChromeRenderer.Scaffold(
        containerColor = pageBg,
        contentWindowInsets = WindowInsets(0),
        bottomBar = bottomBar ?: {},
    ) { innerPadding ->
        val bottomInset = if (bottomBar != null) {
            innerPadding.calculateBottomPadding() + MaterialTheme.mioSpacing.pageBottomInset
        } else {
            navBarBottom + MaterialTheme.mioSpacing.pageBottomInset
        }
        val backdropMod = if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier
        Box(modifier = Modifier.fillMaxSize()) {
            val collapseProgress = body(topClearance, bottomInset, backdropMod)
            LiquidGlassSettingsFloatingTopBar(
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

@Composable
internal fun LiquidGlassSettingsCollapsibleBody(
    title: String,
    topClearance: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
): () -> Float {
    val density = LocalDensity.current
    val largeTitleHeight = liquidGlassSettingsLargeTitleHeight()
    val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = largeTitlePx.roundToInt()
    val titleState = rememberLiquidGlassCollapsibleTitleState(largeTitlePx)
    val fixedTopInset = topClearance + largeTitleHeight
    val progressProvider: () -> Float = remember(titleState) { { titleState.collapseProgress } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .nestedScroll(titleState.nestedScrollConnection),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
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
                },
        ) {
            CompositionLocalProvider(LocalSettingsTabsTopInset provides fixedTopInset) {
                content()
            }
        }
        LiquidGlassSettingsFloatingLargeTitle(
            title = title,
            collapseProgress = progressProvider,
            height = largeTitleHeight,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = topClearance)
                .graphicsLayer { translationY = -titleState.scrollPx },
        )
    }
    return progressProvider
}

@Composable
internal fun BoxScope.LiquidGlassTabsBottomBar(
    tabs: List<String>,
    maxVisible: Int,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    position: State<Float>? = null,
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
    glassBackdrop: Backdrop? = null,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val instant = LocalReducedMotion.current || LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    AnimatedVisibility(
        visible = !keyboardVisible,
        enter = if (instant) {
            EnterTransition.None
        } else {
            expandVertically(mioTween(LgTabsBottomBarTransitionMillis)) + fadeIn(mioTween(LgTabsBottomBarTransitionMillis))
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            shrinkVertically(mioTween(LgTabsBottomBarTransitionMillis)) + fadeOut(mioTween(LgTabsBottomBarTransitionMillis))
        },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val barPadding = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                bottom = LgSegmentTabBottomMargin,
            )
        if (leading == null && trailing == null) {
            LiquidGlassControlRenderer.SegmentTabRow(
                tabs = tabs,
                maxVisible = maxVisible,
                selected = selectedTab,
                onSelect = onTabSelect,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
                glassBackdrop = glassBackdrop,
                modifier = barPadding,
            )
        } else {
            Row(
                modifier = barPadding,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LgSegmentTabActionGap),
            ) {
                leading?.invoke()
                LiquidGlassControlRenderer.SegmentTabRow(
                    tabs = tabs,
                    maxVisible = maxVisible,
                    selected = selectedTab,
                    onSelect = onTabSelect,
                    position = position,
                    onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                    glassBackdrop = glassBackdrop,
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke()
            }
        }
    }
}

@Composable
internal fun LiquidGlassScrollableSettingsBody(
    title: String,
    collapsible: Boolean,
    topClearance: Dp,
    bottomInset: Dp,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
): () -> Float {
    val scrollState = rememberScrollState()
    val largeTitleHeight = liquidGlassSettingsLargeTitleHeight()
    val largeTitlePx = with(LocalDensity.current) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val collapseProgress: () -> Float = remember(scrollState, collapsible, largeTitlePx) {
        { if (!collapsible) 1f else (scrollState.value / largeTitlePx).coerceIn(0f, 1f) }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val minScrollableHeight = if (collapsible) maxHeight + largeTitleHeight else maxHeight
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .heightIn(min = minScrollableHeight)
                    .padding(
                        start = MaterialTheme.mioSpacing.pageSideInset,
                        end = MaterialTheme.mioSpacing.pageSideInset,
                        top = topClearance,
                        bottom = bottomInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
            ) {
                if (collapsible) {
                    LiquidGlassSettingsFloatingLargeTitle(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        startPadding = LgScrollableLargeTitleExtraStart,
                    )
                }
                content()
            }
        }
    }
    return collapseProgress
}

@Composable
internal fun LiquidGlassBoundedSettingsBody(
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
                        start = MaterialTheme.mioSpacing.pageSideInset,
                        end = MaterialTheme.mioSpacing.pageSideInset,
                        bottom = bottomInset,
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                content = content,
            )
        }
        return LgAlwaysCollapsedProgress
    }
    return LiquidGlassSettingsCollapsibleBody(
        title = title,
        topClearance = topClearance,
    ) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(
                    start = MaterialTheme.mioSpacing.pageSideInset,
                    end = MaterialTheme.mioSpacing.pageSideInset,
                    bottom = bottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
            content = content,
        )
    }
}
