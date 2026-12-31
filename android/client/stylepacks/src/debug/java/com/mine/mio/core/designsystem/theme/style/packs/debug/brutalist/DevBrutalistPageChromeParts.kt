package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistControlRenderer
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.ceil

private val BrutalistSettingsTopBarHeight = 56.dp
private val BrutalistLargeTitleMinHeight = 44.dp
internal val BrutalistLargeTitleStartPad = 16.dp
internal val BrutalistLargeTitleScrollStartPad = 4.dp
private val BrutalistLargeTitleBottomPad = 6.dp
private const val BrutalistLargeTitleFadeRate = 1.4f
private val BrutalistTopLevelExpandedHeight = 64.dp
private val BrutalistTopLevelCollapsedHeight = 52.dp
private val BrutalistTopLevelLargeTitleMinHeight = 48.dp
private val BrutalistTopLevelLargeTitleBottomPad = 8.dp
private val BrutalistTabsBottomMargin = 16.dp
private val BrutalistTabsActionGap = 10.dp
private const val BrutalistTabsBarTransitionMs = 140

@Stable
internal class DevBrutalistCollapsibleTitleState(
    val largeTitlePx: Float,
    initialScrollPx: Float = 0f,
) {
    var scrollPx by mutableFloatStateOf(initialScrollPx.coerceIn(0f, largeTitlePx))
        private set

    val collapseProgress: Float
        get() = (scrollPx / largeTitlePx).coerceIn(0f, 1f)

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y >= 0f || scrollPx >= largeTitlePx) return Offset.Zero
            val next = (scrollPx - available.y).coerceIn(0f, largeTitlePx)
            val consumedY = scrollPx - next
            scrollPx = next
            return if (consumedY != 0f) Offset(0f, consumedY) else Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (available.y <= 0f || scrollPx <= 0f) return Offset.Zero
            val next = (scrollPx - available.y).coerceIn(0f, largeTitlePx)
            val consumedY = scrollPx - next
            scrollPx = next
            return if (consumedY != 0f) Offset(0f, consumedY) else Offset.Zero
        }
    }
}

@Composable
internal fun rememberDevBrutalistCollapsibleTitleState(largeTitlePx: Float): DevBrutalistCollapsibleTitleState {
    val safeLimit = largeTitlePx.coerceAtLeast(1f)
    return rememberSaveable(
        safeLimit,
        saver = Saver(
            save = { it.collapseProgress },
            restore = { saved -> DevBrutalistCollapsibleTitleState(safeLimit, saved.coerceIn(0f, 1f) * safeLimit) },
        ),
    ) { DevBrutalistCollapsibleTitleState(safeLimit) }
}

@Composable
internal fun devBrutalistSettingsLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textH = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(BrutalistLargeTitleMinHeight, textH + BrutalistLargeTitleBottomPad)
}

@Composable
internal fun devBrutalistTopLevelLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textH = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(BrutalistTopLevelLargeTitleMinHeight, textH + BrutalistTopLevelLargeTitleBottomPad)
}

@Composable
internal fun DevBrutalistSettingsTopBar(
    title: String,
    onBack: () -> Unit,
    collapseProgress: () -> Float,
    actions: @Composable RowScope.() -> Unit,
    collapsible: Boolean,
) {
    val barBg = LocalSurfaceEngine.current.pageCanvasColor()
    val isForeground = LocalNavForeground.current
    Column(modifier = Modifier.fillMaxWidth().surface(pageCanvasSurface(barBg), RectangleShape, hazeState = null)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(BrutalistSettingsTopBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DevBrutalistControlRenderer.IconButton(onClick = { if (isForeground) onBack() }) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
            Text(
                text = title,
                style = (if (collapsible) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
                    .copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .then(if (collapsible) Modifier.graphicsLayer { alpha = collapseProgress() } else Modifier),
            )
            actions()
        }
        DevBrutalistControlRenderer.Divider(
            modifier = Modifier.graphicsLayer { alpha = if (collapsible) collapseProgress() else 1f },
        )
    }
}

@Composable
internal fun DevBrutalistLargeTitleHeader(
    title: String,
    collapseProgress: () -> Float,
    height: Dp,
    startPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomStart) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = startPadding, bottom = BrutalistLargeTitleBottomPad)
                .graphicsLayer { alpha = (1f - collapseProgress() * BrutalistLargeTitleFadeRate).coerceIn(0f, 1f) },
        )
    }
}

