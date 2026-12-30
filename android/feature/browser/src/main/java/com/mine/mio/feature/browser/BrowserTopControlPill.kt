package com.mine.mio.feature.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.PI
import kotlin.math.sin

private val PillDotSpreadGain = 2.6.dp
private val PillDotHoldShrink = 1.2.dp
private val PillDotMinGap = 2.dp
private val DefaultBreathingDotRadius = 2.dp
private val DefaultBreathingDotGap = 3.dp
private val BreathingDotsCanvasPad = 4.dp

private const val DotsAlphaTransitionMillis = 160
private const val DotsSpreadTransitionMillis = 140

private val HandleTouchWidth = 68.dp
private val MenuActionSize = 34.dp
private const val TopHandleSwapMillis = 160

internal const val TopHandleFadeStartScale = .42f
internal const val TopHandleMenuMinScale = .48f
internal const val TopHandleFullVisibleScale = .54f
private const val TopHandleMaxVisualScale = .94f
private const val WaveCycleDurationMs = 1350
private const val WaveDotStagger = 0.17f
private const val WaveActiveSpan = 0.46f

internal data class BrowserTopHandleVisual(
    val alpha: Float,
    val dotRadiusDp: Float,
    val dotGapDp: Float,
    val menuAllowed: Boolean,
)

// 顶部三点动态视觉：全屏不显示；缩太小时渐隐且禁长按菜单；放大超过阈值后渐显并随窗口尺寸平滑变化。
internal fun browserTopHandleVisual(scale: Float, maximized: Boolean): BrowserTopHandleVisual {
    if (maximized) return BrowserTopHandleVisual(0f, 0f, 0f, menuAllowed = false)
    val alpha = ((scale - TopHandleFadeStartScale) / (TopHandleFullVisibleScale - TopHandleFadeStartScale))
        .coerceIn(0f, 1f)
    val growth = ((scale - TopHandleFadeStartScale) / (TopHandleMaxVisualScale - TopHandleFadeStartScale))
        .coerceIn(0f, 1f)
    return BrowserTopHandleVisual(
        alpha = alpha,
        dotRadiusDp = 1.9f + .8f * growth,
        dotGapDp = 3.8f + 2.6f * growth,
        menuAllowed = scale >= TopHandleMenuMinScale,
    )
}

/**
 * 依次波浪呼吸强度（第 1 → 第 2 → 第 3 点依次平滑起伏，返回 `[0f, 1f]`）：
 * 纯函数便于单测锁定错峰顺序与数值边界。
 */
internal fun sequentialDotWaveIntensity(phase: Float, dotIndex: Int): Float {
    val normPhase = ((phase % 1f) + 1f) % 1f
    val local = ((normPhase - dotIndex * WaveDotStagger) % 1f + 1f) % 1f
    if (local >= WaveActiveSpan) return 0f
    return sin((local / WaveActiveSpan) * PI).toFloat().coerceIn(0f, 1f)
}

// 小窗顶部居中极简三点控制区：拖动 1:1 移窗，静止长按展开「最大化 / 最小化 / 关闭 / 取消」胶囊；
// AI 操控中三点按 1 → 2 → 3 顺序柔和循环呼吸（零多余文字标签）。
@Composable
internal fun BrowserTopControlPill(
    state: BrowserPanelState,
    window: BrowserWindowState,
    area: BrowserWindowSize,
    scale: Float,
    maximized: Boolean,
    onToggleMaximize: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onMoveFrom: (BrowserWindowGeometry, Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visual = browserTopHandleVisual(scale, maximized)
    LaunchedEffect(maximized, visual.menuAllowed) {
        if (maximized || !visual.menuAllowed) window.topMenuExpanded = false
    }
    if (maximized) return

    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    val dragDesc = stringResource(R.string.browser_window_drag)
    val gestureMod = Modifier.browserTopHandleGesture(
        window = window,
        menuAllowed = visual.menuAllowed,
        onDragStart = {
            window.topMenuExpanded = false
            window.overflowMenuOpen = false
            val next = window.geometry.beginMove(area)
            window.geometry = next
            next
        },
        onDrag = { anchor, total -> onMoveFrom(anchor, total.x, total.y) },
        onDragStateChange = { dragging = it },
        onHoldProgress = { holdProgress = it },
        onLongPress = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            window.overflowMenuOpen = false
            window.topMenuExpanded = true
        },
    )

    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val topHandleSwapSpec = mioTween<Float>(TopHandleSwapMillis)
    Box(modifier = modifier, contentAlignment = Alignment.TopCenter) {
        AnimatedContent(
            targetState = window.topMenuExpanded,
            transitionSpec = {
                if (instant) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(topHandleSwapSpec) togetherWith fadeOut(topHandleSwapSpec)
                }
            },
            label = "Browser top handle",
        ) { expanded ->
            if (!expanded) {
                FramelessThreeDots(
                    isWorking = state.status == BrowserStatus.Working,
                    visual = visual,
                    dragging = dragging,
                    holdProgress = holdProgress,
                    modifier = gestureMod.semantics { contentDescription = dragDesc },
                )
            } else {
                BrowserTopActionBar(
                    onMaximize = { window.topMenuExpanded = false; onToggleMaximize() },
                    onMinimize = { window.topMenuExpanded = false; onMinimize() },
                    onClose = { window.topMenuExpanded = false; onClose() },
                    onCancel = { window.topMenuExpanded = false },
                )
            }
        }
    }
}

