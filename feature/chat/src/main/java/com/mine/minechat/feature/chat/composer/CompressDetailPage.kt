package com.mine.minechat.feature.chat.composer

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.mine.minechat.core.designsystem.component.EditorTextField
import com.mine.minechat.core.designsystem.component.SheetDetailSection
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_RATIO_MAX
import com.mine.minechat.core.model.COMPRESS_RATIO_MIN
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.DEFAULT_COMPRESS_RATIO
import com.mine.minechat.feature.chat.R

// 取值范围口径在 core:model（各配置面共用同一常量，不得自写数字）
private val CompressRatioRange = COMPRESS_RATIO_MIN..COMPRESS_RATIO_MAX
private val CompressKeepRange = COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX

// 会话压缩页负责压缩参数和手动压缩。
@Composable
internal fun CompressDetailBody(
    ratio: Int,
    keepPercent: Int,
    modelReady: Boolean,
    onParamsChange: (Int, Int) -> Unit,
    onCompressNow: () -> Unit,
) {
    var ratioText by remember(ratio) { mutableStateOf(ratio.toString()) }
    var keepText by remember(keepPercent) { mutableStateOf(keepPercent.toString()) }
    val rangeError = stringResource(R.string.chat_config_compress_field_out_of_range)
    SheetDetailSection(title = stringResource(R.string.chat_config_section_params)) {
        EditorTextField(
            label = stringResource(R.string.chat_config_compress_ratio_label),
            value = ratioText,
            onValueChange = {
                ratioText = it.filter { c -> c.isDigit() }
                commitCompress(ratioText, keepText, onParamsChange)
            },
            keyboardType = KeyboardType.Number,
            isError = compressError(ratioText, CompressRatioRange, rangeError) != null,
            supportingText = compressError(ratioText, CompressRatioRange, rangeError).orEmpty(),
        )
        EditorTextField(
            label = stringResource(R.string.chat_config_compress_keep_label),
            value = keepText,
            onValueChange = {
                keepText = it.filter { c -> c.isDigit() }
                commitCompress(ratioText, keepText, onParamsChange)
            },
            keyboardType = KeyboardType.Number,
            isError = compressError(keepText, CompressKeepRange, rangeError) != null,
            supportingText = compressError(keepText, CompressKeepRange, rangeError).orEmpty(),
        )
        if (!modelReady) {
            Text(
                text = stringResource(R.string.chat_config_compress_model_required),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }
        TextButton(onClick = onCompressNow, enabled = modelReady && compressDraftReady(ratioText, keepText, ratio, keepPercent),
            modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.chat_config_compress_now))
        }
    }
}

// 报错口径：空或不可解析 = 报区间（压缩两项必填，没有「关闭」态）；越界 = 报区间。
private fun compressError(text: String, range: IntRange, outOfRange: String): String? {
    val parsed = text.toIntOrNull() ?: return outOfRange
    return if (parsed in range) null else outOfRange
}

// 两框都合法才回传（压缩比/保留比例是必填整数，无留空态）。
private fun commitCompress(ratioText: String, keepText: String, onParamsChange: (Int, Int) -> Unit) {
    val ratio = ratioText.toIntOrNull() ?: return
    val keep = keepText.toIntOrNull() ?: return
    if (ratio !in CompressRatioRange || keep !in CompressKeepRange) return
    onParamsChange(ratio, keep)
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressDetailBodyPreview() {
    MineChatTheme {
        CompressDetailBody(
            ratio = DEFAULT_COMPRESS_RATIO,
            keepPercent = DEFAULT_COMPRESS_KEEP_PERCENT,
            modelReady = true,
            onParamsChange = { _, _ -> },
            onCompressNow = {},
        )
    }
}

// 合法且写回流已确认当前编辑值，才允许按保存配置执行，避免错误值或异步旧值被使用。
internal fun compressDraftReady(ratioText: String, keepText: String, ratio: Int, keep: Int): Boolean =
    ratioText.toIntOrNull()?.let { it in CompressRatioRange && it == ratio } == true &&
        keepText.toIntOrNull()?.let { it in CompressKeepRange && it == keep } == true
