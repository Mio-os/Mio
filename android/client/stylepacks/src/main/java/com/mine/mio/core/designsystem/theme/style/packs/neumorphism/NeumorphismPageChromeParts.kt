package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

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

private val NeuSettingsTopBarHeight = 56.dp
private val NeuLargeTitleMinHeight = 44.dp
internal val NeuLargeTitleStartPad = 20.dp
internal val NeuLargeTitleScrollStartPad = 4.dp
private val NeuLargeTitleBottomPad = 6.dp
private const val NeuLargeTitleFadeRate = 1.4f
private val NeuTopLevelExpandedHeight = 64.dp
private val NeuTopLevelCollapsedHeight = 52.dp
private val NeuTopLevelLargeTitleMinHeight = 48.dp
private val NeuTopLevelLargeTitleBottomPad = 8.dp
private val NeuTabsBottomMargin = 16.dp
private val NeuTabsActionGap = 10.dp
private const val NeuTabsBarTransitionMs = 200

@Stable
internal class NeuCollapsibleTitleState(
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
internal fun rememberNeuCollapsibleTitleState(largeTitlePx: Float): NeuCollapsibleTitleState {
    val safeLimit = largeTitlePx.coerceAtLeast(1f)
    return rememberSaveable(
        safeLimit,
        saver = Saver(
            save = { it.collapseProgress },
            restore = { saved -> NeuCollapsibleTitleState(safeLimit, saved.coerceIn(0f, 1f) * safeLimit) },
        ),
    ) { NeuCollapsibleTitleState(safeLimit) }
}

@Composable
internal fun neuSettingsLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textH = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(NeuLargeTitleMinHeight, textH + NeuLargeTitleBottomPad)
}

@Composable
internal fun neuTopLevelLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textH = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(NeuTopLevelLargeTitleMinHeight, textH + NeuTopLevelLargeTitleBottomPad)
}

@Composable
internal fun NeuSettingsTopBar(
    title: String,
    onBack: () -> Unit,
    collapseProgress: () -> Float,
    actions: @Composable RowScope.() -> Unit,
    collapsible: Boolean,
) {
    val barBg = LocalSurfaceEngine.current.pageCanvasColor()
    val isForeground = LocalNavForeground.current
    Column(modifier = Modifier.fillMaxWidth().surface(pageCanvasSurface(barBg), RectangleShape)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(NeuSettingsTopBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NeumorphismControlRenderer.IconButton(onClick = { if (isForeground) onBack() }) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
            Text(
                text = title,
                style = if (collapsible) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .then(if (collapsible) Modifier.graphicsLayer { alpha = collapseProgress() } else Modifier),
            )
            actions()
        }
        if (collapsible) {
            NeumorphismControlRenderer.Divider(
                modifier = Modifier.graphicsLayer { alpha = collapseProgress() },
            )
        }
    }
}

@Composable
internal fun NeuLargeTitleHeader(
    title: String,
    collapseProgress: () -> Float,
    height: Dp,
    startPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomStart) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = startPadding, bottom = NeuLargeTitleBottomPad)
                .graphicsLayer { alpha = (1f - collapseProgress() * NeuLargeTitleFadeRate).coerceIn(0f, 1f) },
        )
    }
}

@Composable
internal fun NeuTopLevelHeader(
    title: String,
    collapseProgress: () -> Float,
    collapsible: Boolean,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    val headerHeight = if (collapsible) NeuTopLevelCollapsedHeight else NeuTopLevelExpandedHeight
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
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { alpha = ((collapseProgress() - 0.3f) / 0.7f).coerceIn(0f, 1f) },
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
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                content = topBarActions,
            )
        }
        if (collapsible) {
            NeumorphismControlRenderer.Divider(
                modifier = Modifier.graphicsLayer { alpha = collapseProgress() },
            )
        }
    }
}

@Composable
internal fun NeuTopLevelLargeTitle(
    title: String,
    collapseProgress: () -> Float,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomStart) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(bottom = NeuTopLevelLargeTitleBottomPad)
                .graphicsLayer { alpha = (1f - collapseProgress() * NeuLargeTitleFadeRate).coerceIn(0f, 1f) },
        )
    }
}

@Composable
internal fun BoxScope.NeuTabsBottomBar(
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
            expandVertically(mioTween(NeuTabsBarTransitionMs)) + fadeIn(mioTween(NeuTabsBarTransitionMs))
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            shrinkVertically(mioTween(NeuTabsBarTransitionMs)) + fadeOut(mioTween(NeuTabsBarTransitionMs))
        },
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val barPadding = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                bottom = NeuTabsBottomMargin,
            )
        if (leading == null && trailing == null) {
            NeumorphismControlRenderer.SegmentTabRow(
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
                horizontalArrangement = Arrangement.spacedBy(NeuTabsActionGap),
            ) {
                leading?.invoke()
                NeumorphismControlRenderer.SegmentTabRow(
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

internal sealed interface NeuTabsDragCommand {
    data class Drag(val pixels: Float) : NeuTabsDragCommand
    data class Settle(val targetPage: Int) : NeuTabsDragCommand
}

internal suspend fun consumeNeuTabsDragCommands(
    pagerState: PagerState,
    commands: Channel<NeuTabsDragCommand>,
    instantCut: () -> Boolean,
    settleSpec: () -> AnimationSpec<Float>,
) = coroutineScope {
    var settleJob: Job? = null
    for (first in commands) {
        var pendingDrag = 0f
        var pendingSettle: Int? = null
        when (first) {
            is NeuTabsDragCommand.Drag -> pendingDrag += first.pixels
            is NeuTabsDragCommand.Settle -> pendingSettle = first.targetPage
        }
        while (true) {
            val next = commands.tryReceive().getOrNull() ?: break
            when (next) {
                is NeuTabsDragCommand.Drag -> {
                    pendingDrag += next.pixels
                    pendingSettle = null
                }
                is NeuTabsDragCommand.Settle -> pendingSettle = next.targetPage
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
