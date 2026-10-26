package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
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
 * 采样弹窗（配置区「采样」行卡唤起，2026-10-26 进**会话私有**配置层）：
 * 温度 / Top-p 两个数字框，**留空 = 关闭**（= 该键不进请求体，与 [com.mine.minechat.core.model.Assistant.temperature]
 * 的 `null` 语义完全同一件事）。
 *
 * 与压缩弹窗（[CompressDialog]）同款「边改边写」：两框都合法（可解析且落区间）才回传
 * [onParamsChange]，任一非法 ⇒ 标红 + 不写库（写库与显示分叉是最难自查的形态）。
 * 差别只有一处：这里**空着是合法的**（= 关闭），而压缩那两项是必填。
 *
 * 为什么用输入框而不是助手页那对滚轮：会话面板的弹窗里没有现成的滚轮件（滚轮住在 feature:assistant，
 * feature 间禁止互依赖），而采样值需要精确到 0.05 且要能「关闭」——输入框是这套面板已有的形态。
 */
@Composable
internal fun SamplingDialog(
    temperature: Float?,
    topP: Float?,
    onParamsChange: (Float?, Float?) -> Unit,
    onDismiss: () -> Unit,
) {
    // 各自 remember(库值)：只有该字段对应的库值变了才重置文本（改一个框不冲掉另一个框的半截输入）
    var temperatureText by remember(temperature) { mutableStateOf(temperature?.let(::samplingText).orEmpty()) }
    var topPText by remember(topP) { mutableStateOf(topP?.let(::samplingText).orEmpty()) }
    val outOfRange = stringResource(R.string.chat_config_sampling_out_of_range)
    val temperatureError = samplingError(temperatureText, TemperatureRange, outOfRange)
    val topPError = samplingError(topPText, TopPRange, outOfRange)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_sampling)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                SamplingField(
                    label = stringResource(R.string.chat_config_sampling_temperature),
                    value = temperatureText,
                    error = temperatureError,
                    onValueChange = {
                        temperatureText = it
                        commitSampling(temperatureText, topPText, onParamsChange)
                    },
                )
                SamplingField(
                    label = stringResource(R.string.chat_config_sampling_top_p),
                    value = topPText,
                    error = topPError,
                    onValueChange = {
                        topPText = it
                        commitSampling(temperatureText, topPText, onParamsChange)
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_done))
            }
        },
    )
}

/** 单个采样输入框：[error] 非空 = 标红并把报错顶掉 hint（同一行位置，避免报错时高度跳变）。 */
@Composable
private fun SamplingField(label: String, value: String, error: String?, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        // 只放行数字与小数点（负号/字母当场滤掉）⇒ 报错只剩「越界」一种形态
        onValueChange = { onValueChange(it.filter { c -> c.isDigit() || c == '.' }) },
        label = { Text(label) },
        supportingText = { Text(error ?: stringResource(R.string.chat_config_sampling_hint)) },
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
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

@Preview(showBackground = true)
@Composable
private fun SamplingDialogPreview() {
    MineChatTheme {
        Column {
            SamplingDialog(temperature = 0.7f, topP = null, onParamsChange = { _, _ -> }, onDismiss = {})
            SamplingDialog(temperature = null, topP = null, onParamsChange = { _, _ -> }, onDismiss = {})
        }
    }
}
