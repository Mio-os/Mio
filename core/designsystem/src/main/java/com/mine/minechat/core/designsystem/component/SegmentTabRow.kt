package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentEnforcement
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.model.NavBarMode
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SelfFollowDamping = 0.82f
private const val SelfFollowStiffness = 900f
private const val GlassLensScaleX = 1.12f
private const val GlassLensScaleY = 1.24f
private const val GlassLabelScale = 1.06f
internal const val DefaultVisibleTabs = 3

// 分段页签条（全仓唯一公共导航滑块）：支持点击、横拖（内置自驱动 + 外部 pager 驱动）、elastic 拉伸，
// 玻璃模式下自动升级为三层液态玻璃透镜（按住/拖动放大 + 彩虹色散折射文字 + 高光 + 落点光晕）。
@Composable
fun SegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = DefaultVisibleTabs,
    position: State<Float>? = null,
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
    glassBackdrop: Backdrop? = null,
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
    LaunchedEffect(selfTarget, external == null, selfDragging) {
        if (external == null && !selfDragging) {
            selfFollow.animateTo(
                targetValue = selfTarget.toFloat(),
                animationSpec = spring(dampingRatio = SelfFollowDamping, stiffness = SelfFollowStiffness),
            )
        }
    }
    val pos = (external?.value ?: selfFollow.value).coerceIn(0f, lastIndex)
    val direction = rememberTabDirection(pos)
    val glassNav = LocalNavBarMode.current == NavBarMode.Glass
    val pressProgress = remember { Animatable(0f) }
    var touchPosition by remember { mutableStateOf(Offset.Zero) }
    val fallbackBg = MaterialTheme.colorScheme.surfaceContainerLow
    val resolvedBackdrop = if (glassNav) {
        glassBackdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    } else null
    val tabsBackdrop = if (glassNav) rememberLayerBackdrop() else null
    val combinedBackdrop = if (resolvedBackdrop != null && tabsBackdrop != null) {
        rememberCombinedBackdrop(resolvedBackdrop, tabsBackdrop)
    } else null

    val trackSurfaceMod = if (resolvedBackdrop != null) {
        Modifier
            .liquidGlassNavBar(backdrop = resolvedBackdrop, pressProgress = { pressProgress.value })
            .liquidGlassTouchGlow(pressProgress = { pressProgress.value }, touchPosition = { touchPosition })
    } else {
        Modifier
            .shadow(elevation = Dimens.segmentTabElevation, shape = RoundedCornerShape(Dimens.segmentTabCorner))
            .clip(RoundedCornerShape(Dimens.segmentTabCorner))
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), RoundedCornerShape(Dimens.segmentTabCorner))
    }

    val touchTrackMod = if (glassNav) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touchPosition = down.position
                scope.launch { pressProgress.animateTo(1f, spring(0.65f, 360f)) }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    touchPosition = change.position
                    if (!change.pressed) break
                }
                scope.launch { pressProgress.animateTo(0f, spring(0.72f, 340f)) }
            }
        }
    } else Modifier

    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides false) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(Dimens.segmentTabHeight + Dimens.segmentTabInnerPadding * 2)
                .then(touchTrackMod),
        ) {
            val gapPx = with(density) { Dimens.segmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - Dimens.segmentTabInnerPadding * 2).toPx() }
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

            // Layer 1：可见导航栏底座（铺满含内边距的整条药丸轨道）
            Box(modifier = Modifier.fillMaxSize().then(trackSurfaceMod))

            if (resolvedBackdrop != null && tabsBackdrop != null && combinedBackdrop != null) {
                // Layer 2：满尺寸纯绘制门板采样层（与 Layer 1 药丸完全同框；不挂 clickable，防透镜戳穿露出清晰底图）
                Box(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .fillMaxSize()
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .liquidGlassNavBar(backdrop = resolvedBackdrop, pressProgress = { pressProgress.value }, samplingLayer = true)
                        .liquidGlassTouchGlow(pressProgress = { pressProgress.value }, touchPosition = { touchPosition })
                        .padding(Dimens.segmentTabInnerPadding),
                ) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val s = lerp(1f, GlassLabelScale, pressProgress.value)
                        scaleX = s; scaleY = s
                    }) {
                        SegmentLabelStrip(tabs, pos, stripOffset, slotDp, hitStart, visible, onSelect = null)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Dimens.segmentTabInnerPadding)
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStopped = { velocityPxPerSec ->
                            val target = SegmentTabMath.settlePage(pos, velocityPxPerSec, stridePx)
                                .coerceIn(0, count - 1)
                            if (onPositionDragEnd != null) {
                                onPositionDragEnd(target)
                            } else if (external == null) {
                                // 先更新 selfTarget 再结束拖拽，避免松手瞬间用旧 selected 触发一次往回弹的动画
                                selfTarget = target
                                selfDragging = false
                                onSelect(target)
                            }
                        },
                    ),
            ) {
                if (!glassNav) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                            .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                            .height(Dimens.segmentTabHeight)
                            .clip(RoundedCornerShape(Dimens.segmentTabButtonCorner))
                            .surface(solidStyle(SchemeColorSlot.SurfaceBright), RoundedCornerShape(Dimens.segmentTabButtonCorner)),
                    )
                }

                SegmentLabelStrip(tabs, pos, stripOffset, slotDp, hitStart, visible, onSelect = onSelect)

                if (tabsBackdrop != null && combinedBackdrop != null) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                            .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                            .height(Dimens.segmentTabHeight)
                            .liquidGlassInteractiveLens(
                                backdrop = combinedBackdrop,
                                pressProgress = { pressProgress.value },
                                scaleXProvider = { lerp(1f, GlassLensScaleX, pressProgress.value) },
                                scaleYProvider = { lerp(1f, GlassLensScaleY, pressProgress.value) },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SegmentLabelStrip(
    tabs: List<String>,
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
                    .offset { IntOffset(x = -stripOffset.roundToInt(), y = 0) }
                    .height(Dimens.segmentTabHeight),
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabGap),
            ) {
                tabs.forEachIndexed { index, title ->
                    TabCell(
                        title = title,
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

@Preview(showBackground = true)
@Composable
private fun SegmentTabRowPreview() {
    MineChatTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            var selected by remember { mutableIntStateOf(0) }
            SegmentTabRow(tabs = listOf("内容", "关键字", "激活"), selected = selected, onSelect = { selected = it })
        }
    }
}
