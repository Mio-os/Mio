package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.DefaultVisibleTabs
import com.mine.mio.core.designsystem.component.SegmentTabMath
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.component.rememberTabDirection
import com.mine.mio.core.designsystem.component.segmentVisibleCount
import com.mine.mio.core.designsystem.component.segmentWindowStartContinuous
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val OpaqueSegmentTabTrackCorner = 22.dp
private val OpaqueSegmentTabButtonCorner = 18.dp
private val OpaqueSegmentTabHeight = 36.dp
private val OpaqueSegmentTabInnerPadding = 4.dp
private val OpaqueSegmentTabGap = 4.dp
private val OpaqueSegmentTabTextPaddingH = 12.dp
private val OpaqueSegmentTrackMaxElevation = 6.dp

/**
 * 液态玻璃禁用玻璃降级态（`allowGlass == false`）的纯不透明超椭圆分段页签条：
 * 严禁挂载 `LIQUID_GLASS_SEGMENT_TRACK_TAG` 或任何 `com.kyant.backdrop.*` 修饰器。
 */
@Composable
internal fun LiquidGlassOpaqueSegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = DefaultVisibleTabs,
    position: State<Float>? = null,
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
) {
    val count = tabs.size
    if (count == 0) return
    val visible = segmentVisibleCount(count, maxVisible)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val lastIndex = (count - 1).toFloat()

    val selfFollow = remember { Animatable(selected.coerceIn(0, count - 1).toFloat()) }
    val external = position
    var selfDragging by remember { mutableStateOf(false) }
    var selfTarget by remember { mutableIntStateOf(selected.coerceIn(0, count - 1)) }
    LaunchedEffect(selected) {
        if (!selfDragging) selfTarget = selected.coerceIn(0, count - 1)
    }
    val kit = LocalMioStyleKit.current
    val instantCut = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    LaunchedEffect(selfTarget, external == null, selfDragging, instantCut) {
        if (external == null && !selfDragging) {
            selfFollow.animateTo(
                targetValue = selfTarget.toFloat(),
                animationSpec = if (instantCut) snap() else TabPagerScrollSpec,
            )
        }
    }
    val pos = (external?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
    val direction = rememberTabDirection(pos)
    val surfaceEngine = LocalSurfaceEngine.current
    val trackShape = kit.shapes.shapeFor(OpaqueSegmentTabTrackCorner)
    val thumbShape = kit.shapes.shapeFor(OpaqueSegmentTabButtonCorner)
    val rawBarStyle = surfaceEngine.surface(SurfaceSlot.BottomBar, null)
    val trackStyle = if (rawBarStyle.elevation > 0.dp) {
        rawBarStyle.copy(elevation = minOf(rawBarStyle.elevation, OpaqueSegmentTrackMaxElevation))
    } else {
        rawBarStyle
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(OpaqueSegmentTabHeight + OpaqueSegmentTabInnerPadding * 2),
        ) {
            val gapPx = with(density) { OpaqueSegmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - OpaqueSegmentTabInnerPadding * 2).toPx() }
            val slotPx = ((innerPx - gapPx * (visible - 1)) / visible).coerceAtLeast(0f)
            val stridePx = slotPx + gapPx
            val slotDp = with(density) { slotPx.toDp() }

            val dragState = rememberDraggableState { deltaPx ->
                if (stridePx <= 0f) return@rememberDraggableState
                val deltaPages = deltaPx / stridePx
                if (onPositionDrag != null) {
                    onPositionDrag(deltaPages)
                } else if (external == null) {
                    selfDragging = true
                    scope.launch { selfFollow.snapTo((selfFollow.value + deltaPages).coerceIn(0f, lastIndex)) }
                }
            }

            val windowStart = segmentWindowStartContinuous(pos, count, visible)
            val stripOffset = windowStart * stridePx
            val localPos = pos - windowStart
            val span = SegmentTabMath.indicatorSpan(localPos, stridePx, slotPx, direction)
            val hitStart = windowStart.roundToInt().coerceIn(0, count - visible)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .surface(trackStyle, trackShape),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(OpaqueSegmentTabInnerPadding)
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStopped = { velocityPxPerSec ->
                            val target = SegmentTabMath.settlePage(pos, velocityPxPerSec, stridePx)
                                .coerceIn(0, count - 1)
                            if (onPositionDragEnd != null) {
                                onPositionDragEnd(target)
                            } else if (external == null) {
                                selfTarget = target
                                selfDragging = false
                                onSelect(target)
                            }
                        },
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                        .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                        .height(OpaqueSegmentTabHeight)
                        .surface(
                            surfaceEngine.surface(SurfaceSlot.ControlRaised, null),
                            thumbShape,
                        ),
                )

                LiquidGlassSegmentLabelStrip(
                    tabs = tabs,
                    selected = selected,
                    pos = pos,
                    stripOffset = stripOffset,
                    slotDp = slotDp,
                    hitStart = hitStart,
                    visible = visible,
                    onSelect = onSelect,
                )
            }
        }
    }
}

@Composable
internal fun LiquidGlassSegmentLabelStrip(
    tabs: List<String>,
    selected: Int,
    pos: Float,
    stripOffset: Float,
    slotDp: Dp,
    hitStart: Int,
    visible: Int,
    onSelect: ((Int) -> Unit)?,
) {
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        content = {
            Row(
                modifier = Modifier
                    .then(if (onSelect != null) Modifier.selectableGroup() else Modifier)
                    .offset { IntOffset(x = -stripOffset.roundToInt(), y = 0) }
                    .height(OpaqueSegmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(OpaqueSegmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    LiquidGlassSegmentTabCell(
                        title = title,
                        selected = index == selected,
                        emphasis = SegmentTabMath.emphasis(pos, index),
                        slotWidth = slotDp,
                        enabled = index in hitStart until hitStart + visible,
                        onClick = onSelect?.let { fn -> { fn(index) } },
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val row = measurables.first().measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
        layout(constraints.maxWidth, row.height) { row.place(x = 0, y = 0) }
    }
}

@Composable
private fun LiquidGlassSegmentTabCell(
    title: String,
    selected: Boolean,
    emphasis: Float,
    slotWidth: Dp,
    enabled: Boolean,
    onClick: (() -> Unit)?,
) {
    val contentColor = lerp(
        MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        MaterialTheme.styleColors.colorScheme.onSurface,
        emphasis,
    )
    Box(
        modifier = Modifier
            .requiredWidth(slotWidth)
            .height(OpaqueSegmentTabHeight)
            .then(
                if (onClick != null) {
                    Modifier.selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.Tab,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = OpaqueSegmentTabTextPaddingH),
        )
    }
}
