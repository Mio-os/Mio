package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 悬浮顶/底条共享投影收口：仅对声明了正 elevation 的风格按 `Dimens.segmentTabElevation` 限高，
 * 严禁向 0dp 零阴影（如 E-Ink）或自带 `outerShadows`（新拟态/粗野主义）风格强塞 M3 阴影。 */
@Composable
internal fun floatingBarSurfaceStyle(surfaceEngine: SurfaceEngine): SurfaceStyle {
    val rawBarStyle = surfaceEngine.surface(SurfaceSlot.BottomBar, null)
    return if (rawBarStyle.elevation > 0.dp) {
        rawBarStyle.copy(elevation = minOf(rawBarStyle.elevation, Dimens.segmentTabElevation))
    } else {
        rawBarStyle
    }
}

// 公共分段页签支持点击、横拖和外部 pager 驱动，容器与轨道视觉委托当前 StylePack 的 controlRenderer.SegmentTabRow。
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
    LocalMioStyleKit.current.controlRenderer.SegmentTabRow(
        tabs = tabs,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        maxVisible = maxVisible,
        position = position,
        onPositionDrag = onPositionDrag,
        onPositionDragEnd = onPositionDragEnd,
        glassBackdrop = glassBackdrop,
    )
}

@Composable
internal fun DefaultSegmentTabRow(
    tabs: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxVisible: Int = DefaultVisibleTabs,
    position: State<Float>? = null,
    onPositionDrag: ((deltaPages: Float) -> Unit)? = null,
    onPositionDragEnd: ((targetPage: Int) -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") glassBackdrop: Backdrop? = null,
    useInsetTrack: Boolean = false,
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
    val trackShape = kit.shapes.shapeFor(Dimens.segmentTabCorner)
    val thumbShape = kit.shapes.shapeFor(Dimens.segmentTabButtonCorner)
    val trackSurfaceMod = if (useInsetTrack) {
        Modifier.surface(surfaceEngine.surface(SurfaceSlot.ControlInset, null), trackShape)
    } else {
        Modifier.surface(floatingBarSurfaceStyle(surfaceEngine), trackShape)
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(Dimens.segmentTabHeight + Dimens.segmentTabInnerPadding * 2),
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

            Box(modifier = Modifier.fillMaxSize().then(trackSurfaceMod))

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
                        .height(Dimens.segmentTabHeight)
                        .surface(
                            surfaceEngine.surface(SurfaceSlot.ControlRaised, null),
                            thumbShape,
                        ),
                )

                SegmentLabelStrip(tabs, selected, pos, stripOffset, slotDp, hitStart, visible, onSelect = onSelect)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SegmentTabRowPreview() {
    MioTheme {
        Column(modifier = Modifier.padding(Dimens.spacingL)) {
            var selected by remember { mutableIntStateOf(0) }
            SegmentTabRow(tabs = listOf("内容", "关键字", "激活"), selected = selected, onSelect = { selected = it })
        }
    }
}
