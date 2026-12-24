package com.mine.mio.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.mio.core.designsystem.component.ContainerMorphPreset
import com.mine.mio.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.mio.core.designsystem.component.computeMorphContentAlpha
import com.mine.mio.core.designsystem.component.computeMorphPopupFrame
import com.mine.mio.core.designsystem.component.drawMorphContainerFrame
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import kotlin.math.roundToInt

// 主页转场规格：直接复用 ContainerMorphPreset.FullScreen（与 MorphPopup 同一套临界阻尼弹簧 + 几何/内容淡入/阴影引擎）
private val HomeMorphPreset = ContainerMorphPreset.FullScreen
internal val HomeEnterMillis: Int = HomeMorphPreset.openDurationMillis()
internal val HomeExitMillis: Int = HomeMorphPreset.closeDurationMillis()
// 聊天页（旧内容侧）交叉淡化完成点：在场度低于此值即全透明
private const val ChatFadeBelow = 0.4f
// 回退胶囊位形（锚点未上报时的兜底，对齐真实胶囊 128×32dp + 全圆角）
private val FallbackPillWidth = 128.dp
private val FallbackPillHeight = 32.dp
private const val FallbackPillCenterX = 0.5f
private const val FallbackPillCenterY = 0.9f

// 回退胶囊矩形（锚点未上报时）：按 layer 尺寸与密度现算一个胶囊位形
internal fun fallbackPillRect(layerWidth: Float, layerHeight: Float, density: Float): Rect {
    val cx = layerWidth * FallbackPillCenterX
    val cy = layerHeight * FallbackPillCenterY
    val hw = FallbackPillWidth.value * density / 2f
    val hh = FallbackPillHeight.value * density / 2f
    return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
}

// 本页「在场度」（1 = 完全在场 / 0 = 完全离场）：取 nav3 每内容的子转场，每页各持一根，
// 预测返回 seek 直接驱动 morph；弹簧物理与 MorphPopup 同源，时长载体由同一条弹簧精确推导
@Composable
private fun pageVisibility(specFor: (EnterExitState) -> FiniteAnimationSpec<Float>): State<Float> {
    val transition = LocalNavAnimatedContentScope.current.transition
    return transition.animateFloat(
        transitionSpec = { specFor(targetState) },
        label = "pageVisibility",
    ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
}

// 主页在场度：仅 chat ↔ home 这一对演 morph（zoomNav 闸门判定）；其余转场恒 fullVisibility 参与左右滑动
@Composable
internal fun homeVisibility(zoomPair: Boolean): State<Float> =
    if (zoomPair) {
        pageVisibility { state ->
            if (state == EnterExitState.Visible) HomeMorphPreset.openSpec() else HomeMorphPreset.closeSpec()
        }
    } else {
        fullVisibility()
    }

// 聊天页在场度：与主页取同一条弹簧，保证两页同长（morph 与淡出同步）
@Composable
internal fun chatVisibility(): State<Float> = pageVisibility { state ->
    if (state == EnterExitState.PostExit) HomeMorphPreset.openSpec() else HomeMorphPreset.closeSpec()
}

// 「非 morph 转场」用的常驻在场度：恒 1 ⇒ 形态全短路、TransitionInputBlocker 恒不挂
@Composable
internal fun fullVisibility(): State<Float> = remember { mutableFloatStateOf(1f) }

// 动画期输入拦截层：转场播放期间触点一律拒收，防止 morph 期两页同框时下层聊天页吃事件穿透
@Composable
private fun TransitionInputBlocker(visible: State<Float>) {
    val blocking by remember(visible) {
        derivedStateOf { visible.value > 0f && visible.value < 1f }
    }
    if (!blocking) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            },
    )
}

// 聊天页 = 交叉淡化的旧内容侧：在场度跌破 ChatFadeBelow 即全透明（graphicsLayer 纯 alpha，完全在场时短路零开销）。
@Composable
internal fun ChatZoomPane(
    visible: State<Float>,
    onMorphActiveChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val morphActive by remember(visible) { derivedStateOf { visible.value > 0f && visible.value < 1f } }
    val currentOnMorphActiveChanged by rememberUpdatedState(onMorphActiveChanged)
    LaunchedEffect(morphActive) { currentOnMorphActiveChanged(morphActive) }
    // 退场弹簧尾帧尚未精确落 0 时若整页已被 NavDisplay 卸载，必须同步归零，杜绝外层 morphActive 永久卡死 true
    DisposableEffect(Unit) { onDispose { currentOnMorphActiveChanged(false) } }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = visible.value
                alpha = if (p >= ChatFadeBelow) 1f else (p / ChatFadeBelow).coerceIn(0f, 1f)
            },
    ) {
        content()
        TransitionInputBlocker(visible)
    }
}

// 主页 = 统一容器变形层（直接消费 MorphPopupMath 公共公式，零重复逻辑）：
// 局部坐标对齐真实胶囊 + 0.16 内快速实色显形 + EvenOdd 镂空外阴影 + min(宽比,高比) 等比缩放；
// 进度 = nav3 在场度（完整兼容系统侧滑预测返回 seek，p=1 短路零开销）。
@Composable
internal fun HomeZoomPane(
    visible: State<Float>,
    content: @Composable () -> Unit,
) {
    val anchor = LocalHomeZoomAnchor.current
    val backgroundColor = LocalSurfaceEngine.current.pageCanvasColor(MaterialTheme.colorScheme.surfaceContainerLow)
    val shadowColor = MaterialTheme.colorScheme.scrim
    val morphPath = remember { Path() }
    val shadowMorphPath = remember { Path() }
    val shadowCutoutPath = remember { Path() }
    val shadowDrawPath = remember { Path() }
    var paneOriginInRoot by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { paneOriginInRoot = it.positionInRoot() }
            .drawWithContent {
                val p = visible.value
                if (p <= 0.005f) return@drawWithContent
                if (p >= 0.999f) {
                    drawRect(backgroundColor)
                    drawContent()
                    return@drawWithContent
                }
                val rawPill = anchor?.pillRect?.takeIf { it.width > 0f && it.height > 0f }
                val localPill = rawPill?.translate(-paneOriginInRoot.x, -paneOriginInRoot.y)
                    ?: fallbackPillRect(size.width, size.height, density)
                val target = Rect(0f, 0f, size.width, size.height)
                val frame = computeMorphPopupFrame(
                    anchor = localPill,
                    target = target,
                    contentSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    progress = p,
                    anchorCornerPx = localPill.height / 2f,
                    targetCornerPx = 0f,
                )
                drawMorphContainerFrame(
                    frame = frame,
                    backgroundColor = backgroundColor,
                    shadowColor = shadowColor,
                    morphPath = morphPath,
                    shadowMorphPath = shadowMorphPath,
                    shadowCutoutPath = shadowCutoutPath,
                    shadowDrawPath = shadowDrawPath,
                )
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = visible.value
                    alpha = if (p >= 0.999f) 1f else computeMorphContentAlpha(p)
                },
        ) {
            content()
        }
        TransitionInputBlocker(visible)
    }
}
