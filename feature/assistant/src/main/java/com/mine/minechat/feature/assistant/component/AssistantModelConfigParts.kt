package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ModelCapsule
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.assistant.R
import java.util.Locale
import kotlin.math.roundToInt

// 采样参数滚轮：步长 0.05；档位数 = 区间长度 / 步长（tick 数由调用方传入：温度 40 / Top-p 20）
private const val ParamStepTicksThreshold = 5 // tick * 5 / 100f = 每档 0.05

// 「模型设置」分区：聊天模型 + 压缩模型两行；名字由调用方解析（null → 胶囊占位）。
@Composable
internal fun ModelSettingSection(
    modelName: String?,
    compressModelName: String?,
    onModelClick: () -> Unit,
    onCompressModelClick: () -> Unit,
) {
    // 胶囊走公共件 ModelCapsule
    val noneSelected = stringResource(R.string.assistant_chat_model_none)
    CardGroup(title = { Text(stringResource(R.string.assistant_model_setting_section)) }) {
        item(
            onClick = onModelClick,
            headlineContent = { Text(stringResource(R.string.assistant_chat_model)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.assistant_chat_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ModelCapsule(modelName = modelName, noneText = noneSelected)
                }
            },
        )
        item(
            onClick = onCompressModelClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_model)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        text = stringResource(R.string.assistant_compress_model_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ModelCapsule(modelName = compressModelName, noneText = noneSelected)
                }
            },
        )
    }
}

// 「参数设置」分区：温度 / Top-p 两行（值胶囊 + 滚轮，最上方「关闭」= 不传参）。
@Composable
internal fun ParamSettingSection(
    temperature: Float?,
    topP: Float?,
    onTemperatureClick: () -> Unit,
    onTopPClick: () -> Unit,
) {
    val offLabel = stringResource(R.string.assistant_param_off)
    CardGroup(title = { Text(stringResource(R.string.assistant_parameter_section)) }) {
        item(
            onClick = onTemperatureClick,
            headlineContent = { Text(stringResource(R.string.assistant_temperature)) },
            supportingContent = { Text(stringResource(R.string.assistant_temperature_desc)) },
            trailingContent = { ValuePill(text = paramDisplay(temperature, offLabel)) },
        )
        item(
            onClick = onTopPClick,
            headlineContent = { Text(stringResource(R.string.assistant_top_p)) },
            supportingContent = { Text(stringResource(R.string.assistant_top_p_desc)) },
            trailingContent = { ValuePill(text = paramDisplay(topP, offLabel)) },
        )
    }
}

// 采样参数滚轮宿主：档位表按 tickCount 现造（第 0 档 =「关闭」）。
@Composable
internal fun ParamWheelSheet(
    show: Boolean,
    title: String,
    tickCount: Int,
    value: Float?,
    onConfirm: (Float?) -> Unit,
    onDismiss: () -> Unit,
) {
    if (show) {
        val offLabel = stringResource(R.string.assistant_param_off)
        val entries = remember(offLabel, tickCount) {
            listOf(offLabel) + (0..tickCount).map { paramLabel(it) }
        }
        WheelSheet(
            title = title,
            entries = entries,
            initialIndex = value.toTickIndex(),
            onConfirm = { index -> onConfirm(index.tickValueOrNull()) },
            onDismiss = onDismiss,
        )
    }
}

// 采样值 → 滚轮档位文字（两位小数）。
private fun paramLabel(tick: Int): String =
    String.format(Locale.US, "%.2f", tick * ParamStepTicksThreshold / 100f)

// 采样值 → 滚轮当前索引（null = 关闭 → 0，第 0 档是「关闭」）。
private fun Float?.toTickIndex(): Int =
    this?.let { (it * 20).roundToInt() + 1 } ?: 0

// 滚轮索引 → 采样值（0 = 关闭 → null）。
private fun Int.tickValueOrNull(): Float? =
    if (this == 0) null else (this - 1) * ParamStepTicksThreshold / 100f

// 采样值 → 值胶囊显示文字（null = 「关闭」；否则两位小数）。
private fun paramDisplay(value: Float?, offLabel: String): String =
    value?.let { String.format(Locale.US, "%.2f", it) } ?: offLabel
