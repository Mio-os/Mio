package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val SegmentTabButtonCorner = 18.dp
private val SegmentTabHeight = 36.dp
private val SegmentTabInnerPadding = 4.dp
private val SegmentTabGap = 4.dp
private const val GlassLensScaleX = 1.12f
private const val GlassLensScaleY = 1.24f
private const val GlassLabelScale = 1.06f

internal const val LIQUID_GLASS_SEGMENT_TRACK_TAG = "mio_liquid_glass_segment_track"

/**
 * 液态玻璃专属分段页签条（自持于 `LiquidGlassControlRenderer.SegmentTabRow`）：
 * 承接实时内容穿行玻璃底座、手指落点径向辉光与 API 33+ 水滴色散折射透镜，完全自持标签条渲染。
 */
@Composable
internal fun LiquidGlassSegmentTabRow(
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
    val chromaticLensNav = surfaceEngine.navUsesChromaticLens
    val lensLift = rememberGlassLensLift(
        currentPos = { (external?.value ?: selfFollow.value).coerceIn(0f, lastIndex) },
        settledTarget = selected.coerceIn(0, count - 1).toFloat(),
    )
    val pressProgress = lensLift.pressProgress
    var touchPosition by remember { mutableStateOf(Offset.Zero) }
    val onSelectTracked: (Int) -> Unit = { idx ->
        if (chromaticLensNav) lensLift.expectTarget(idx.toFloat())
        onSelect(idx)
    }
    val fallbackBg = surfaceEngine.pageCanvasColor()
    val resolvedBackdrop = glassBackdrop ?: rememberCanvasBackdrop { drawRect(fallbackBg) }
    val tabsBackdrop = if (chromaticLensNav) rememberLayerBackdrop() else null
    val combinedBackdrop = if (tabsBackdrop != null) {
        rememberCombinedBackdrop(resolvedBackdrop, tabsBackdrop)
    } else {
        null
    }

    val thumbShape = kit.shapes.shapeFor(SegmentTabButtonCorner)
    val effectivePressProgress: () -> Float = { if (instantCut) 0f else pressProgress.value }
    val trackSurfaceMod = run {
        val baseGlass = Modifier.liquidGlassNavBar(
            backdrop = resolvedBackdrop,
            pressProgress = { if (chromaticLensNav) effectivePressProgress() else 0f },
        )
        if (chromaticLensNav) {
            baseGlass.liquidGlassTouchGlow(
                pressProgress = effectivePressProgress,
                touchPosition = { touchPosition },
            )
        } else {
            baseGlass
        }
    }

    val touchTrackMod = if (chromaticLensNav) {
        Modifier.pointerInput(lensLift) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touchPosition = down.position
                lensLift.onPressDown()
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        touchPosition = change.position
                        if (!change.pressed) break
                    }
                } finally {
                    lensLift.onPressRelease()
                }
            }
        }
    } else {
        Modifier
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxWidth()
                .height(SegmentTabHeight + SegmentTabInnerPadding * 2)
                .then(touchTrackMod),
        ) {
            val gapPx = with(density) { SegmentTabGap.toPx() }
            val innerPx = with(density) { (maxWidth - SegmentTabInnerPadding * 2).toPx() }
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
                    .testTag(LIQUID_GLASS_SEGMENT_TRACK_TAG)
                    .then(trackSurfaceMod),
            )

            if (tabsBackdrop != null && combinedBackdrop != null) {
                Box(
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .fillMaxSize()
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .liquidGlassNavBar(
                            backdrop = resolvedBackdrop,
                            pressProgress = effectivePressProgress,
                            samplingLayer = true,
                        )
                        .liquidGlassTouchGlow(
                            pressProgress = effectivePressProgress,
                            touchPosition = { touchPosition },
                        )
                        .padding(SegmentTabInnerPadding),
                ) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val s = lerp(1f, GlassLabelScale, effectivePressProgress())
                            scaleX = s
                            scaleY = s
                        },
                    ) {
                        LiquidGlassSegmentLabelStrip(
                            tabs = tabs,
                            selected = selected,
                            pos = pos,
                            stripOffset = stripOffset,
                            slotDp = slotDp,
                            hitStart = hitStart,
                            visible = visible,
                            onSelect = null,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(SegmentTabInnerPadding)
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStopped = { velocityPxPerSec ->
                            val target = SegmentTabMath.settlePage(pos, velocityPxPerSec, stridePx)
                                .coerceIn(0, count - 1)
                            lensLift.expectTarget(target.toFloat())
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
                if (!chromaticLensNav) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                            .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                            .height(SegmentTabHeight)
                            .surface(
                                surfaceEngine.surface(SurfaceSlot.ControlRaised, null),
                                thumbShape,
                            ),
                    )
                }

                LiquidGlassSegmentLabelStrip(
                    tabs = tabs,
                    selected = selected,
                    pos = pos,
                    stripOffset = stripOffset,
                    slotDp = slotDp,
                    hitStart = hitStart,
                    visible = visible,
                    onSelect = onSelectTracked,
                )

                if (tabsBackdrop != null && combinedBackdrop != null) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(x = span.left.roundToInt(), y = 0) }
                            .width(with(density) { span.width.coerceAtLeast(0f).toDp() })
                            .height(SegmentTabHeight)
                            .liquidGlassInteractiveLens(
                                backdrop = combinedBackdrop,
                                pressProgress = effectivePressProgress,
                                scaleXProvider = { lerp(1f, GlassLensScaleX, effectivePressProgress()) },
                                scaleYProvider = { lerp(1f, GlassLensScaleY, effectivePressProgress()) },
                            ),
                    )
                }
            }
        }
    }
}
