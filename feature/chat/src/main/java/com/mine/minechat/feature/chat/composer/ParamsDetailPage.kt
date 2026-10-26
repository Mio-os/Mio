package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SAMPLING_TEMPERATURE_MAX
import com.mine.minechat.core.model.SAMPLING_TEMPERATURE_MIN
import com.mine.minechat.core.model.SAMPLING_TOP_P_MAX
import com.mine.minechat.core.model.SAMPLING_TOP_P_MIN
import com.mine.minechat.feature.chat.R
import java.util.Locale

// 取值范围口径在 `core:model`（助手页滚轮与这里共用同一常量，各面不得自写数字）
private val TemperatureRange = SAMPLING_TEMPERATURE_MIN..SAMPLING_TEMPERATURE_MAX
private val TopPRange = SAMPLING_TOP_P_MIN..SAMPLING_TOP_P_MAX

/**
 * 参数详情页（配置弹窗「参数」块**单击**进入；原名「采样」）：温度 / Top-p 两个数字框。
 *
 * 语义与旧采样弹窗逐字一致：**留空 = 关闭**（该键不进请求体），两框都合法才回传（边改边写），
 * 任一非法 = 标红 + 不写库（写库与显示分叉是最难自查的形态）。
 * 形态从 AlertDialog 换成弹窗内右滑详情页：输入框不再叠一层 dialog scrim，键盘压缩也归本页自己管。
 */
@Composable
internal fun ParamsDetailPage(
    temperature: Float?,
    topP: Float?,
    onParamsChange: (Float?, Float?) -> Unit,
    onBack: () -> Unit,
) {
    // 各自 remember(库值)：只有该字段对应的库值变了才重置文本（改一个框不冲掉另一个框的半截输入）
    var temperatureText by remember(temperature) { mutableStateOf(temperature?.let(::samplingText).orEmpty()) }
    var topPText by remember(topP) { mutableStateOf(topP?.let(::samplingText).orEmpty()) }
    val outOfRange = stringResource(R.string.chat_config_sampling_out_of_range)

    ConfigDetailPage(title = stringResource(R.string.chat_config_params), onBack = onBack) {
        ConfigDetailSection(title = stringResource(R.string.chat_config_params_section_values)) {
            EditorTextField(
                label = stringResource(R.string.chat_config_sampling_temperature),
                value = temperatureText,
                onValueChange = {
                    // 只放行数字与小数点（负号/字母当场滤掉）⇒ 报错只剩「越界」一种形态
                    temperatureText = it.filter { c -> c.isDigit() || c == '.' }
                    commitSampling(temperatureText, topPText, onParamsChange)
                },
                keyboardType = KeyboardType.Decimal,
                isError = samplingError(temperatureText, TemperatureRange, outOfRange) != null,
                supportingText = samplingError(temperatureText, TemperatureRange, outOfRange)
                    ?: stringResource(R.string.chat_config_sampling_hint),
            )
            EditorTextField(
                label = stringResource(R.string.chat_config_sampling_top_p),
                value = topPText,
                onValueChange = {
                    topPText = it.filter { c -> c.isDigit() || c == '.' }
                    commitSampling(temperatureText, topPText, onParamsChange)
                },
                keyboardType = KeyboardType.Decimal,
                isError = samplingError(topPText, TopPRange, outOfRange) != null,
                supportingText = samplingError(topPText, TopPRange, outOfRange)
                    ?: stringResource(R.string.chat_config_sampling_hint),
            )
        }
        ConfigDetailSection(title = stringResource(R.string.chat_config_params_section_note)) {
            Text(
                text = stringResource(R.string.chat_config_params_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 报错口径：空 = 合法（关闭）；能解析但越界 = 报区间。 */
private fun samplingError(text: String, range: ClosedFloatingPointRange<Float>, outOfRange: String): String? {
    if (text.isBlank()) return null
    val parsed = text.toFloatOrNull() ?: return outOfRange
    return if (parsed in range) null else outOfRange
}

/** 两框都合法才回传（留空 → null = 关闭）。 */
private fun commitSampling(text: String, topPText: String, onParamsChange: (Float?, Float?) -> Unit) {
    val temperature = text.toFloatOrNull()
    val topP = topPText.toFloatOrNull()
    if (text.isNotBlank() && (temperature == null || temperature !in TemperatureRange)) return
    if (topPText.isNotBlank() && (topP == null || topP !in TopPRange)) return
    onParamsChange(temperature, topP)
}

/** 库值 → 输入框文本（两位小数，Locale.US 固定小数点，避免部分 locale 用逗号）。 */
private fun samplingText(value: Float): String = String.format(Locale.US, "%.2f", value)

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ParamsDetailPagePreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ParamsDetailPage(temperature = 0.7f, topP = null, onParamsChange = { _, _ -> }, onBack = {})
        }
    }
}
