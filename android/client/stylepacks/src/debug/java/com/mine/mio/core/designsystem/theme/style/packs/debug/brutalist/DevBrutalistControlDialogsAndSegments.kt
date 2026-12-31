package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet as M3ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.SegmentTabMath
import com.mine.mio.core.designsystem.component.rememberTabDirection
import com.mine.mio.core.designsystem.component.segmentVisibleCount
import com.mine.mio.core.designsystem.component.segmentWindowStartContinuous
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceShadowLayer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevBrutalistControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.currentBrutalistBorderWidth
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val BrutalistDialogPadding = 20.dp
private val BrutalistDialogIconBottom = 14.dp
private val BrutalistDialogTitleBottom = 12.dp
private val BrutalistDialogTextBottom = 20.dp
private val BrutalistDialogButtonsMainGap = 8.dp
private val BrutalistDialogButtonsCrossGap = 10.dp
private val BrutalistMaxShadowRoom = 12.dp
private val BrutalistSegmentTabHeight = 36.dp
private val BrutalistSegmentTabInnerPad = 4.dp
private val BrutalistSegmentTabGap = 4.dp
private val BrutalistSegmentTabTextPadH = 8.dp
private const val BrutalistSegmentStepMs = 120

internal fun devBrutalistOuterShadowPadding(layers: List<SurfaceShadowLayer>): PaddingValues {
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
        start = start.coerceAtMost(BrutalistMaxShadowRoom),
        top = top.coerceAtMost(BrutalistMaxShadowRoom),
        end = end.coerceAtMost(BrutalistMaxShadowRoom),
        bottom = bottom.coerceAtMost(BrutalistMaxShadowRoom),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DevBrutalistAlertDialogImpl(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier,
    dismissButton: (@Composable () -> Unit)?,
    icon: (@Composable () -> Unit)?,
    title: (@Composable () -> Unit)?,
    text: (@Composable () -> Unit)?,
    @Suppress("UNUSED_PARAMETER") shape: Shape?,
    properties: DialogProperties,
) {
    if (!LocalNavForeground.current) return
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val shadowPad = devBrutalistOuterShadowPadding(surfaceStyle.outerShadows)
    val scheme = MaterialTheme.styleColors.colorScheme

    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(modifier = Modifier.padding(shadowPad)) {
            Box(
                modifier = modifier
                    .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthLg)
                    .surface(surfaceStyle, RectangleShape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                Column(modifier = Modifier.padding(BrutalistDialogPadding)) {
                    if (icon != null) {
                        CompositionLocalProvider(LocalContentColor provides scheme.primary) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = BrutalistDialogIconBottom)
                                    .align(Alignment.CenterHorizontally),
                            ) { icon() }
                        }
                    }
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                            ProvideTextStyle(MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)) {
                                Box(
                                    modifier = Modifier
                                        .padding(bottom = BrutalistDialogTitleBottom)
                                        .align(if (icon == null) Alignment.Start else Alignment.CenterHorizontally),
                                ) { title() }
                            }
                        }
                    }
                    if (text != null) {
                        CompositionLocalProvider(LocalContentColor provides scheme.onSurfaceVariant) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(bottom = BrutalistDialogTextBottom)
                                        .align(Alignment.Start),
                                ) { text() }
                            }
                        }
                    }
                    Box(modifier = Modifier.align(Alignment.End)) {
                        CompositionLocalProvider(LocalContentColor provides scheme.primary) {
                            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(BrutalistDialogButtonsMainGap, Alignment.End),
                                    verticalArrangement = Arrangement.spacedBy(BrutalistDialogButtonsCrossGap),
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

private const val BrutalistSheetDragHandleLabel = "拖动手柄"
private const val BrutalistSheetDismissLabel = "关闭"
private const val BrutalistSheetExpandLabel = "展开"
private const val BrutalistSheetCollapseLabel = "收起"
private val BrutalistSheetMaxShadowRoom = 16.dp

private fun brutalistTopOuterShadowPadding(shadows: List<SurfaceShadowLayer>): Dp {
    var maxUp = 0f
    for (layer in shadows) {
        val reach = (layer.radius.value + layer.spread.value - layer.offsetY.value).coerceAtLeast(0f)
        if (reach > maxUp) maxUp = reach
    }
    return maxUp.coerceAtMost(BrutalistSheetMaxShadowRoom.value).dp
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevBrutalistModalBottomSheetImpl(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    sheetState: SheetState?,
    @Suppress("UNUSED_PARAMETER") shape: Shape?,
    containerColor: Color?,
    dragHandle: (@Composable () -> Unit)?,
    contentWindowInsets: (@Composable () -> WindowInsets)?,
    properties: ModalBottomSheetProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalNavForeground.current) return
    val rawSurfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val surfaceStyle = if (containerColor != null) {
        rawSurfaceStyle.copy(fill = SurfaceFill.Solid(containerColor))
    } else {
        rawSurfaceStyle
    }
    val resolvedSheetState = sheetState ?: rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val resolvedInsets = contentWindowInsets ?: { BottomSheetDefaults.windowInsets }
    val topShadowPad = brutalistTopOuterShadowPadding(surfaceStyle.outerShadows)

    M3ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = resolvedSheetState,
        shape = RectangleShape,
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        tonalElevation = 0.dp,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
        properties = properties,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topShadowPad),
            propagateMinConstraints = true,
        ) {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .surface(surfaceStyle, RectangleShape, hazeState = null, openBottom = true),
                propagateMinConstraints = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(resolvedInsets()),
                ) {
                    if (dragHandle != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = BrutalistSheetDragHandleLabel
                                    dismiss(BrutalistSheetDismissLabel) {
                                        onDismissRequest()
                                        true
                                    }
                                    if (resolvedSheetState.hasExpandedState) {
                                        expand(BrutalistSheetExpandLabel) {
                                            scope.launch { resolvedSheetState.expand() }
                                            true
                                        }
                                    }
                                    if (resolvedSheetState.hasPartiallyExpandedState) {
                                        collapse(BrutalistSheetCollapseLabel) {
                                            scope.launch { resolvedSheetState.partialExpand() }
                                            true
                                        }
                                    }
                                },
                        ) { dragHandle() }
                    }
                    content()
                }
            }
        }
    }
}

