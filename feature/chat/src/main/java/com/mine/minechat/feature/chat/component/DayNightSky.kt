package com.mine.minechat.feature.chat.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.DaylightSchedule
import java.time.LocalTime
import kotlin.math.floor

// 昼夜时钟卡·昼夜段数学与星空：dayNightAt = 分钟数 + 日出/日落 → 昼/夜段 + 段内进度 + 星星层 alpha；
// drawStars = 16 颗星光点（颜色由调用方给主题 onSurface 系）；星星窗口 21:00–05:00，白天零星星

// 昼夜状态：是否夜段 + 段内进度 0..1（滑块位置）+ 星星层不透明度（窗口外为 0）
internal data class DayNightState(
    val isNight: Boolean,
    val progress: Float,
    val starAlpha: Float,
)

// 无定位状态默认：日落 18:00 / 日出 06:00
internal const val DEFAULT_SUNSET_MINUTE_OF_DAY = DaylightSchedule.DEFAULT_SUNSET_MINUTE
internal const val DEFAULT_SUNRISE_MINUTE_OF_DAY = DaylightSchedule.DEFAULT_SUNRISE_MINUTE

private const val MINUTES_OF_DAY = 1440f

// 星星窗口：21:00–21:30 淡入、21:30–04:30 全亮、04:30–05:00 淡出
private const val STAR_RISE = 1260f      // 21:00 淡入起点
private const val STAR_RISE_FULL = 1290f // 21:30 全亮起点
private const val STAR_FADE = 270f       // 04:30 淡出起点
private const val STAR_END = 300f        // 05:00 归零
private const val STAR_FADE_LEN = 30f

// 归一到 [0, 1440)：用于时刻与段内已走时长（0 保持 0，避免 00:00 溢出成 24:00）
private fun wrapMinute(minute: Float): Float =
    ((minute % MINUTES_OF_DAY) + MINUTES_OF_DAY) % MINUTES_OF_DAY

// 段长专用：若起止重合退化为整日 1440 防除零
private fun wrapLength(delta: Float): Float {
    val wrapped = wrapMinute(delta)
    return if (wrapped == 0f) MINUTES_OF_DAY else wrapped
}

// 分钟数 → 昼夜状态（按传入日出/日落动态分段，默认 06:00 / 18:00）
internal fun dayNightAt(
    minuteOfDay: Float,
    sunriseMinute: Float = DEFAULT_SUNRISE_MINUTE_OF_DAY,
    sunsetMinute: Float = DEFAULT_SUNSET_MINUTE_OF_DAY,
): DayNightState {
    val m = wrapMinute(minuteOfDay)
    val rise = wrapMinute(sunriseMinute)
    val set = wrapMinute(sunsetMinute)
    val nightLength = wrapLength(rise - set)
    val dayLength = wrapLength(set - rise)
    val isNight = if (rise < set) {
        m >= set || m < rise
    } else {
        m >= set && m < rise
    }
    val progress = if (isNight) {
        wrapMinute(m - set) / nightLength
    } else {
        wrapMinute(m - rise) / dayLength
    }
    return DayNightState(isNight = isNight, progress = progress.coerceIn(0f, 1f), starAlpha = starAlphaAt(m))
}

// 星星层 alpha：窗口内 1，两端 30 分钟线性淡变，窗口外 0
private fun starAlphaAt(m: Float): Float = when {
    m >= STAR_RISE_FULL || m < STAR_FADE -> 1f
    m >= STAR_RISE -> (m - STAR_RISE) / STAR_FADE_LEN
    m < STAR_END -> (STAR_END - m) / STAR_FADE_LEN
    else -> 0f
}

// 当前真实时间的「日分钟数」（含秒的小数部分）
internal fun currentMinuteOfDay(): Float {
    val now = LocalTime.now()
    return now.hour * 60f + now.minute + now.second / 60f
}

// 日分钟数 → HH:MM（向下取整到分钟）
internal fun formatHhMm(minuteOfDay: Float): String {
    val m = wrapMinute(minuteOfDay)
    return "%02d:%02d".format(floor(m / 60f).toInt(), floor(m % 60f).toInt())
}

// 一颗星：x/y 为宽高占比、半径 dp、峰值 alpha
private class StarSpec(val x: Float, val y: Float, val radiusDp: Float, val alpha: Float)

private val StarField = listOf(
    StarSpec(0.18f, 0.22f, 1.8f, 0.95f), StarSpec(0.74f, 0.27f, 1.7f, 0.90f),
    StarSpec(0.42f, 0.11f, 1.7f, 0.85f), StarSpec(0.89f, 0.13f, 1.6f, 0.80f),
    StarSpec(0.55f, 0.45f, 1.3f, 0.55f), StarSpec(0.08f, 0.62f, 1.3f, 0.55f),
    StarSpec(0.30f, 0.38f, 1.2f, 0.50f), StarSpec(0.82f, 0.52f, 1.2f, 0.45f),
    StarSpec(0.62f, 0.70f, 1.2f, 0.40f), StarSpec(0.12f, 0.82f, 1.1f, 0.40f),
    StarSpec(0.48f, 0.88f, 1.0f, 0.35f), StarSpec(0.92f, 0.78f, 1.0f, 0.30f),
    StarSpec(0.25f, 0.15f, 1.0f, 0.35f), StarSpec(0.68f, 0.18f, 1.0f, 0.30f),
    StarSpec(0.05f, 0.45f, 1.0f, 0.25f), StarSpec(0.95f, 0.55f, 1.0f, 0.25f),
)

// 画星星层：每星峰值 alpha × 窗口层 alpha；color 由调用方取主题色（onSurface 系）
internal fun DrawScope.drawStars(alpha: Float, color: Color) {
    if (alpha <= 0.001f) return
    StarField.forEach { star ->
        val starCenter = Offset(size.width * star.x, size.height * star.y)
        val radius = star.radiusDp.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                0f to color.copy(alpha = star.alpha * alpha),
                1f to Color.Transparent,
                center = starCenter,
                radius = radius,
            ),
            radius = radius,
            center = starCenter,
        )
    }
}
