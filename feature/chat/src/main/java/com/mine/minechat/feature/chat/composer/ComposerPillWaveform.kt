package com.mine.minechat.feature.chat.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.chat.voice.VoiceInputState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive

// 长按录音时的胶囊波形：单侧单线平滑曲线。
// 数据流水线：录音器 amplitude（~20Hz）→ 本件按固定节拍推进横向滚动响度历史 → Canvas 一条 Path 画完；
// 历史推进是唯一状态写点，每拍恰好重组一次。画法：中点三次曲线平滑连接，峰只往上走，圆角裁剪防出血。
internal object ComposerPillWaveform {

    // 采样节拍（ms）：与录音器 20Hz 发布对齐，此节奏即波形横移速度。
    internal const val TickMs = 50L

    // 历史长度：50ms × 48 ≈ 2.4 秒窗口。
    internal const val SampleCount = 48

    // 历史持有 + 节拍推进：只在 Recording 期间推进并可见，每次开始录清空重来；识别中冻结隐藏。
    // null = 该页不启用语音（状态/幅度流任一缺席）。
    @Composable
    internal fun rememberPillWaveform(
        voiceState: StateFlow<VoiceInputState>?,
        amplitude: StateFlow<Float>?,
    ): PillWaveform? {
        if (voiceState == null || amplitude == null) return null
        var history by remember(amplitude) { mutableStateOf(FloatArray(SampleCount)) }
        val state by voiceState.collectAsStateWithLifecycle()

        LaunchedEffect(state.isRecording, amplitude) {
            if (!state.isRecording) return@LaunchedEffect
            history = FloatArray(SampleCount) // 新一轮录音：清空上一轮残影
            while (isActive) {
                history = pushSample(history, amplitude.value)
                delay(TickMs)
            }
        }
        return PillWaveform(history, visible = state.isRecording)
    }

    // 波形快照：历史采样 + 当前是否显示。
    internal class PillWaveform(
        internal val samples: FloatArray,
        internal val visible: Boolean,
    )

    // 新值入头（samples[0] = 现在），旧值右移。
    internal fun pushSample(history: FloatArray, sample: Float): FloatArray {
        val next = history.copyOf()
        System.arraycopy(next, 0, next, 1, next.size - 1)
        next[0] = sample.coerceIn(0f, 1f)
        return next
    }

    // 绘制单侧单线：基线锚在胶囊下半区、峰只往上走、描边不填充；samples[0] = 现在（左端），波形向右流。
    internal fun DrawScope.drawPillWaveform(samples: FloatArray, color: Color) {
        if (samples.size < 2) return
        // 基线锚在下 68% 高度：安静时贴近底部从容，大声时峰顶也留出上边距不顶圆角
        val baseY = size.height * WaveformBaseRatio
        val maxRise = size.height * WaveformHeightRatio
        val stepX = size.width / (samples.size - 1)

        fun yOf(i: Int) = baseY - samples[i] * maxRise

        val path = Path()
        // 单线：现在（左）→ 最旧（右），中点三次曲线平滑
        path.moveTo(0f, yOf(0))
        for (i in 1 until samples.size) {
            val prevX = (i - 1) * stepX
            val x = i * stepX
            val midX = (prevX + x) / 2f
            path.cubicTo(midX, yOf(i - 1), midX, yOf(i), x, yOf(i))
        }

        // 圆角裁剪（体育场形），防曲线顶出胶囊圆角
        val clip = Path().apply {
            addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2f)))
        }
        clipPath(clip, ClipOp.Intersect) {
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = WaveformStrokeWidth.toPx()),
            )
        }
    }
}

// 波形绘制参数（私有，不外泄）：基线锚点 / 峰高上限占胶囊高比 / 描边宽
private val WaveformBaseRatio = 0.68f
private val WaveformHeightRatio = 0.45f
private val WaveformStrokeWidth = 1.5.dp
