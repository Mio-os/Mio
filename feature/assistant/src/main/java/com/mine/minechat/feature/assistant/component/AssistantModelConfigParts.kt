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

/**
 * 「模型设置」分区：
 * 聊天模型（对齐 MR 基础设定聊天模型块：左上标题 + 下方描述 + 宽胶囊；点击复用聊天页 ModelSelectSheet）
 * + 压缩模型（上下文压缩用哪个模型，见 `design/功能/上下文压缩/方案.md` §3.3）。
 * [modelName] / [compressModelName] 由调用方解析（null → 胶囊显示占位）。
 */
@Composable
internal fun ModelSettingSection(
    modelName: String?,
    compressModelName: String?,
    onModelClick: () -> Unit,
    onCompressModelClick: () -> Unit,
) {
    // 胶囊上提公共件 ModelCapsule（两次法则：全局配置「模型选择」同款照写），行为逐字不变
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

/**
 * 「参数设置」分区（④ B批拆包自 AssistantModelConfigScreen 主件；压缩三项
 * 拆出独立分区 [CompressSection] 后只留参数三行）：
 * 温度 / Top-p（值胶囊 + 密码锁滚轮，最上方「关闭」= 不传参）/ 思考（跳思考子页，值胶囊显当前档位，
 * 空档位显「关闭」）；offLabel 自取 stringResource。
 * 「流式输出」整项已拔除——它从没接到请求或渲染上（三协议请求体恒写死 stream:true，
 * 也没有非流式解析路径），是死开关（见 ChangeLogs 同日条）。
 */
@Composable
internal fun ParamSettingSection(
    temperature: Float?,
    topP: Float?,
    thinkingLabel: String,
    onTemperatureClick: () -> Unit,
    onTopPClick: () -> Unit,
    onThinkingClick: () -> Unit,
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
        item(
            onClick = onThinkingClick,
            headlineContent = { Text(stringResource(R.string.assistant_thinking)) },
            supportingContent = { Text(stringResource(R.string.assistant_thinking_desc)) },
            trailingContent = {
                ValuePill(text = thinkingLabel.ifEmpty { offLabel })
            },
        )
    }
}

/**
 * 采样参数滚轮宿主：
 * 档位表按 [tickCount] 现造（第 0 档 =「关闭」，与拆前 remember 派生值逐项相同）；
 * [show] 需由调用方并入 `a != null` 守卫（拆前同款：助手未就绪不弹层）。
 */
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

/** 采样参数「值胶囊」：公共件 [ValuePill]（32dp 高 / 12dp 内衬，与偏好外观页、全局配置页同件同尺寸）。 */

/** 采样值 → 滚轮档位文字（两位小数，如 0.05 / 1.25）。 */
private fun paramLabel(tick: Int): String =
    String.format(Locale.US, "%.2f", tick * ParamStepTicksThreshold / 100f)

/** 采样值 → 滚轮当前索引（null = 关闭 → 0；否则 tick 值 +1，因第 0 档是「关闭」）。 */
private fun Float?.toTickIndex(): Int =
    this?.let { (it * 20).roundToInt() + 1 } ?: 0

/** 滚轮索引 → 采样值（0 = 关闭 → null；否则第 (index-1) 档的 0.05 步进值）。 */
private fun Int.tickValueOrNull(): Float? =
    if (this == 0) null else (this - 1) * ParamStepTicksThreshold / 100f

/** 采样值 → 值胶囊显示文字（null = 「关闭」；否则两位小数）。 */
private fun paramDisplay(value: Float?, offLabel: String): String =
    value?.let { String.format(Locale.US, "%.2f", it) } ?: offLabel
