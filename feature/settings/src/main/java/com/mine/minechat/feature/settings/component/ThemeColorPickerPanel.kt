package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R
import kotlin.math.roundToInt

// 取色器私有尺寸（集中声明，构建代码里不写死具体值）
private val SatPickerHeight = 200.dp
private val HueBarHeight = 24.dp
private val PickerIndicatorRadius = 10.dp
private val HueIndicatorRadius = 8.dp

/**
 * 种子色取色面板：2D 饱和度×亮度取色区 + 色相滑条 + HSL 手输。
 * [key] 变化（切换种子圈）时整组 HSL 状态按新颜色重建；面板自身是颜色的唯一产出方
 * （新模型下种子色恒为显式值，不存在外部派生回填），拖拽/手输即回调 [onColorChange]。
 *
 * 2026-09-26 ④ A批拆包：本函数只持共享 HSL 状态与统一写口 [updateColor]，
 * 三块 UI 各自内聚为私有子件（取色区/色相条/手输框），拖拽手势与绘制逻辑随块走。
 */
@Composable
internal fun ThemeColorPickerPanel(
    key: Int,
    color: Color,
    onColorChange: (Color) -> Unit,
) {
    var hue by remember(key) {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(color.toArgb(), it) }
        mutableFloatStateOf(hsl[0])
    }
    var saturation by remember(key) {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(color.toArgb(), it) }
        mutableFloatStateOf(hsl[1])
    }
    var lightness by remember(key) {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(color.toArgb(), it) }
        mutableFloatStateOf(hsl[2])
    }
    var hslCode by remember(key) {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(color.toArgb(), it) }
        mutableStateOf(formatHslCode(hsl[0], hsl[1], hsl[2]))
    }
    var hslCodeError by remember(key) { mutableStateOf(false) }

    // 唯一写口：任何来源（2D 拖拽/色相拖拽/手输）都走这里，状态与回调一次写齐
    fun updateColor(newHue: Float, newSaturation: Float, newLightness: Float) {
        hue = newHue
        saturation = newSaturation
        lightness = newLightness
        hslCode = formatHslCode(newHue, newSaturation, newLightness)
        hslCodeError = false
        onColorChange(Color(ColorUtils.HSLToColor(floatArrayOf(newHue, newSaturation, newLightness))))
    }

    fun onHslCodeInput(value: String) {
        hslCode = value
        val parsedHsl = parseHslCode(value)
        hslCodeError = parsedHsl == null
        if (parsedHsl != null) {
            hue = parsedHsl[0]
            saturation = parsedHsl[1]
            lightness = parsedHsl[2]
            onColorChange(Color(ColorUtils.HSLToColor(parsedHsl)))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SaturationLightnessPicker(
            key = key,
            hue = hue,
            saturation = saturation,
            lightness = lightness,
            onPick = { sat, light -> updateColor(hue, sat, light) },
        )
        HueSliderBar(
            key = key,
            hue = hue,
            onHueChange = { newHue -> updateColor(newHue, saturation, lightness) },
        )
        HslCodeField(value = hslCode, isError = hslCodeError, onValueChange = ::onHslCodeInput)
    }
}

/** 2D 饱和度×亮度取色区：横轴饱和度、纵轴亮度（上=亮），拖拽即回调 [onPick]。 */
@Composable
private fun SaturationLightnessPicker(
    key: Int,
    hue: Float,
    saturation: Float,
    lightness: Float,
    onPick: (sat: Float, light: Float) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(SatPickerHeight)
            .clip(RoundedCornerShape(12.dp)),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // 手势层必须随 key 重启：Unit 键会让协程永远攥着首次组合时的旧状态实例，
                // 切圈后拖拽写入脱离 UI 的旧状态 → 指示器不跟手、色相/饱和亮度取到上一只圈的残留值
                .pointerInput(key) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val sat = (offset.x / size.width).coerceIn(0f, 1f)
                            val light = (1f - offset.y / size.height).coerceIn(0f, 1f)
                            onPick(sat, light)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val sat = (change.position.x / size.width).coerceIn(0f, 1f)
                            val light = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                            onPick(sat, light)
                        },
                    )
                },
        ) {
            val w = size.width
            val h = size.height
            val boxSteps = 100
            for (i in 0 until boxSteps) {
                val sat = i.toFloat() / (boxSteps - 1)
                val stripX = i * (w / (boxSteps - 1))
                val stripW = (w / boxSteps + 1)
                val topColor = Color(ColorUtils.HSLToColor(floatArrayOf(hue, sat, 1f)))
                val midColor = Color(ColorUtils.HSLToColor(floatArrayOf(hue, sat, 0.5f)))
                val bottomColor = Color(ColorUtils.HSLToColor(floatArrayOf(hue, sat, 0f)))
                drawRect(
                    brush = Brush.verticalGradient(listOf(topColor, midColor, bottomColor)),
                    topLeft = Offset(stripX, 0f),
                    size = Size(stripW, h),
                )
            }
            val ix = saturation * w
            val iy = (1f - lightness) * h
            drawCircle(Color.White, PickerIndicatorRadius.toPx(), Offset(ix, iy), style = Stroke(3.dp.toPx()))
            drawCircle(Color.Black, PickerIndicatorRadius.toPx(), Offset(ix, iy), style = Stroke(1.5.dp.toPx()))
        }
    }
}

