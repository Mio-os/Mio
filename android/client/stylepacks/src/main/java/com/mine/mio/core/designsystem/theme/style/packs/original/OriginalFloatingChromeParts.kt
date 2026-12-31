package com.mine.mio.core.designsystem.theme.style.packs.original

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

private val OriginalLargeTitleMinHeight = 44.dp
private val OriginalLargeTitleStartPadding = 20.dp
private val OriginalLargeTitleBottomPadding = 6.dp
private val OriginalSegmentTabBottomMargin = 16.dp
private const val OriginalLargeTitleFadeRate = 1.4f
private const val OriginalTabsBottomBarTransitionMillis = 200

internal val OriginalTopLevelFloatingBarTopSpacing = OriginalFloatingTopSpacing
internal val OriginalTopLevelFloatingBarHeight =
    OriginalFloatingTopSpacing + OriginalFloatingControlSize + OriginalFloatingBottomSpacing
private val OriginalSettingsFloatingTopBarHeight =
    OriginalFloatingTopSpacing + OriginalFloatingControlSize + OriginalFloatingBottomSpacing

@Stable
internal class OriginalCollapsibleTitleState(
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

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val consumedY = consumeDown(available.y)
            return if (consumedY != 0f) Offset(0f, consumedY) else Offset.Zero
        }
    }
}

@Composable
internal fun rememberOriginalCollapsibleTitleState(largeTitlePx: Float): OriginalCollapsibleTitleState {
    val safeLimit = largeTitlePx.coerceAtLeast(1f)
    return rememberSaveable(
        safeLimit,
        saver = Saver(
            save = { it.collapseProgress },
            restore = { saved -> OriginalCollapsibleTitleState(safeLimit, saved.coerceIn(0f, 1f) * safeLimit) },
        ),
    ) {
        OriginalCollapsibleTitleState(safeLimit)
    }
}

@Composable
internal fun originalSettingsLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(OriginalLargeTitleMinHeight, textHeight + OriginalLargeTitleBottomPadding)
}

@Composable
internal fun originalTopLevelLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(OriginalFloatingControlSize, textHeight)
}

@Composable
internal fun OriginalSettingsFloatingScaffold(
    title: String,
    onBack: () -> Unit,
    topBarActions: @Composable RowScope.() -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
    body: @Composable BoxScope.(topClearance: Dp, bottomInset: Dp) -> () -> Float,
) {
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topClearance = statusBarTop + OriginalSettingsFloatingTopBarHeight

    OriginalPageChromeRenderer.Scaffold(
        containerColor = pageBg,
        contentWindowInsets = WindowInsets(0),
        bottomBar = bottomBar ?: {},
    ) { innerPadding ->
        val bottomInset = if (bottomBar != null) {
            innerPadding.calculateBottomPadding() + MaterialTheme.mioSpacing.pageBottomInset
        } else {
            navBarBottom + MaterialTheme.mioSpacing.pageBottomInset
        }
        Box(modifier = Modifier.fillMaxSize()) {
            val collapseProgress = body(topClearance, bottomInset)
            OriginalSettingsFloatingTopBar(
                title = title,
                onBack = onBack,
                collapseProgress = collapseProgress,
                topBarActions = topBarActions,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            overlay()
        }
    }
}

@Composable
internal fun OriginalSettingsCollapsibleBody(
    title: String,
    topClearance: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
): () -> Float {
    val density = LocalDensity.current
    val largeTitleHeight = originalSettingsLargeTitleHeight()
    val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = largeTitlePx.roundToInt()
    val titleState = rememberOriginalCollapsibleTitleState(largeTitlePx)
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
        OriginalSettingsFloatingLargeTitle(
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
internal fun OriginalSettingsFloatingLargeTitle(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = originalSettingsLargeTitleHeight(),
    startPadding: Dp = OriginalLargeTitleStartPadding,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = startPadding, bottom = OriginalLargeTitleBottomPadding)
                .graphicsLayer {
                    alpha = (1f - collapseProgress() * OriginalLargeTitleFadeRate).coerceIn(0f, 1f)
                },
        )
    }
}

@Composable
internal fun OriginalTopLevelLargeTitleHeader(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = originalTopLevelLargeTitleHeight(),
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer {
                alpha = (1f - collapseProgress() * OriginalLargeTitleFadeRate).coerceIn(0f, 1f)
            },
        )
    }
}

@Composable
internal fun BoxScope.OriginalTabsBottomBar(
    tabs: List<String>,
    maxVisible: Int,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    position: State<Float>?,
    onPositionDrag: ((Float) -> Unit)?,
    onPositionDragEnd: ((Int) -> Unit)?,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val instant = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    AnimatedVisibility(
        visible = !keyboardVisible,
        enter = if (instant) {
            EnterTransition.None
        } else {
            expandVertically(mioTween(OriginalTabsBottomBarTransitionMillis)) + fadeIn(mioTween(OriginalTabsBottomBarTransitionMillis))
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            shrinkVertically(mioTween(OriginalTabsBottomBarTransitionMillis)) + fadeOut(mioTween(OriginalTabsBottomBarTransitionMillis))
        },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val barPadding = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                bottom = OriginalSegmentTabBottomMargin,
            )
        if (leading == null && trailing == null) {
            OriginalControlRenderer.SegmentTabRow(
                tabs = tabs,
                maxVisible = maxVisible,
                selected = selectedTab,
                onSelect = onTabSelect,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
                glassBackdrop = null,
                modifier = barPadding,
            )
        } else {
            Row(
                modifier = barPadding,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(OriginalFloatingCapsuleGap),
            ) {
                leading?.invoke()
                OriginalControlRenderer.SegmentTabRow(
                    tabs = tabs,
                    maxVisible = maxVisible,
                    selected = selectedTab,
                    onSelect = onTabSelect,
                    position = position,
                    onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                    glassBackdrop = null,
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke()
            }
        }
    }
}

internal sealed interface OriginalTabsDragCommand {
    data class Drag(val pixels: Float) : OriginalTabsDragCommand
    data class Settle(val targetPage: Int) : OriginalTabsDragCommand
}

internal suspend fun consumeOriginalTabsDragCommands(
    pagerState: PagerState,
    commands: Channel<OriginalTabsDragCommand>,
    instantCut: () -> Boolean = { false },
    settleSpec: () -> AnimationSpec<Float> = { TabPagerScrollSpec },
) = coroutineScope {
    var settleJob: Job? = null
    for (first in commands) {
        var pendingDrag = 0f
        var pendingSettle: Int? = null
        when (first) {
            is OriginalTabsDragCommand.Drag -> pendingDrag += first.pixels
            is OriginalTabsDragCommand.Settle -> pendingSettle = first.targetPage
        }
        while (true) {
            val next = commands.tryReceive().getOrNull() ?: break
            when (next) {
                is OriginalTabsDragCommand.Drag -> {
                    pendingDrag += next.pixels
                    pendingSettle = null
                }
                is OriginalTabsDragCommand.Settle -> pendingSettle = next.targetPage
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