@Composable
private fun FramelessThreeDots(
    isWorking: Boolean,
    visual: BrowserTopHandleVisual,
    dragging: Boolean,
    holdProgress: Float,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = LocalReducedMotion.current
    val instantMotion = reducedMotion || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val animatedAlphaState = animateFloatAsState(
        visual.alpha,
        mioTween(DotsAlphaTransitionMillis),
        label = "Dots alpha",
    )
    val dragSpreadState = animateFloatAsState(
        if (dragging) 1f else 0f,
        mioTween(DotsSpreadTransitionMillis),
        label = "Dots spread",
    )
    val wavePhaseState = if (isWorking && !instantMotion && LocalNavForeground.current) {
        rememberInfiniteTransition(label = "BrowserDotsWave").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(WaveCycleDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "WavePhase",
        )
    } else null
    val primaryColor = MaterialTheme.styleColors.colorScheme.primary
    val idleColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier.size(HandleTouchWidth, BrowserWindowDimens.topCrownHeight),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val alpha = animatedAlphaState.value
            if (alpha <= .01f) return@Canvas
            val dragSpread = dragSpreadState.value
            val baseR = visual.dotRadiusDp.dp.toPx() * (1f + .26f * holdProgress)
            val gap = (visual.dotGapDp.dp.toPx() + PillDotSpreadGain.toPx() * dragSpread - PillDotHoldShrink.toPx() * holdProgress)
                .coerceAtLeast(PillDotMinGap.toPx())
            val step = baseR * 2f + gap
            val cy = size.height / 2f
            val cx = size.width / 2f

            for (idx in 0..2) {
                val x = cx + (idx - 1) * step
                if (isWorking) {
                    val wave = wavePhaseState?.let { sequentialDotWaveIntensity(it.value, idx) } ?: 0.7f
                    val r = baseR * (0.86f + 0.50f * wave)
                    val dotAlpha = (0.36f + 0.64f * wave) * alpha
                    if (wave > 0.05f) {
                        drawCircle(
                            color = primaryColor.copy(alpha = 0.28f * wave * alpha),
                            radius = r * 1.95f,
                            center = Offset(x, cy),
                        )
                    }
                    drawCircle(
                        color = primaryColor.copy(alpha = dotAlpha),
                        radius = r,
                        center = Offset(x, cy),
                    )
                } else {
                    drawCircle(
                        color = idleColor.copy(alpha = (0.52f + 0.24f * holdProgress) * alpha),
                        radius = baseR,
                        center = Offset(x, cy),
                    )
                }
            }
        }
    }
}

/** 迷你依次波浪三点（全屏态 AI 操控中复用在 Omnibox 地址栏左侧，与小窗顶三点同源语言）。 */
@Composable
internal fun SequentialBreathingDots(
    modifier: Modifier = Modifier,
    dotRadius: Dp = DefaultBreathingDotRadius,
    dotGap: Dp = DefaultBreathingDotGap,
) {
    val reducedMotion = LocalReducedMotion.current
    val instantMotion = reducedMotion || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val primaryColor = MaterialTheme.styleColors.colorScheme.primary
    val phaseState = if (!instantMotion && LocalNavForeground.current) {
        rememberInfiniteTransition(label = "MiniDotsWave").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(WaveCycleDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "MiniWavePhase",
        )
    } else null
    val totalWidth = dotRadius * 6 + dotGap * 2 + BreathingDotsCanvasPad
    val totalHeight = dotRadius * 4 + BreathingDotsCanvasPad
    Canvas(modifier.size(totalWidth, totalHeight)) {
        val baseR = dotRadius.toPx()
        val step = baseR * 2f + dotGap.toPx()
        val cy = size.height / 2f
        val cx = size.width / 2f
        for (idx in 0..2) {
            val wave = phaseState?.let { sequentialDotWaveIntensity(it.value, idx) } ?: 0.75f
            val r = baseR * (0.86f + 0.45f * wave)
            drawCircle(
                color = primaryColor.copy(alpha = 0.36f + 0.64f * wave),
                radius = r,
                center = Offset(cx + (idx - 1) * step, cy),
            )
        }
    }
}

@Composable
private fun BrowserTopActionBar(
    onMaximize: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onCancel: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    Box(
        modifier = Modifier
            .padding(top = Dimens.spacingXs)
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar), MaterialTheme.mioShapes.pill),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.spacingXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MioIconButton(onClick = onMaximize, modifier = Modifier.size(MenuActionSize)) {
                Icon(iconPack.resolve(MioIconKey.Expand), stringResource(R.string.browser_window_maximize), Modifier.size(BrowserWindowDimens.smallIcon))
            }
            MioIconButton(onClick = onMinimize, modifier = Modifier.size(MenuActionSize)) {
                Icon(iconPack.resolve(MioIconKey.Collapse), stringResource(R.string.browser_window_minimize), Modifier.size(BrowserWindowDimens.smallIcon))
            }
            MioIconButton(onClick = onClose, modifier = Modifier.size(MenuActionSize)) {
                Icon(iconPack.resolve(MioIconKey.Close), stringResource(R.string.browser_close), Modifier.size(BrowserWindowDimens.smallIcon), tint = MaterialTheme.styleColors.colorScheme.error)
            }
            MioTextButton(
                onClick = onCancel,
                contentPadding = PaddingValues(horizontal = Dimens.spacingS, vertical = 0.dp),
                modifier = Modifier.height(MenuActionSize),
            ) {
                Text(stringResource(R.string.browser_cancel), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BrowserTopControlPillPreview() {
    MioTheme {
        val state = BrowserPanelState("s1", null, "https://github.com", status = BrowserStatus.Working)
        val win = BrowserWindowState(BrowserWindowGeometry.initial(BrowserWindowSize(400f, 800f)))
        BrowserTopControlPill(state, win, BrowserWindowSize(400f, 800f), .68f, false, {}, {}, {}, { _, _, _ -> })
    }
}
