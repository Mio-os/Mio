package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CompressDialogLabels
import com.mine.minechat.core.designsystem.component.CompressParamsDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_RATIO_MAX
import com.mine.minechat.core.model.COMPRESS_RATIO_MIN
import com.mine.minechat.feature.chat.R

// 取值范围口径在 `core:model`（助手页与这里共用同一常量，各面不得自写数字——见 COMPRESS_* 的 ⚠）
private val CompressRatioRange = COMPRESS_RATIO_MIN..COMPRESS_RATIO_MAX
private val CompressKeepRange = COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX

/**
 * 自动压缩弹窗（配置区「上下文压缩」行卡唤起）——**本体是公共件 [CompressParamsDialog]**（上提
 * `core:designsystem`，全局配置页共用同一颗），本文件只负责把会话级的两条独有交代拼成文案槽：
 *
 * - **「立即压缩」**（阶段 4）：只压当前显示会话，判定 / 落库 / 提示全在 `ChatCompressor`；点了即关窗——
 *   压缩异步（整体超时 60s），弹窗没有进度可示。**未配压缩模型时按钮禁用**（下方红字已解释原因）。
 * - **模型未配红字**：`modelRequiredNote` 只在按钮禁用时出现。
 *
 * 三参口径：触发比例不在本弹窗（在助手页），这里只有
 * **压缩比**（`折叠区 ÷ 本值 = 摘要目标`）与**保留比例**（实际上下文的百分之几）。
 */
@Composable
internal fun CompressDialog(
    ratio: Int,
    keepPercent: Int,
    modelReady: Boolean,
    onParamsChange: (ratio: Int, keepPercent: Int) -> Unit,
    onCompressNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    CompressParamsDialog(
        labels = CompressDialogLabels(
            title = stringResource(R.string.chat_config_compress),
            ratioLabel = stringResource(R.string.chat_config_compress_ratio_label),
            keepLabel = stringResource(R.string.chat_config_compress_keep_label),
            doneLabel = stringResource(R.string.chat_config_dialog_done),
            requiredError = stringResource(R.string.chat_config_compress_field_required),
            rangeErrorFormat = stringResource(R.string.chat_config_compress_field_out_of_range),
            compressNowLabel = stringResource(R.string.chat_config_compress_now),
            modelRequiredNote = stringResource(R.string.chat_config_compress_model_required),
        ),
        ratioValue = ratio,
        keepPercent = keepPercent,
        ratioRange = CompressRatioRange,
        keepRange = CompressKeepRange,
        onParamsChange = onParamsChange,
        onDismiss = onDismiss,
        compressNowEnabled = modelReady,
        onCompressNow = onCompressNow,
    )
}

@Preview(showBackground = true)
@Composable
private fun CompressDialogPreview() {
    MineChatTheme {
        Column {
            CompressDialog(
                ratio = 30,
                keepPercent = 40,
                modelReady = true,
                onParamsChange = { _, _ -> },
                onCompressNow = {},
                onDismiss = {},
            )
            // 模型未配 ⇒ 红字提示 +「立即压缩」禁用
            CompressDialog(
                ratio = 30,
                keepPercent = 40,
                modelReady = false,
                onParamsChange = { _, _ -> },
                onCompressNow = {},
                onDismiss = {},
            )
            Text(text = "预览：两态")
        }
    }
}
