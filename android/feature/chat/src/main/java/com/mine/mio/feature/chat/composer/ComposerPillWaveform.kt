package com.mine.mio.feature.chat.composer

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.audio.VoiceInputState
import com.mine.mio.core.designsystem.theme.style.mioTween
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

private const val SampleIntervalMillis = 50L
private const val LevelAnimationMillis = 70
private val barWidth = 3.dp
private val barGap = 3.dp
private val barHeightMax = 20.dp

// 录音胶囊的七根短柱：每根对应最近一段实际响度，新样本从右侧进入。
internal object ComposerPillWaveform {

    internal const val SampleCount = 7

    @Composable
    internal fun rememberPillWaveform(
        voiceState: StateFlow<VoiceInputState>?,
        amplitude: StateFlow<Float>?,
    ): List<State<Float>>? {
        if (voiceState == null || amplitude == null) return null
        val state by voiceState.collectAsStateWithLifecycle()
        if (!state.isRecording) return null

        var history by remember(amplitude) { mutableStateOf(FloatArray(SampleCount)) }
        LaunchedEffect(amplitude) {
            while (isActive) {
                history = pushSample(history, amplitude.value)
                delay(SampleIntervalMillis)
            }
        }
        val levelAnimation = mioTween<Float>(durationMillis = LevelAnimationMillis, easing = LinearOutSlowInEasing)
        return List(SampleCount) { index ->
            animateFloatAsState(
                targetValue = history[index],
                animationSpec = levelAnimation,
                label = "recording-level",
            )
        }
    }

    // 保留独立快照；持续安静时复用同一组零值。
    internal fun pushSample(history: FloatArray, sample: Float): FloatArray {
        val level = sample.coerceIn(0f, 1f)
        if (history.all { it == level }) return history
        val next = FloatArray(history.size)
        history.copyInto(next, startIndex = 1)
        next[next.lastIndex] = level
        return next
    }

    internal fun DrawScope.drawPillWaveform(
        levels: List<State<Float>>,
        barColor: Color,
        sharpGeometry: Boolean = false,
    ) {
        val width = barWidth.toPx()
        val step = width + barGap.toPx()
        val heightRange = barHeightMax.toPx() - width
        val left = (size.width - (step * (levels.size - 1) + width)) / 2f
        val radius = if (sharpGeometry) CornerRadius.Zero else CornerRadius(width / 2f)
        levels.forEachIndexed { index, level ->
            val height = width + heightRange * level.value
            drawRoundRect(
                color = barColor,
                topLeft = Offset(left + index * step, (size.height - height) / 2f),
                size = Size(width, height),
                cornerRadius = radius,
            )
        }
    }
}
