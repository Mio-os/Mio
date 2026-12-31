package com.mine.mio.core.designsystem.theme.style.packs.original

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.SegmentTabMath
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.component.rememberTabDirection
import com.mine.mio.core.designsystem.component.segmentVisibleCount
import com.mine.mio.core.designsystem.component.segmentWindowStartContinuous
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceShadowLayer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val OriginalDialogPadding = 24.dp
private val OriginalDialogIconBottom = 16.dp
private val OriginalDialogTitleBottom = 16.dp
private val OriginalDialogTextBottom = 24.dp
private val OriginalDialogButtonsMainGap = 8.dp
private val OriginalDialogButtonsCrossGap = 12.dp
private val OriginalMaxShadowRoom = 16.dp
private val OriginalSegmentTabHeight = 36.dp
private val OriginalSegmentTabInnerPadding = 4.dp
private val OriginalSegmentTabGap = 4.dp
private val OriginalSegmentTabTextPadH = 8.dp
private val OriginalSegmentTabCorner = 22.dp
private val OriginalSegmentTabThumbCorner = 18.dp
private val OriginalSegmentTabMaxElevation = 6.dp

internal fun originalOuterShadowPadding(layers: List<SurfaceShadowLayer>): PaddingValues {
    if (layers.isEmpty()) return PaddingValues(0.dp)
    var start = 0.dp
    var top = 0.dp
    var end = 0.dp
    var bottom = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        start = maxOf(start, (reach - layer.offsetX).coerceAtLeast(0.dp))
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
        end = maxOf(end, (reach + layer.offsetX).coerceAtLeast(0.dp))
        bottom = maxOf(bottom, (reach + layer.offsetY).coerceAtLeast(0.dp))
    }
    return PaddingValues(
        start = start.coerceAtMost(OriginalMaxShadowRoom),
        top = top.coerceAtMost(OriginalMaxShadowRoom),
        end = end.coerceAtMost(OriginalMaxShadowRoom),
        bottom = bottom.coerceAtMost(OriginalMaxShadowRoom),
    )
}