@Composable
internal fun DevBrutalistSegmentTabRowImpl(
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
    val stepSpec = mioTween<Float>(BrutalistSegmentStepMs)
    LaunchedEffect(selfTarget, position == null, selfDragging, instant) {
        if (position == null && !selfDragging) {
            selfFollow.animateTo(
                targetValue = selfTarget.toFloat(),
                animationSpec = if (instant) snap() else stepSpec,
            )
        }
    }
    val pos = (position?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
    val direction = rememberTabDirection(pos)
    val engine = LocalSurfaceEngine.current
    val trackStyle = engine.surface(SurfaceSlot.BottomBar, null)
    val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(BrutalistSegmentTabHeight + BrutalistSegmentTabInnerPad * 2),
        ) {
            val gapPx = with(density) { BrutalistSegmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - BrutalistSegmentTabInnerPad * 2).toPx() }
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

            Box(modifier = Modifier.fillMaxSize().surface(trackStyle, RectangleShape, hazeState = null))

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(BrutalistSegmentTabInnerPad)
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
                        .height(BrutalistSegmentTabHeight)
                        .surface(thumbStyle, RectangleShape, hazeState = null)
                        .background(MaterialTheme.styleColors.colorScheme.primaryContainer, RectangleShape),
                )
                DevBrutalistSegmentLabels(tabs, selected, pos, stripOffset, slotDp, hitStart, visible, onSelect)
            }
        }
    }
}

@Composable
private fun DevBrutalistSegmentLabels(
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
                    .height(BrutalistSegmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(BrutalistSegmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    val emphasis = SegmentTabMath.emphasis(pos, index)
                    val contentColor = lerp(scheme.onSurface, scheme.onPrimaryContainer, emphasis)
                    Box(
                        modifier = Modifier
                            .requiredWidth(slotDp)
                            .height(BrutalistSegmentTabHeight)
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
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = BrutalistSegmentTabTextPadH),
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