@Composable
internal fun DevBrutalistTopLevelHeader(
    title: String,
    collapseProgress: () -> Float,
    collapsible: Boolean,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    val headerHeight = if (collapsible) BrutalistTopLevelCollapsedHeight else BrutalistTopLevelExpandedHeight
    Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = headerHeight)
                .padding(horizontal = MaterialTheme.mioSpacing.pageSideInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (collapsible) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { alpha = ((collapseProgress() - 0.3f) / 0.7f).coerceIn(0f, 1f) },
                    )
                } else {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                content = topBarActions,
            )
        }
        DevBrutalistControlRenderer.Divider(
            modifier = Modifier.graphicsLayer { alpha = if (collapsible) collapseProgress() else 1f },
        )
    }
}

@Composable
internal fun DevBrutalistTopLevelLargeTitle(
    title: String,
    collapseProgress: () -> Float,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomStart) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(bottom = BrutalistTopLevelLargeTitleBottomPad)
                .graphicsLayer { alpha = (1f - collapseProgress() * BrutalistLargeTitleFadeRate).coerceIn(0f, 1f) },
        )
    }
}

@Composable
internal fun BoxScope.DevBrutalistTabsBottomBar(
    tabs: List<String>,
    maxVisible: Int,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    position: State<Float>?,
    visible: Boolean,
    onPositionDrag: ((Float) -> Unit)?,
    onPositionDragEnd: ((Int) -> Unit)?,
) {
    val instant = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    AnimatedVisibility(
        visible = visible,
        enter = if (instant) {
            EnterTransition.None
        } else {
            expandVertically(mioTween(BrutalistTabsBarTransitionMs)) + fadeIn(mioTween(BrutalistTabsBarTransitionMs))
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            shrinkVertically(mioTween(BrutalistTabsBarTransitionMs)) + fadeOut(mioTween(BrutalistTabsBarTransitionMs))
        },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val barPadding = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                bottom = BrutalistTabsBottomMargin,
            )
        if (leading == null && trailing == null) {
            DevBrutalistControlRenderer.SegmentTabRow(
                tabs = tabs,
                selected = selectedTab,
                onSelect = onTabSelect,
                modifier = barPadding,
                maxVisible = maxVisible,
                position = position,
                onPositionDrag = onPositionDrag,
                onPositionDragEnd = onPositionDragEnd,
            )
        } else {
            Row(
                modifier = barPadding,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(BrutalistTabsActionGap),
            ) {
                leading?.invoke()
                DevBrutalistControlRenderer.SegmentTabRow(
                    tabs = tabs,
                    selected = selectedTab,
                    onSelect = onTabSelect,
                    modifier = Modifier.weight(1f),
                    maxVisible = maxVisible,
                    position = position,
                    onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                )
                trailing?.invoke()
            }
        }
    }
}

internal sealed interface DevBrutalistTabsDragCommand {
    data class Drag(val pixels: Float) : DevBrutalistTabsDragCommand
    data class Settle(val targetPage: Int) : DevBrutalistTabsDragCommand
}

internal suspend fun consumeDevBrutalistTabsDragCommands(
    pagerState: PagerState,
    commands: Channel<DevBrutalistTabsDragCommand>,
    instantCut: () -> Boolean,
    settleSpec: () -> AnimationSpec<Float>,
) = coroutineScope {
    var settleJob: Job? = null
    for (first in commands) {
        var pendingDrag = 0f
        var pendingSettle: Int? = null
        when (first) {
            is DevBrutalistTabsDragCommand.Drag -> pendingDrag += first.pixels
            is DevBrutalistTabsDragCommand.Settle -> pendingSettle = first.targetPage
        }
        while (true) {
            val next = commands.tryReceive().getOrNull() ?: break
            when (next) {
                is DevBrutalistTabsDragCommand.Drag -> {
                    pendingDrag += next.pixels
                    pendingSettle = null
                }
                is DevBrutalistTabsDragCommand.Settle -> pendingSettle = next.targetPage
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
