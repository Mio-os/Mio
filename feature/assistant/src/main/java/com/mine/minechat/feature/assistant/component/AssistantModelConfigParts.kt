package com.mine.minechat.feature.assistant.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.BrandIcon
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.feature.assistant.R
import java.util.Locale
import kotlin.math.roundToInt

// 模型配置页私有尺寸（集中声明，见 design/claude/ui-rules.md §3.7；原 AssistantModelConfigScreen.kt 顶部，随分区件迁来）
private val ModelCapsuleIconSize = 20.dp
private val ParamValuePillHeight = 32.dp
private val ParamValuePillHorizontalPadding = 12.dp

// 采样参数滚轮：步长 0.05；档位数 = 区间长度 / 步长（tick 数由调用方传入：温度 40 / Top-p 20）
private const val ParamStepTicksThreshold = 5 // tick * 5 / 100f = 每档 0.05

/**
 * 「模型设置」分区（2026-09-26 ④ B批拆包自 AssistantModelConfigScreen 主件）：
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
                    ChatModelCapsule(modelName = modelName)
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
                    ChatModelCapsule(modelName = compressModelName)
                }
            },
        )
    }
}

/**
 * 「参数设置」分区（2026-09-26 ④ B批拆包自 AssistantModelConfigScreen 主件）：
 * 温度 / Top-p（值胶囊 + 密码锁滚轮，最上方「关闭」= 不传参）/ 思考（跳思考子页，值胶囊显当前档位，
 * 空档位显「关闭」）/ 流式输出（开关）/ 上下文压缩两行（见 [compressItems]）；offLabel 自取 stringResource。
 */
@Composable
internal fun ParamSettingSection(
    temperature: Float?,
    topP: Float?,
    thinkingLabel: String,
    streamOutput: Boolean,
    compress: CompressSetting,
    onTemperatureClick: () -> Unit,
    onTopPClick: () -> Unit,
    onThinkingClick: () -> Unit,
    onStreamToggle: (Boolean) -> Unit,
    onCompressTriggerClick: () -> Unit,
    onCompressKeepClick: () -> Unit,
) {
    val offLabel = stringResource(R.string.assistant_param_off)
    CardGroup(title = { Text(stringResource(R.string.assistant_parameter_section)) }) {
        item(
            onClick = onTemperatureClick,
            headlineContent = { Text(stringResource(R.string.assistant_temperature)) },
            supportingContent = { Text(stringResource(R.string.assistant_temperature_desc)) },
            trailingContent = { ParamValuePill(text = paramDisplay(temperature, offLabel)) },
        )
        item(
            onClick = onTopPClick,
            headlineContent = { Text(stringResource(R.string.assistant_top_p)) },
            supportingContent = { Text(stringResource(R.string.assistant_top_p_desc)) },
            trailingContent = { ParamValuePill(text = paramDisplay(topP, offLabel)) },
        )
        item(
            onClick = onThinkingClick,
            headlineContent = { Text(stringResource(R.string.assistant_thinking)) },
            supportingContent = { Text(stringResource(R.string.assistant_thinking_desc)) },
            trailingContent = {
                ParamValuePill(text = thinkingLabel.ifEmpty { offLabel })
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.assistant_stream_output)) },
            supportingContent = { Text(stringResource(R.string.assistant_stream_output_desc)) },
            trailingContent = {
                Switch(checked = streamOutput, onCheckedChange = onStreamToggle)
            },
        )
        compressItems(compress, offLabel, onCompressTriggerClick, onCompressKeepClick)
    }
}

/**
 * 采样参数滚轮宿主（温度 / Top-p 共用，2026-09-26 ④ B批拆包自 AssistantModelConfigScreen 主件）：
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

/** 聊天模型宽胶囊：品牌 logo + 模型名（未选择则占位图标 + 「未选择」）；点击由外层 item 承载。 */
@Composable
private fun ChatModelCapsule(
    modelName: String?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
            modifier = Modifier.padding(horizontal = Dimens.spacingL, vertical = Dimens.spacingS),
        ) {
            if (modelName.isNullOrBlank()) {
                Icon(
                    imageVector = AppIcons.Settings_Model,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(ModelCapsuleIconSize),
                )
                Text(
                    text = stringResource(R.string.assistant_chat_model_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                BrandIcon(
                    name = modelName,
                    modifier = Modifier.size(ModelCapsuleIconSize),
                )
                Text(
                    text = modelName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 采样参数「值胶囊」：固定高 32dp、宽随内容、全圆角小气泡（对齐字号页 ValuePill）。internal：AssistantCompressParts 的压缩两行共用。 */
@Composable
internal fun ParamValuePill(text: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(ParamValuePillHeight)
            .clip(RoundedCornerShape(percent = 50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = ParamValuePillHorizontalPadding),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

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

@Preview(showBackground = true)
@Composable
private fun ChatModelCapsulePreview() {
    MineChatTheme {
        Column(
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        ) {
            ChatModelCapsule(modelName = "claude-sonnet-5")
            ChatModelCapsule(modelName = null)
        }
    }
}
