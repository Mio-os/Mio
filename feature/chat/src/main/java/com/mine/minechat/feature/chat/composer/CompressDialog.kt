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

// 自动压缩弹窗（配置区「上下文压缩」行卡唤起）：本体是公共件 CompressParamsDialog，
// 本文件只拼会话级文案槽（「立即压缩」只压当前会话；模型未配时按钮禁用并出红字提示）。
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
