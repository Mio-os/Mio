package com.mine.minechat.feature.chat.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import kotlin.math.floor

/**
 * 昼夜时钟卡·昼夜段数学与星空（2026-09-24 自 design/demo/time.html 移植；**2026-09-25
 * 用户拍板瘦身**：天空渐变/光晕/16 帧色表全删——卡片背景透明改随主题，只保留星空，
 * 星星窗口由「日落后渐显」改为 **21:00–05:00**（两端各 30 分钟淡入淡出），白天零星星）。
 *
 * - [dayNightAt]：分钟数 → 昼/夜段 + 段内进度（滑块位置）+ 星星层 alpha。
 * - [drawStars]：16 颗星光点（颜色由调用方给 = 主题 onSurface 系——浅色底上白星必隐形）。
 * 日落/日出为 demo CONFIG 写死常量（17:59 / 05:54），不做地理日照计算。
 */

/** 昼夜状态：是否夜段 + 段内进度 0..1（滑块位置）+ 星星层不透明度（窗口外为 0）。 */
internal data class DayNightState(
    val isNight: Boolean,
    val progress: Float,
    val starAlpha: Float,
)

/** demo CONFIG.sunset = 17:59（写死常量） */
internal const val SUNSET_MINUTE_OF_DAY = 1079f

/** demo CONFIG.sunrise = 05:54（写死常量） */
internal const val SUNRISE_MINUTE_OF_DAY = 354f

private const val MINUTES_OF_DAY = 1440f
private val NIGHT_LENGTH = wrapDelta(SUNRISE_MINUTE_OF_DAY - SUNSET_MINUTE_OF_DAY) // 715
private val DAY_LENGTH = wrapDelta(SUNSET_MINUTE_OF_DAY - SUNRISE_MINUTE_OF_DAY)   // 725

// 星星窗口（2026-09-25 拍板 21:00–05:00）：21:00–21:30 淡入、21:30–04:30 全亮、04:30–05:00 淡出
private const val STAR_RISE = 1260f      // 21:00 淡入起点
private const val STAR_RISE_FULL = 1290f // 21:30 全亮起点
private const val STAR_FADE = 270f       // 04:30 淡出起点
private const val STAR_END = 300f        // 05:00 归零
private const val STAR_FADE_LEN = 30f

private fun wrapDelta(delta: Float): Float {
    val wrapped = ((delta % MINUTES_OF_DAY) + MINUTES_OF_DAY) % MINUTES_OF_DAY
    return if (wrapped == 0f) MINUTES_OF_DAY else wrapped
}

/** 分钟数 → 昼夜状态（段进度口径同 demo：夜段自日落 715 分、日段自日出 725 分起算）。 */
internal fun dayNightAt(minuteOfDay: Float): DayNightState {
    val m = wrapDelta(minuteOfDay)
    val isNight = m >= SUNSET_MINUTE_OF_DAY || m < SUNRISE_MINUTE_OF_DAY
    val progress = if (isNight) {
        wrapDelta(m - SUNSET_MINUTE_OF_DAY) / NIGHT_LENGTH
    } else {
        wrapDelta(m - SUNRISE_MINUTE_OF_DAY) / DAY_LENGTH
    }
    return DayNightState(isNight = isNight, progress = progress.coerceIn(0f, 1f), starAlpha = starAlphaAt(m))
}

/** 星星层 alpha：窗口内 1，两端 30 分钟线性淡变，窗口外 0。 */
private fun starAlphaAt(m: Float): Float = when {
    m >= STAR_RISE_FULL || m < STAR_FADE -> 1f
    m >= STAR_RISE -> (m - STAR_RISE) / STAR_FADE_LEN
    m < STAR_END -> (STAR_END - m) / STAR_FADE_LEN
    else -> 0f
}

/** 当前真实时间的「日分钟数」（含秒的小数部分，同 demo realNow）。 */
internal fun currentMinuteOfDay(): Float {
    val now = LocalTime.now()
    return now.hour * 60f + now.minute + now.second / 60f
}

/** 日分钟数 → HH:MM（向下取整到分钟，同 demo fmt）。 */
internal fun formatHhMm(minuteOfDay: Float): String {
    val m = wrapDelta(minuteOfDay)
    return "%02d:%02d".format(floor(m / 60f).toInt(), floor(m % 60f).toInt())
}

/** 一颗星：x/y 为宽高占比、半径 dp、峰值 alpha（同 demo .stars 的 16 发 radial-gradient）。 */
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

/** 画星星层：每星峰值 alpha × 窗口层 alpha；[color] 由调用方取主题色（onSurface 系）。 */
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
