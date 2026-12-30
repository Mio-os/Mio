package com.mine.mio.feature.settings.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.feature.settings.R

private val ColorPlaneHeight = 200.dp
private val HueTrackHeight = 24.dp
private val PickerCorner = 12.dp
private val IndicatorRadius = 8.dp
private val IndicatorStroke = 2.dp
private val HueColors = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red) // optical-color: HSV/HSL mathematical hue wheel spectrum
private val MidGray = Color(0xFF808080) // optical-color: HSL 0% saturation neutral mid-gray plane anchor
private val LightnessGradient = listOf(Color.White, Color.Transparent, Color.Black) // optical-color: HSL lightness plane top/bottom optical bounds

internal data class PickerHsl(val hue: Float, val saturation: Float, val lightness: Float) {
    fun rgb(): Int = ColorUtils.HSLToColor(floatArrayOf(hue, saturation, lightness))

    companion object {
        fun fromRgb(rgb: Int): PickerHsl {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(rgb, hsl)
            return PickerHsl(hsl[0], hsl[1], hsl[2])
        }
    }
}

@Composable
internal fun ThemeColorPickerControls(hsl: PickerHsl, onChange: (PickerHsl) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        SaturationLightnessPicker(hsl) { saturation, lightness ->
            onChange(hsl.copy(saturation = saturation, lightness = lightness))
        }
        HueSlider(hsl.hue) { hue -> onChange(hsl.copy(hue = hue)) }
    }
}

@Composable
private fun SaturationLightnessPicker(hsl: PickerHsl, onPick: (Float, Float) -> Unit) {
    val hueColor = remember(hsl.hue) { Color(hsl.copy(saturation = 1f, lightness = .5f).rgb()) }
    val saturationGradient = remember(hueColor) { Brush.horizontalGradient(listOf(MidGray, hueColor)) }
    val lightnessGradient = remember { Brush.verticalGradient(LightnessGradient) }
    val label = stringResource(R.string.settings_theme_picker_plane)
    Canvas(
        Modifier.fillMaxWidth().height(ColorPlaneHeight).clip(MaterialTheme.mioShapes.shapeFor(PickerCorner))
            .semantics { contentDescription = label }
            .pickColor(onPick = { x, y -> onPick(x, 1f - y) }),
    ) {
        drawRect(saturationGradient)
        drawRect(lightnessGradient)
        drawPickerIndicator(Offset(hsl.saturation * size.width, (1f - hsl.lightness) * size.height))
    }
}

@Composable
private fun HueSlider(hue: Float, onHueChange: (Float) -> Unit) {
    val hueGradient = remember { Brush.horizontalGradient(HueColors) }
    val label = stringResource(R.string.settings_theme_picker_hue)
    Canvas(
        Modifier.fillMaxWidth().height(HueTrackHeight).clip(MaterialTheme.mioShapes.shapeFor(PickerCorner))
            .semantics { contentDescription = label }
            .pickColor(onPick = { x, _ -> onHueChange((x * 360f).coerceAtMost(359.999f)) }),
    ) {
        drawRect(hueGradient)
        drawPickerIndicator(Offset(hue / 360f * size.width, size.height / 2f))
    }
}

@Composable
private fun Modifier.pickColor(onPick: (Float, Float) -> Unit): Modifier {
    val latestOnPick by rememberUpdatedState(onPick)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            var change = down
            while (change.pressed && !change.isConsumed) {
                latestOnPick(
                    (change.position.x / size.width).coerceIn(0f, 1f),
                    (change.position.y / size.height).coerceIn(0f, 1f),
                )
                change.consume()
                change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            }
        }
    }
}

private fun DrawScope.drawPickerIndicator(center: Offset) {
    val stroke = IndicatorStroke.toPx()
    val radius = IndicatorRadius.toPx()
    drawCircle(Color.Black, radius, center, style = Stroke(stroke * 2f)) // optical-color: dual-ring optical reticle outer contrast stroke
    drawCircle(Color.White, radius, center, style = Stroke(stroke)) // optical-color: dual-ring optical reticle inner contrast stroke
}

@Preview(showBackground = true)
@Composable
private fun ThemeColorPickerControlsPreview() {
    MioTheme { ThemeColorPickerControls(PickerHsl(215f, .8f, .6f), onChange = {}) }
}
