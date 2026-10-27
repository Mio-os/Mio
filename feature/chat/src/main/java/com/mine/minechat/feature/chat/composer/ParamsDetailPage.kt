package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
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
 * 「配置」详情页（配置弹窗「配置」块**单击**进入；原「参数」页 2026-10-27 用户令扩编）：
 *  - **模型**分区：压缩模型行（公共 [ModelSelectSheet] 选择；长按当前项 = 解绑写空串，运行期回落聊天模型；
 *    候选 = CHAT 型同一把尺子，与全局配置页/助手页一致）——数据面 `SessionConfig.compressModelId`
 *    本就是会话字段，此前会话层无入口；
 *  - **参数**分区：温度 / Top-p（语义与旧采样页逐字一致——留空 = 关闭即不进请求体，两框都合法才回传）。
 */
@Composable
internal fun ParamsDetailPage(
    temperature: Float?,
    topP: Float?,
    compressModelId: String,
    compressModels: List<ModelInfo>,
    onParamsChange: (Float?, Float?) -> Unit,
    onCompressModelChange: (String) -> Unit,
    onBack: () -> Unit,
) {
    // 各自 remember(库值)：只有该字段对应的库值变了才重置文本（改一个框不冲掉另一个框的半截输入）
    var temperatureText by remember(temperature) { mutableStateOf(temperature?.let(::samplingText).orEmpty()) }
    var topPText by remember(topP) { mutableStateOf(topP?.let(::samplingText).orEmpty()) }
    val outOfRange = stringResource(R.string.chat_config_sampling_out_of_range)
    var showModelPicker by remember { mutableStateOf(false) }
    val compressModelName = compressModels.firstOrNull { it.id == compressModelId }?.displayName

    ConfigDetailPage(title = stringResource(R.string.chat_config_params), onBack = onBack) {
        // 分区一：模型（压缩模型——会话级入口，2026-10-27 接入）
        ConfigDetailSection(title = stringResource(R.string.chat_config_section_model)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showModelPicker = true }
                    .padding(vertical = Dimens.spacingS),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.chat_config_compress_model),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = compressModelName ?: stringResource(R.string.chat_config_compress_model_unset),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
        // 分区二：参数（温度 / Top-p，语义与旧采样页逐字一致）
        ConfigDetailSection(title = stringResource(R.string.chat_config_section_params)) {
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
    }

    if (showModelPicker) {
        ModelSelectSheet(
            models = compressModels,
            currentModelId = compressModelId,
            onSelect = { id ->
                onCompressModelChange(id)
                showModelPicker = false
            },
            onDismiss = { showModelPicker = false },
            // 长按当前项 = 解绑（写空串，运行期回落聊天模型；对齐全局配置页同款口径）
            onDeselect = {
                onCompressModelChange("")
                showModelPicker = false
            },
        )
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
            ParamsDetailPage(
                temperature = 0.7f,
                topP = null,
                compressModelId = "m-1",
                compressModels = listOf(
                    ModelInfo(id = "m-1", wireId = "deepseek-chat", name = "DeepSeek Chat", providerId = "p-1"),
                ),
                onParamsChange = { _, _ -> },
                onCompressModelChange = {},
                onBack = {},
            )
        }
    }
}
