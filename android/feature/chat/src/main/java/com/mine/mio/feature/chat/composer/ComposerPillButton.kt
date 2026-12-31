package com.mine.mio.feature.chat.composer

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalHomeZoomAnchor
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.ShortDoubleTapGestureLayer
import com.mine.mio.core.designsystem.component.rememberVibrator
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.composer.ComposerPillWaveform.drawPillWaveform
import com.mine.mio.core.audio.VoiceInputState
import kotlinx.coroutines.flow.StateFlow

// 胶囊震动的时长（毫秒；对齐设置页滑块 SwipeHapticMs）
internal const val pillHapticMs = 30L

// 装饰胶囊：单击附件、双击主页、长按录音；绘制生成描边和录音波形，上报主页缩放锚点。
@Composable
internal fun ComposerDecorPill(
    onAttachTap: () -> Unit,
    onPillDoubleClick: () -> Unit,
    onPillVoiceStart: () -> Unit,
    onPillVoiceEnd: () -> Unit,
    messageAnimation: Boolean,
    generating: Boolean,
    awaitingFirstToken: Boolean,
    // 语音输入状态/响度（null = 只读页不启用语音；Recording 期胶囊画波形）。
    voiceState: StateFlow<VoiceInputState>?,
    pillAmplitude: StateFlow<Float>?,
    topTouchInset: Dp = 0.dp,
    bottomTouchInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val vibrate = rememberVibrator()
    // 主页缩放锚点（designsystem 公共层桥上报 app 壳；@Preview 等未 provide 时 null → 壳侧回退默认锚点）
    val homeAnchor = LocalHomeZoomAnchor.current
    // 生成周期动态动画：仅在需要绘制动态描边时才挂载 InfiniteTransition（空闲态零动画实例、零重绘）；
    // State<Float> 在 drawBehind 的生成分支内才求值，避免空闲态每帧重绘静态白线。
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val borderAnimating = messageAnimation && generating && !instant && LocalNavForeground.current
    val pillTransition = if (borderAnimating) rememberInfiniteTransition(label = "pill-border") else null
    val pulseAlphaState = if (pillTransition != null && awaitingFirstToken) {
        pillTransition.animateFloat(
            initialValue = 0.15f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pill-pulse",
        )
    } else null
    val spinDegState = if (pillTransition != null && !awaitingFirstToken) {
        pillTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart),
            label = "pill-spin",
        )
    } else null
    val extColors = MaterialTheme.extendColors
    val sharpGeometry = MaterialTheme.mioShapes.isSharpGeometry
    val handleColor = if (sharpGeometry) {
        MaterialTheme.styleColors.colorScheme.onSurface
    } else {
        MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    }
    val borderStops = remember(extColors) {
        pillBorderColorStops(extColors.pillGlowBlue, extColors.pillGlowRed, extColors.pillGlowYellow, extColors.pillGlowGreen)
    }
    val waveform = ComposerPillWaveform.rememberPillWaveform(voiceState, pillAmplitude)
    Box(
        modifier = modifier
            .size(
                width = ComposerDimens.pillWidth,
                height = ComposerDimens.buttonSize + topTouchInset + bottomTouchInset,
            )
            .testTag("mio_chat_decor_pill"),
    ) {
        ShortDoubleTapGestureLayer(
            onTap = { vibrate(pillHapticMs); onAttachTap() },
            onDoubleTap = { vibrate(pillHapticMs); onPillDoubleClick() },
            onLongPress = {
                vibrate(pillHapticMs)
                onPillVoiceStart()
            },
            onLongPressEnd = onPillVoiceEnd,
            modifier = Modifier.fillMaxSize(),
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topTouchInset, bottom = bottomTouchInset)
                        .graphicsLayer()
                        .drawWithCache {
                            if (waveform != null) {
                                onDrawBehind { drawPillWaveform(waveform, handleColor, sharpGeometry) }
                            } else {
                                drawDecorPillFace(
                                    handleColor = handleColor,
                                    borderStops = borderStops,
                                    borderAnimating = borderAnimating,
                                    awaitingFirstToken = awaitingFirstToken,
                                    pulseAlpha = { pulseAlphaState?.value ?: 1f },
                                    spinDeg = { spinDegState?.value ?: 0f },
                                    sharpGeometry = sharpGeometry,
                                )
                            }
                        },
                )
            },
        )
        // Container Transform 锚点：无触控拦截、不受按压缩放污染，精确上报视觉 128dp×32dp 胶囊矩形
        Box(
            modifier = Modifier
                .padding(top = topTouchInset, bottom = bottomTouchInset)
                .size(width = ComposerDimens.pillWidth, height = ComposerDimens.buttonSize)
                .onGloballyPositioned {
                    homeAnchor?.pillRect = it.boundsInRoot()
                },
        )
    }
}
