package com.mine.minechat.navigation

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.mine.minechat.core.designsystem.component.HomeZoomAnchor
import com.mine.minechat.core.designsystem.component.LocalHomeZoomAnchor

// 主页转场参数：Container Transform 同款——形状自胶囊矩形逐帧 morph 至全屏 + 内容等比缩放居中对齐 + 新旧交叉淡化
internal const val HomeEnterMillis = 280   // 进 Home 时长
internal const val HomeExitMillis = 220    // 回 Chat 时长（镜像回放）
// 形状内容淡入速度倍率（进场 40% 即全不透明——交叉淡化的「新页」侧）
private const val HomeAlphaSpeed = 2.5f
// 聊天页（旧内容侧）交叉淡化完成点：在场度低于此值即全透明
private const val ChatFadeBelow = 0.4f
// 内容等比缩放下限（防极端小锚点导致 0 缩放矩阵奇异）
private const val MinContentScale = 0.05f
// 回退胶囊位形（锚点未上报时的兜底，对齐真实胶囊 128×32dp + 全圆角）
private val FallbackPillWidth = 128.dp
private val FallbackPillHeight = 32.dp
private const val FallbackPillCenterX = 0.5f   // 横向居中
private const val FallbackPillCenterY = 0.9f    // 靠底，胶囊大致位置

// 主页 morph 单帧几何：外框圆角矩形 + 内容等比缩放（scaleX == scaleY）与中心对齐位移
internal data class HomeZoomFrame(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val radius: Float,
    val scale: Float,
    val translateX: Float,
    val translateY: Float,
)

// 计算主页 morph 单帧几何：内容保持 1:1 纵横比按外框宽占比等比缩放，并与外框中心对齐（p=1 退化为恒等变换）
internal fun computeHomeZoomFrame(
    pill: Rect,
    layerWidth: Float,
    layerHeight: Float,
    progress: Float,
): HomeZoomFrame {
    val p = progress.coerceIn(0f, 1f)
    val left = lerp(pill.left, 0f, p)
    val top = lerp(pill.top, 0f, p)
    val right = lerp(pill.right, layerWidth, p)
    val bottom = lerp(pill.bottom, layerHeight, p)
    val radius = lerp(pill.height / 2f, 0f, p)
    val rectWidth = (right - left).coerceAtLeast(1f)
    val scale = if (layerWidth > 0f) (rectWidth / layerWidth).coerceIn(MinContentScale, 1f) else 1f
    val rectCenterX = (left + right) / 2f
    val rectCenterY = (top + bottom) / 2f
    val translateX = rectCenterX - (layerWidth / 2f) * scale
    val translateY = rectCenterY - (layerHeight / 2f) * scale
    return HomeZoomFrame(left, top, right, bottom, radius, scale, translateX, translateY)
}

// 回退胶囊矩形（锚点未上报时）：按 layer 尺寸与密度现算一个胶囊位形
internal fun fallbackPillRect(layerWidth: Float, layerHeight: Float, density: Float): Rect {
    val cx = layerWidth * FallbackPillCenterX
    val cy = layerHeight * FallbackPillCenterY
    val hw = FallbackPillWidth.value * density / 2f
    val hh = FallbackPillHeight.value * density / 2f
    return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
}

// 本页「在场度」（1 = 完全在场 / 0 = 完全离场）：取 nav3 每内容的子转场，每页各持一根，
// 预测返回 seek 直接驱动 morph；时长须与 NavTransitions.HomePush/HomePop 载体同值
@Composable
private fun pageVisibility(millisFor: (EnterExitState) -> Int): State<Float> {
    val transition = LocalNavAnimatedContentScope.current.transition
    return transition.animateFloat(
        transitionSpec = { tween(millisFor(targetState), easing = FastOutSlowInEasing) },
        label = "pageVisibility",
    ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
}

// 主页在场度：仅 chat ↔ home 这一对演 morph（zoomNav 闸门判定）；其余转场恒 fullVisibility 参与左右滑动
@Composable
internal fun homeVisibility(zoomPair: Boolean): State<Float> =
    if (zoomPair) {
        pageVisibility { state ->
            if (state == EnterExitState.Visible) HomeEnterMillis else HomeExitMillis
        }
    } else {
        fullVisibility()
    }

// 聊天页在场度：时长与主页反向取值，保证同一段转场里两页同长（morph 与淡出同步）
@Composable
internal fun chatVisibility(): State<Float> = pageVisibility { state ->
    if (state == EnterExitState.PostExit) HomeEnterMillis else HomeExitMillis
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
// onMorphActiveChanged 上报 morph 进行中，供壳层启用 PredictiveBackHandler 拦截转场空窗期手势
@Composable
internal fun ChatZoomPane(
    visible: State<Float>,
    onMorphActiveChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val morphActive by remember(visible) { derivedStateOf { visible.value > 0f && visible.value < 1f } }
    LaunchedEffect(morphActive) { onMorphActiveChanged(morphActive) }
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

// 主页 = morph 形状层：bounds 自胶囊矩形逐帧 lerp 至全屏，内容在 clip 内按外框宽占比等比缩放并居中对齐，
// 零重排直接由微缩窗口长成全屏（告别「拉开帷幕」）；进度 = 各页在场度（兼容预测返回 seek）
@Composable
internal fun HomeZoomPane(
    visible: State<Float>,
    content: @Composable () -> Unit,
) {
    val anchor = LocalHomeZoomAnchor.current
    val backgroundColor = MaterialTheme.colorScheme.surfaceContainerLow
    val morphPath = remember { Path() }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = (visible.value * HomeAlphaSpeed).coerceIn(0f, 1f) }
            .drawWithContent {
                val p = visible.value
                if (p <= 0f) return@drawWithContent
                if (p >= 1f) {
                    // 完全在场短路：整页底色 + 内容（无 clip/transform 开销）
                    drawRect(backgroundColor)
                    drawContent()
                    return@drawWithContent
                }
                val pill = anchor?.pillRect?.takeIf { it.width > 0f && it.height > 0f }
                    ?: fallbackPillRect(size.width, size.height, density)
                val frame = computeHomeZoomFrame(pill, size.width, size.height, p)
                morphPath.rewind()
                morphPath.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        frame.left, frame.top, frame.right, frame.bottom, frame.radius, frame.radius,
                    ),
                )
                clipPath(morphPath) {
                    drawRect(backgroundColor)
                    withTransform({
                        translate(left = frame.translateX, top = frame.translateY)
                        scale(scaleX = frame.scale, scaleY = frame.scale, pivot = Offset.Zero)
                    }) {
                        this@drawWithContent.drawContent()
                    }
                }
            },
    ) {
        content()
        TransitionInputBlocker(visible)
    }
}
