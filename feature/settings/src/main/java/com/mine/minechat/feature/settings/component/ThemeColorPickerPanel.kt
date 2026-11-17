package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R
import kotlin.math.roundToInt

@Composable
internal fun ThemeColorPickerPanel(key: Int, color: Color, onColorChange: (Color) -> Unit) {
    var hsl by remember(key) { mutableStateOf(PickerHsl.fromRgb(color.toArgb())) }
    var hslCode by remember(key) { mutableStateOf(formatHslCode(hsl.hue, hsl.saturation, hsl.lightness)) }
    var hslCodeError by remember(key) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        ThemeColorPickerControls(hsl) { updated ->
            hsl = updated
            hslCode = formatHslCode(updated.hue, updated.saturation, updated.lightness)
            hslCodeError = false
            onColorChange(Color(updated.rgb()))
        }
        HslCodeField(value = hslCode, isError = hslCodeError) { input ->
            hslCode = input
            val parsed = parseHslCode(input)
            hslCodeError = parsed == null
            if (parsed != null) {
                hsl = PickerHsl(parsed[0], parsed[1], parsed[2])
                onColorChange(Color(hsl.rgb()))
            }
        }
    }
}

// HSL 手输框：isError 驱动红框与错误提示
@Composable
private fun HslCodeField(
    value: String,
    isError: Boolean,
    onValueChange: (String) -> Unit,
) {
    EditorTextField(
        label = "HSL",
        value = value,
        onValueChange = onValueChange,
        placeholder = stringResource(R.string.settings_hsl_placeholder),
        isError = isError,
        supportingText = if (isError) stringResource(R.string.settings_hsl_error) else null,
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

    val hue = values[0].takeIf(Float::isFinite)?.coerceIn(0f, 360f) ?: return null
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