/** 色相滑条：横轴 0..360 全色相渐变，拖拽即回调 [onHueChange]。 */
@Composable
private fun HueSliderBar(
    key: Int,
    hue: Float,
    onHueChange: (Float) -> Unit,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(HueBarHeight)
            .clip(RoundedCornerShape(8.dp))
            // 同 2D 取色区：手势层随 key 重启，避免切圈后攥着旧状态实例读写
            .pointerInput(key) {
                detectDragGestures(
                    onDragStart = { offset ->
                        onHueChange((offset.x / size.width * 360f).coerceIn(0f, 360f))
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        onHueChange((change.position.x / size.width * 360f).coerceIn(0f, 360f))
                    },
                )
            },
    ) {
        val barSteps = 360
        for (i in 0 until barSteps) {
            val hc = ColorUtils.HSLToColor(floatArrayOf(i.toFloat(), 1f, 0.5f))
            val barX = i.toFloat() * size.width / barSteps
            val barW = size.width / barSteps
            drawRect(Color(hc), topLeft = Offset(barX, 0f), size = Size(barW, size.height))
        }
        val ix = (hue / 360f) * size.width
        drawCircle(Color.White, HueIndicatorRadius.toPx(), Offset(ix, size.height / 2))
        drawCircle(Color.Black, HueIndicatorRadius.toPx(), Offset(ix, size.height / 2), style = Stroke(2.dp.toPx()))
    }
}

/** HSL 手输框：解析成败由上层回调决定，[isError] 驱动红框与错误提示。 */
@Composable
private fun HslCodeField(
    value: String,
    isError: Boolean,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text("HSL") },
        placeholder = { Text(stringResource(R.string.settings_hsl_placeholder)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        isError = isError,
        supportingText = if (isError) {
            { Text(stringResource(R.string.settings_hsl_error)) }
        } else {
            null
        },
    )
}

private val hslNumberRegex = Regex("""[-+]?\d*\.?\d+""")

private fun parseHslCode(value: String): FloatArray? {
    val values = buildList {
        for (match in hslNumberRegex.findAll(value)) {
            add(match.value.toFloatOrNull() ?: return null)
            if (size == 3) break
        }
    }
    if (values.size != 3) return null

    val hue = values[0].coerceIn(0f, 360f)
    val saturation = parseHslPercentOrFraction(values[1]) ?: return null
    val lightness = parseHslPercentOrFraction(values[2]) ?: return null

    return floatArrayOf(hue, saturation, lightness)
}

private fun parseHslPercentOrFraction(value: Float): Float? {
    if (!value.isFinite()) return null
    return if (value > 1f) (value / 100f).coerceIn(0f, 1f) else value.coerceIn(0f, 1f)
}

private fun formatHslCode(hue: Float, saturation: Float, lightness: Float): String {
    return "hsl(${hue.roundToInt()} ${(saturation * 100).roundToInt()}% ${(lightness * 100).roundToInt()}%)"
}

@Preview(showBackground = true)
@Composable
private fun ThemeColorPickerPanelPreview() {
    MineChatTheme {
        ThemeColorPickerPanel(key = 0, color = Color(0xFF6750A4), onColorChange = {})
    }
}
