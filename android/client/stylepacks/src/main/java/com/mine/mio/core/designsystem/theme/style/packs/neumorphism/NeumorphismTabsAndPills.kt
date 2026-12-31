package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.SegmentTabMath
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.component.rememberTabDirection
import com.mine.mio.core.designsystem.component.segmentVisibleCount
import com.mine.mio.core.designsystem.component.segmentWindowStartContinuous
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val NeuSegmentTabHeight = 36.dp
private val NeuSegmentTabInnerPad = 4.dp
private val NeuSegmentTabGap = 4.dp
private val NeuSegmentTabTextPadH = 8.dp
private val NeuSegmentTabCorner = 22.dp
private val NeuSegmentTabThumbCorner = 18.dp

private val NeuSegmentedTrackPad = 4.dp
private val NeuSegmentedItemMinH = 34.dp
private val NeuSegmentedCompactMinH = 28.dp
private val NeuSegmentedItemPadH = 8.dp
private val NeuSegmentedLedSize = 5.dp
private const val NeuSegmentedDisabledAlpha = 0.45f

private val NeuValuePillPadH = 10.dp
private val NeuValuePillPadV = 4.dp
private val NeuValuePillDotSize = 4.dp

@Composable
internal fun NeumorphismSegmentTabRowImpl(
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
    val trackShape = kit.shapes.shapeFor(NeuSegmentTabCorner)
    val thumbShape = kit.shapes.shapeFor(NeuSegmentTabThumbCorner)

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(NeuSegmentTabHeight + NeuSegmentTabInnerPad * 2),
        ) {
            val gapPx = with(density) { NeuSegmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - NeuSegmentTabInnerPad * 2).toPx() }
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

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .surface(engine.surface(SurfaceSlot.ControlInset, null), trackShape),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(NeuSegmentTabInnerPad)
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
                        .height(NeuSegmentTabHeight)
                        .surface(engine.surface(SurfaceSlot.ControlRaised, null), thumbShape),
                )
                NeumorphismSegmentLabelStrip(tabs, selected, pos, stripOffset, slotDp, hitStart, visible, onSelect)
            }
        }
    }
}

@Composable
private fun NeumorphismSegmentLabelStrip(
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
                    .height(NeuSegmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(NeuSegmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    val emphasis = SegmentTabMath.emphasis(pos, index)
                    val contentColor = lerp(scheme.onSurfaceVariant, scheme.primary, emphasis)
                    Box(
                        modifier = Modifier
                            .requiredWidth(slotDp)
                            .height(NeuSegmentTabHeight)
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
                            modifier = Modifier.padding(horizontal = NeuSegmentTabTextPadH),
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

@Composable
internal fun NeumorphismSegmentedTrack(
    modifier: Modifier,
    fullWidth: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val widthMod = if (fullWidth) Modifier.fillMaxWidth() else Modifier
    Row(
        modifier = modifier
            .then(widthMod)
            .surface(engine.surface(SurfaceSlot.ControlInset, null), pillShape)
            .padding(NeuSegmentedTrackPad),
        horizontalArrangement = Arrangement.spacedBy(NeuSegmentedTrackPad),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun NeumorphismSegmentItem(
    text: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = true,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val scheme = MaterialTheme.styleColors.colorScheme
    val activeMod = if (active) {
        Modifier.surface(engine.surface(SurfaceSlot.ControlRaised, null), pillShape)
    } else {
        Modifier
    }
    val textColor = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = NeuSegmentedDisabledAlpha)
        active -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    val minHeight = if (fullWidth) NeuSegmentedItemMinH else NeuSegmentedCompactMinH
    val innerWidthMod = if (fullWidth) Modifier.fillMaxWidth() else Modifier
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else NeuSegmentedDisabledAlpha)
            .defaultMinSize(minHeight = minHeight)
            .then(activeMod),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = innerWidthMod
                .clip(pillShape)
                .semantics { this.selected = active }
                .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
                .padding(horizontal = NeuSegmentedItemPadH, vertical = MaterialTheme.mioSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active) {
                val dotColor = scheme.primary
                Box(
                    modifier = Modifier
                        .size(NeuSegmentedLedSize)
                        .drawBehind { drawCircle(dotColor) },
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun NeumorphismValuePillImpl(text: String, modifier: Modifier) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val dotColor = MaterialTheme.styleColors.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), pillShape)
            .padding(horizontal = NeuValuePillPadH, vertical = NeuValuePillPadV),
    ) {
        Box(
            modifier = Modifier
                .size(NeuValuePillDotSize)
                .drawBehind { drawCircle(dotColor) },
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = engine.badgeContentColor(),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
