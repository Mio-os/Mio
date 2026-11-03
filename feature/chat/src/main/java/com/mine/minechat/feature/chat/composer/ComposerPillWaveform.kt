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

/**
 * 长按录音时的胶囊波形（2026-11-04 用户拍板形态：**绕中线对称的平滑曲线**，非条形图）。
 *
 * ## 数据流水线
 *
 * 录音器 → `AudioSource.amplitude`（0..1，~20Hz 节流）→ 本件按固定节拍（[TickMs]）把
 * 最新值推进一条**横向滚动的响度历史**（[SampleCount] 个采样点 ≈ 2.4 秒窗口）→
 * Canvas 一条 Path 画完。历史推进是**唯一的状态写点**：amplitude 流本身不触发重组
 * （只读 `.value`，不 collect），每拍恰好重组一次。
 *
 * ## 画法
 *
 * 历史点用中点三次曲线（cubicTo）平滑连接，上半段绕胶囊垂直中线镜像出下半段，
 * 整条半透明填充 + 描边——安静时是平静微澜、说话时鼓包，即「声纹」观感；
 * 圆角裁剪防出血（胶囊是体育场形，直接画会顶出圆角外）。
 */
internal object ComposerPillWaveform {

    /** 采样节拍（ms）：与录音器 20Hz 发布对齐，此节奏即波形横移速度。 */
    internal const val TickMs = 50L

    /** 历史长度：50ms × 48 ≈ 2.4 秒窗口。 */
    internal const val SampleCount = 48

    /**
     * 历史持有 + 节拍推进。只在 Recording 期间推进并可见；每次**开始录**清空重来
     * （上一轮的波形不该混进这一轮）。识别中冻结隐藏——收尾回胶囊原样。
     * null = 该页不启用语音（状态/幅度流任一缺席）。
     */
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

    /** 波形快照：历史采样 + 当前是否显示。 */
    internal class PillWaveform(
        internal val samples: FloatArray,
        internal val visible: Boolean,
    )

    /** 新值入头（samples[0] = 现在），旧值右移。48 个 float 的拷贝在 20Hz 下可忽略。 */
    internal fun pushSample(history: FloatArray, sample: Float): FloatArray {
        val next = history.copyOf()
        System.arraycopy(next, 0, next, 1, next.size - 1)
        next[0] = sample.coerceIn(0f, 1f)
        return next
    }

    /**
     * 绘制：绕中线对称的平滑曲线。`samples[0]` = 现在（左端），末位 = 最旧（右端）——
     * 新值从左边进来，看起来波形向右流（输入法同方向）。
     * 画在胶囊节点层（尺寸 = 胶囊本体）。
     */
    internal fun DrawScope.drawPillWaveform(samples: FloatArray, color: Color) {
        if (samples.size < 2) return
        val centerY = size.height / 2f
        val maxRise = size.height * WaveformHeightRatio
        val stepX = size.width / (samples.size - 1)

        fun yOf(i: Int) = centerY - samples[i] * maxRise

        val path = Path()
        // 上半段：现在（左）→ 最旧（右），中点三次曲线平滑
        path.moveTo(0f, yOf(0))
        for (i in 1 until samples.size) {
            val prevX = (i - 1) * stepX
            val x = i * stepX
            val midX = (prevX + x) / 2f
            path.cubicTo(midX, yOf(i - 1), midX, yOf(i), x, yOf(i))
        }
        // 下半段：镜像回程闭合成「声纹」形状（绕中线对称）
        for (i in samples.size - 1 downTo 1) {
            val x = i * stepX
            val prevX = (i - 1) * stepX
            val midX = (x + prevX) / 2f
            val y = 2 * centerY - yOf(i)
            val yPrev = 2 * centerY - yOf(i - 1)
            path.cubicTo(midX, y, midX, yPrev, prevX, yPrev)
        }
        path.close()

        // 圆角裁剪（体育场形），防曲线顶出胶囊圆角
        val clip = Path().apply {
            addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.height / 2f)))
        }
        clipPath(clip, ClipOp.Intersect) {
            drawPath(path, color = color, alpha = WaveformFillAlpha)
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = WaveformStrokeWidth.toPx()),
            )
        }
    }
}

// 波形绘制参数（私有，不外泄）：高度上限占胶囊高比、填充/描边观感
private val WaveformHeightRatio = 0.38f
private val WaveformFillAlpha = 0.25f
private val WaveformStrokeWidth = 1.5.dp
