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
 * 长按录音时的胶囊波形（形态：**单侧单线平滑曲线**，非条形图。
 * 2026-11-04 真机后用户裁定改单线——对称镜像把起伏空间上下对半劈、动态感减半）。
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
 * 历史点用中点三次曲线（cubicTo）平滑连接成**一条线**：基线锚在胶囊下半区、峰只往上走
 * （输入法同款「一条线随声音上蹿」）；描边不填充；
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
     * 绘制：**单侧单线**（2026-11-04 用户裁定改——对称镜像把起伏空间上下对半劈，
     * 动态感减半，真机观感像「带子在晃」而非「活着的线」）。基线锚在胶囊**下半区**，
     * 峰只往上走（输入法同款：一条线随声音上蹿）；描边不填充。
     * `samples[0]` = 现在（左端），末位 = 最旧（右端）——新值从左进，波形向右流。
     * 画在胶囊节点层（尺寸 = 胶囊本体）。
     */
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
