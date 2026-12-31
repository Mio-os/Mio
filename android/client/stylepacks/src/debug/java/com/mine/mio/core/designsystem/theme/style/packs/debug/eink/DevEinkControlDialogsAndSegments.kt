package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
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
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import kotlinx.coroutines.launch
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkControlRenderer
import com.mine.mio.core.designsystem.theme.style.packs.debug.EinkLineThickness
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val EinkDialogPadding = 20.dp
private val EinkDialogIconBottom = 14.dp
private val EinkDialogTitleBottom = 12.dp
private val EinkDialogTextBottom = 20.dp
private val EinkDialogButtonsMainGap = 8.dp
private val EinkDialogButtonsCrossGap = 10.dp
private val EinkSegmentTabHeight = 36.dp
private val EinkSegmentTabInnerPad = 3.dp
private val EinkSegmentTabGap = 2.dp
private val EinkSegmentTabTextPadH = 8.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DevEinkAlertDialogImpl(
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
    val scheme = MaterialTheme.styleColors.colorScheme

    BasicAlertDialog(onDismissRequest = onDismissRequest, properties = properties) {
        Box(
            modifier = modifier
                .widthIn(min = MaterialTheme.mioBaselines.dialogMinWidth, max = MaterialTheme.mioControls.dialogMaxWidthLg)
                .surface(surfaceStyle, RectangleShape, hazeState = null),
            propagateMinConstraints = true,
        ) {
            Column(modifier = Modifier.padding(EinkDialogPadding)) {
                if (icon != null) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                        Box(
                            modifier = Modifier
                                .padding(bottom = EinkDialogIconBottom)
                                .align(Alignment.CenterHorizontally),
                        ) { icon() }
                    }
                }
                if (title != null) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                            Box(
                                modifier = Modifier
                                    .padding(bottom = EinkDialogTitleBottom)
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
                                    .padding(bottom = EinkDialogTextBottom)
                                    .align(Alignment.Start),
                            ) { text() }
                        }
                    }
                }
                Box(modifier = Modifier.align(Alignment.End)) {
                    CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
                        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(EinkDialogButtonsMainGap, Alignment.End),
                                verticalArrangement = Arrangement.spacedBy(EinkDialogButtonsCrossGap),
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

private const val EinkSheetDragHandleLabel = "拖动手柄"
private const val EinkSheetDismissLabel = "关闭"
private const val EinkSheetExpandLabel = "展开"
private const val EinkSheetCollapseLabel = "收起"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevEinkModalBottomSheetImpl(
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
                                contentDescription = EinkSheetDragHandleLabel
                                dismiss(EinkSheetDismissLabel) {
                                    onDismissRequest()
                                    true
                                }
                                if (resolvedSheetState.hasExpandedState) {
                                    expand(EinkSheetExpandLabel) {
                                        scope.launch { resolvedSheetState.expand() }
                                        true
                                    }
                                }
                                if (resolvedSheetState.hasPartiallyExpandedState) {
                                    collapse(EinkSheetCollapseLabel) {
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

@Composable
internal fun DevEinkSegmentTabRowImpl(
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
    LaunchedEffect(selfTarget, position == null, selfDragging) {
        if (position == null && !selfDragging) {
            selfFollow.snapTo(selfTarget.toFloat())
        }
    }
    val pos = (position?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
    val direction = rememberTabDirection(pos)
    val engine = LocalSurfaceEngine.current
    val trackStyle = engine.surface(SurfaceSlot.BottomBar, null)
    val thumbStyle = engine.surface(SurfaceSlot.ControlRaised, null)
    val scheme = MaterialTheme.styleColors.colorScheme

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(EinkSegmentTabHeight + EinkSegmentTabInnerPad * 2),
        ) {
            val gapPx = with(density) { EinkSegmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - EinkSegmentTabInnerPad * 2).toPx() }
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
                    .padding(EinkSegmentTabInnerPad)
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
                        .height(EinkSegmentTabHeight)
                        .surface(thumbStyle, RectangleShape, hazeState = null)
                        .background(scheme.onSurface, RectangleShape),
                )
                DevEinkSegmentLabels(tabs, selected, pos, stripOffset, slotDp, hitStart, visible, onSelect)
            }
        }
    }
}

@Composable
private fun DevEinkSegmentLabels(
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
    val activeIdx = pos.roundToInt().coerceIn(0, tabs.lastIndex)
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds(),
        content = {
            Row(
                modifier = Modifier
                    .selectableGroup()
                    .offset { IntOffset(x = -stripOffset.roundToInt(), y = 0) }
                    .height(EinkSegmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(EinkSegmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    val contentColor = if (index == activeIdx) scheme.surface else scheme.onSurface
                    Box(
                        modifier = Modifier
                            .requiredWidth(slotDp)
                            .height(EinkSegmentTabHeight)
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
                            modifier = Modifier.padding(horizontal = EinkSegmentTabTextPadH),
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