internal fun originalTopOuterShadowPadding(layers: List<SurfaceShadowLayer>): Dp {
    var top = 0.dp
    for (layer in layers) {
        if (layer.color.alpha <= 0f) continue
        val reach = (layer.radius + layer.spread).coerceAtLeast(0.dp)
        top = maxOf(top, (reach - layer.offsetY).coerceAtLeast(0.dp))
    }
    return top.coerceAtMost(OriginalMaxShadowRoom)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun OriginalAlertDialogImpl(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier,
    dismissButton: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    title: (@Composable () -> Unit)?,
    text: (@Composable () -> Unit)?,
    shape: Shape?,
    properties: DialogProperties,
) {
    if (!LocalNavForeground.current) return
    val resolvedShape = shape ?: LocalMioStyleKit.current.tokens.shapes.overlay
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val shadowPad = originalOuterShadowPadding(surfaceStyle.outerShadows)
    val scheme = MaterialTheme.styleColors.colorScheme

    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(modifier = Modifier.padding(shadowPad)) {
            Box(
                modifier = modifier
                    .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthLg)
                    .surface(surfaceStyle, resolvedShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(modifier = Modifier.clip(resolvedShape).padding(OriginalDialogPadding)) {
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.iconContentColor) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = OriginalDialogIconBottom)
                                    .align(Alignment.CenterHorizontally),
                            ) { icon() }
                        }
                    }
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                                Box(
                                    modifier = Modifier
                                        .padding(bottom = OriginalDialogTitleBottom)
                                        .align(if (icon == null) Alignment.Start else Alignment.CenterHorizontally),
                                ) { title() }
                            }
                        }
                    }
                    if (text != null) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(bottom = OriginalDialogTextBottom)
                                        .align(Alignment.Start),
                                ) { text() }
                            }
                        }
                    }
                    Box(modifier = Modifier.align(Alignment.End)) {
                        CompositionLocalProvider(LocalContentColor provides scheme.primary) {
                            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(OriginalDialogButtonsMainGap, Alignment.End),
                                    verticalArrangement = Arrangement.spacedBy(OriginalDialogButtonsCrossGap),
                                ) {
                                    dismissButton?.invoke()
                                    confirmButton()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OriginalSegmentTabRowImpl(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
    maxVisible: Int,
    position: State<Float>?,
    onPositionDrag: ((Float) -> Unit)?,
    onPositionDragEnd: ((Int) -> Unit)?,
) {
    val count = tabs.size
    if (count == 0) return
    val visible = segmentVisibleCount(count, maxVisible)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val lastIndex = (count - 1).toFloat()

    val selfFollow = remember { Animatable(selected.coerceIn(0, count - 1).toFloat()) }
    var selfDragging by remember { mutableStateOf(false) }
    var selfTarget by remember { mutableIntStateOf(selected.coerceIn(0, count - 1)) }
    LaunchedEffect(selected) {
        if (!selfDragging) selfTarget = selected.coerceIn(0, count - 1)
    }
    val kit = LocalMioStyleKit.current
    val instant = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    LaunchedEffect(selfTarget, position == null, selfDragging, instant) {
        if (position == null && !selfDragging) {
            selfFollow.animateTo(
                targetValue = selfTarget.toFloat(),
                animationSpec = if (instant) snap() else TabPagerScrollSpec,
            )
        }
    }
    val pos = (position?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
    val direction = rememberTabDirection(pos)
    val engine = LocalSurfaceEngine.current
    val trackShape = kit.shapes.shapeFor(OriginalSegmentTabCorner)
    val thumbShape = kit.shapes.shapeFor(OriginalSegmentTabThumbCorner)
    val rawBarStyle = engine.surface(SurfaceSlot.BottomBar, null)
    val trackStyle = if (rawBarStyle.elevation > 0.dp) {
        rawBarStyle.copy(elevation = minOf(rawBarStyle.elevation, OriginalSegmentTabMaxElevation))
    } else {
        rawBarStyle
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(OriginalSegmentTabHeight + OriginalSegmentTabInnerPadding * 2),
        ) {
            val gapPx = with(density) { OriginalSegmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - OriginalSegmentTabInnerPadding * 2).toPx() }
            val slotPx = ((innerPx - gapPx * (visible - 1)) / visible).coerceAtLeast(0f)
            val stridePx = slotPx + gapPx
            val slotDp = with(density) { slotPx.toDp() }

            val dragState = rememberDraggableState { deltaPx ->
                if (stridePx <= 0f) return@rememberDraggableState
                val deltaPages = deltaPx / stridePx
                if (onPositionDrag != null) {
                    onPositionDrag(deltaPages)
                } else if (position == null) {
                    selfDragging = true
                    scope.launch { selfFollow.snapTo((selfFollow.value + deltaPages).coerceIn(0f, lastIndex)) }
                }
            }

            val windowStart = segmentWindowStartContinuous(pos, count, visible)
            val stripOffset = windowStart * stridePx
            val localPos = pos - windowStart
            val span = SegmentTabMath.indicatorSpan(localPos, stridePx, slotPx, direction)
            val hitStart = windowStart.roundToInt().coerceIn(0, count - visible)

            Box(modifier = Modifier.fillMaxSize().surface(trackStyle, trackShape))

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(OriginalSegmentTabInnerPadding)
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStopped = { velocityPxPerSec ->
                            val target = SegmentTabMath.settlePage(pos, velocityPxPerSec, stridePx)
                                .coerceIn(0, count - 1)
                            if (onPositionDragEnd != null) {
                                onPositionDragEnd(target)
                            } else if (position == null) {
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
                        .height(OriginalSegmentTabHeight)
                        .surface(engine.surface(SurfaceSlot.ControlRaised, null), thumbShape),
                )
                OriginalSegmentLabelStrip(tabs, selected, pos, stripOffset, slotDp, hitStart, visible, onSelect = onSelect)
            }
        }
    }
}

@Composable
private fun OriginalSegmentLabelStrip(
    tabs: List<String>,
    selected: Int,
    pos: Float,
    stripOffset: Float,
    slotDp: Dp,
    hitStart: Int,
    visible: Int,
    onSelect: (Int) -> Unit,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        content = {
            Row(
                modifier = Modifier
                    .selectableGroup()
                    .offset { IntOffset(x = -stripOffset.roundToInt(), y = 0) }
                    .height(OriginalSegmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(OriginalSegmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    val emphasis = SegmentTabMath.emphasis(pos, index)
                    val contentColor = lerp(scheme.onSurfaceVariant, scheme.onSurface, emphasis)
                    Box(
                        modifier = Modifier
                            .requiredWidth(slotDp)
                            .height(OriginalSegmentTabHeight)
                            .selectable(
                                selected = index == selected,
                                enabled = index in hitStart until hitStart + visible,
                                role = Role.Tab,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = OriginalSegmentTabTextPadH),
                        )
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val row = measurables.first().measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
        layout(constraints.maxWidth, row.height) { row.place(x = 0, y = 0) }
    }
}
