package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MAX
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MIN
import com.mine.minechat.feature.chat.R

// 取值范围口径在 `core:model`（助手页与这里共用同一常量，各面不得自写数字——见 COMPRESS_* 的 ⚠）
private val CompressTargetRange = COMPRESS_TARGET_TOKENS_MIN..COMPRESS_TARGET_TOKENS_MAX
private val CompressKeepRange = COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX

/**
 * 自动压缩弹窗（配置区「上下文压缩」行卡唤起）：**两个直接输入的必填数字框** ——
 * 第一行「目标 token 大小」（`Assistant.compressTargetTokens`，摘要压到多大 / 兼作**门禁④**的加数），
 * 第二行「保留比例」（`Assistant.compressKeepPercent`，压完按 token 保留窗口的百分之几）。
 *
 * 2026-09-28 用户拍板：原「保留条数滑条（1–50，48 档）」换成输入框并新增目标 token ——
 * 滑条给不了精确值，而目标 token 的量级（200–8000）用滑条根本没法选。
 * 2026-09-29：第二个框从「保留条数」改「保留比例」（条数概念退役，保留段按 token 累加算出来，方案 §1 D3）。
 *
 * **必填的落法**：两项都合法（可解析 + 落区间）才回传 [onParamsChange]；任一项空着/越界 ⇒ 该框标红 +
 * 一行报错、**不写库**，同时「立即压缩」禁用。为什么不「只写合法的那一项」：那等于趁用户改 A 时把 B
 * 也一并落库，而屏上 B 显示的还是没确认的值（写库与显示分叉，最难自查）。
 *
 * 输入只收 `0-9`（负号/小数点当场滤掉）⇒ 报错只剩「空着」与「越界」两种形态。
 * 写库后助手 Room Flow 重发射 ⇒ 行卡值与两个输入框复位到同一值，两面（聊天弹窗 / 助手参数页）对齐（方案 §3.5）。
 *
 * **「立即压缩」（阶段 4）**：手动档压**当前显示会话**，判定 / 落库 / 提示文案全在 `ChatCompressor`。
 * 点了即关窗——压缩是异步的（整体超时 60s），弹窗没有进度可示、留着只挡屏，结果由底部 Snackbar 回音。
 * 未配压缩模型时按钮**禁用**（下方红字已解释原因）：那一下必然 Skip，禁用省一次往返。
 * ⚠ **分母缺失（聊天模型行不存在）不在这里置灰**：本弹窗拿不到模型列表（方案 §3.4），
 * 那种情形点下去由 `ChatCompressor` 的统一提示说清去哪儿选模型（§3.6）。
 */
@Composable
internal fun CompressDialog(
    targetTokens: Int,
    keepPercent: Int,
    modelReady: Boolean,
    onParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit,
    onCompressNow: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 各自 remember(库值)：只有**该字段自己**对应的库值变了才重置文本，改一个框不会冲掉另一个框里正在输入的半截值
    var targetText by remember(targetTokens) { mutableStateOf(targetTokens.toString()) }
    var keepText by remember(keepPercent) { mutableStateOf(keepPercent.toString()) }
    val required = stringResource(R.string.chat_config_compress_field_required)
    val outOfRange = stringResource(R.string.chat_config_compress_field_out_of_range)
    val targetError = fieldError(targetText, CompressTargetRange, required, outOfRange)
    val keepError = fieldError(keepText, CompressKeepRange, required, outOfRange)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chat_config_compress)) },
        text = {
            CompressFields(
                targetText = targetText,
                keepText = keepText,
                targetError = targetError,
                keepError = keepError,
                modelReady = modelReady,
                onTargetChange = {
                    targetText = it
                    commitParams(targetText, keepText, onParamsChange)
                },
                onKeepChange = {
                    keepText = it
                    commitParams(targetText, keepText, onParamsChange)
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_config_dialog_done))
            }
        },
        dismissButton = {
            TextButton(
                // 任一框非法 ⇒ 屏上的值与库里的值不是一回事，此时压缩会用「看不见的旧值」，故禁用
                onClick = { onCompressNow(); onDismiss() },
                enabled = modelReady && targetError == null && keepError == null,
            ) {
                Text(stringResource(R.string.chat_config_compress_now))
            }
        },
    )
}

/** 弹窗正文：两行输入框 + 模型未配时的红字提示（纯渲染，状态与校验都在 [CompressDialog]）。 */
@Composable
private fun CompressFields(
    targetText: String,
    keepText: String,
    targetError: String?,
    keepError: String?,
    modelReady: Boolean,
    onTargetChange: (String) -> Unit,
    onKeepChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
        CompressIntField(
            label = stringResource(R.string.chat_config_compress_target_label),
            value = targetText,
            hint = stringResource(
                R.string.chat_config_compress_target_hint,
                COMPRESS_TARGET_TOKENS_MIN,
                COMPRESS_TARGET_TOKENS_MAX,
            ),
            error = targetError,
            onValueChange = onTargetChange,
        )
        CompressIntField(
            label = stringResource(R.string.chat_config_compress_keep_label),
            value = keepText,
            hint = stringResource(
                R.string.chat_config_compress_keep_hint,
                COMPRESS_KEEP_PERCENT_MIN,
                COMPRESS_KEEP_PERCENT_MAX,
            ),
            error = keepError,
            onValueChange = onKeepChange,
        )
        if (!modelReady) {
            Text(
                text = stringResource(R.string.chat_config_compress_model_required),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * 必填数字输入框：[error] 非空 = 标红并把报错顶掉 [hint]（同一行位置，避免报错时高度跳变）。
 * 只放行 `0-9`：负号/小数点/粘贴进来的字母当场滤掉，用户不会打出「不可能合法」的形态。
 */
@Composable
private fun CompressIntField(
    label: String,
    value: String,
    hint: String,
    error: String?,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter { c -> c in '0'..'9' }) },
        label = { Text(label) },
        supportingText = { Text(error ?: hint) },
        isError = error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 报错口径：空 = 必填；能解析但越界 = 报区间（区间数字由 strings 的 `%1$d/%2$d` 带，别写死在文案里）。 */
private fun fieldError(text: String, range: IntRange, required: String, outOfRange: String): String? {
    val parsed = text.toIntOrNull() ?: return required
    return if (parsed in range) null else String.format(outOfRange, range.first, range.last)
}

/** 两项都合法才回传（缺一即静默不动库）——理由见 [CompressDialog] KDoc「必填的落法」。 */
private fun commitParams(
    targetText: String,
    keepText: String,
    onParamsChange: (Int, Int) -> Unit,
) {
    val target = targetText.toIntOrNull()?.takeIf { it in CompressTargetRange } ?: return
    val keep = keepText.toIntOrNull()?.takeIf { it in CompressKeepRange } ?: return
    onParamsChange(target, keep)
}

@Preview(showBackground = true)
@Composable
private fun CompressDialogPreview() {
    MineChatTheme {
        Column {
            CompressDialog(
                targetTokens = 1000,
                keepPercent = 30,
                modelReady = true,
                onParamsChange = { _, _ -> },
                onCompressNow = {},
                onDismiss = {},
            )
            // 模型未配 + 目标 token 越界（0 不在 200–8000 内）⇒ 红框报错、「立即压缩」两条禁用理由同时成立
            CompressDialog(
                targetTokens = 0,
                keepPercent = 30,
                modelReady = false,
                onParamsChange = { _, _ -> },
                onCompressNow = {},
                onDismiss = {},
            )
        }
    }
}
