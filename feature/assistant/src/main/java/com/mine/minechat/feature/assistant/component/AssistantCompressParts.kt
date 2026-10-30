package com.mine.minechat.feature.assistant.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.feature.assistant.R

/**
 * 上下文压缩的四项配置（助手级）。
 *
 * [windowTokens] = 触发线分母（聊天模型上下文窗口，0 = 模型行缺失）；[modelReady] = 压缩模型已配。
 */
internal data class CompressSetting(
    val triggerPercent: Int,
    val keepPercent: Int,
    val ratio: Int,
    val windowTokens: Int,
    val modelReady: Boolean,
)

/**
 * 「上下文压缩」独立分区，四项：压缩方式（自动 / 手动）、触发比例、保留比例、压缩比。
 *
 * 压缩方式是存储派生值（`triggerPercent == OFF ⇔ 手动`），不新增键。
 * 手动模式下三项数值**照常显示且可改**——手动压缩消费同一组参数，隐藏只增加分支复杂度。
 */
@Composable
internal fun CompressSection(
    compress: CompressSetting,
    onModeClick: () -> Unit,
    onTriggerClick: () -> Unit,
    onKeepClick: () -> Unit,
    onRatioClick: () -> Unit,
) {
    val auto = compress.triggerPercent > 0
    CardGroup(title = { Text(stringResource(R.string.assistant_compress_section)) }) {
        item(
            onClick = onModeClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_mode)) },
            trailingContent = {
                ValuePill(
                    text = stringResource(
                        if (auto) R.string.assistant_compress_mode_auto
                        else R.string.assistant_compress_mode_manual,
                    ),
                )
            },
        )
        item(
            onClick = onTriggerClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_threshold)) },
            trailingContent = { ValuePill(text = "${compress.triggerPercent}%") },
        )
        item(
            onClick = onKeepClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_keep)) },
            trailingContent = { ValuePill(text = "${compress.keepPercent}%") },
        )
        item(
            onClick = onRatioClick,
            headlineContent = { Text(stringResource(R.string.assistant_compress_ratio)) },
            trailingContent = { ValuePill(text = "${compress.ratio}") },
        )
    }
}

/**
 * 整数档位滚轮宿主（三项比例共用）：条目表与初始索引由调用方给（档位表见公共件 `CompressWheels`），
 * 本件只做 show 守卫 + 转交。
 */
@Composable
internal fun ChoiceWheelSheet(
    show: Boolean,
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    WheelSheet(
        title = title,
        entries = entries,
        initialIndex = initialIndex,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * token 数 → 人读文字（`96000` → 「96k」/ `38400` → 「38.4k」/ `900` → 「900」）。
 * 整数算术而非 `String.format`：不引 Locale，也不会冒出随系统语言漂移的小数点写法。
 */
internal fun tokenAmountText(tokens: Int): String {
    if (tokens < 1000) return tokens.toString()
    val tenths = tokens / 100
    val frac = tenths % 10
    return if (frac == 0) "${tenths / 10}k" else "${tenths / 10}.${frac}k"
}
