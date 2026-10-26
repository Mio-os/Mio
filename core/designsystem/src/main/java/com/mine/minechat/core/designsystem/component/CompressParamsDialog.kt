package com.mine.minechat.core.designsystem.component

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 上下文压缩弹窗的**文案槽**（文案留在各 feature 的 strings，组件不持业务词——同 [ConfirmDialog] 的口径）。
 *
 * [compressNowLabel] / [modelRequiredNote] 非空才出现「立即压缩」那一支（会话级用；全局种子没有该动作）。
 */
data class CompressDialogLabels(
    val title: String,
    val targetLabel: String,
    val targetHint: String,
    val keepLabel: String,
    val keepHint: String,
    val doneLabel: String,
    val requiredError: String,
    val rangeErrorFormat: String,
    val compressNowLabel: String? = null,
    val modelRequiredNote: String? = null,
)

/**
 * 上下文压缩弹窗（§1 两次法则上提：聊天配置面板「上下文压缩」与全局配置页共用同此一件）。
 *
 * 形态 = 用户 2026-09-28 拍板的那一版，**两个直接输入的数字框**：
 * ①「摘要目标 token」（压到多大 / 兼作门禁④的加数）②「保留比例」（压完按 token 留窗口的百分之几）。
 * 只有**两个框都合法**（可解析 + 落区间）才回传 [onParamsChange]——任一项空着/越界 ⇒ 该框标红 + 不写库
 * （写库与显示分叉是最难自查的形态）；输入只收 `0-9`，报错只剩「空着」与「越界」两种。
 *
 * 区间由调用方给（取值域常量住 `core:model`，组件不写死数字）；两个方向都夹在 0 以上。
 */
@Composable
fun CompressParamsDialog(
    labels: CompressDialogLabels,
    targetTokens: Int,
    keepPercent: Int,
    targetRange: IntRange,
    keepRange: IntRange,
    onParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit,
    onDismiss: () -> Unit,
    compressNowEnabled: Boolean = true,
    onCompressNow: (() -> Unit)? = null,
) {
    var targetText by remember(targetTokens) { mutableStateOf(targetTokens.toString()) }
    var keepText by remember(keepPercent) { mutableStateOf(keepPercent.toString()) }
    val targetError = fieldError(targetText, targetRange, labels)
    val keepError = fieldError(keepText, keepRange, labels)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(labels.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                CompressIntField(
                    label = labels.targetLabel,
                    value = targetText,
                    hint = labels.targetHint,
                    error = targetError,
                    onValueChange = {
                        targetText = it
                        commitCompress(targetText, keepText, targetRange, keepRange, onParamsChange)
                    },
                )
                CompressIntField(
                    label = labels.keepLabel,
                    value = keepText,
                    hint = labels.keepHint,
                    error = keepError,
                    onValueChange = {
                        keepText = it
                        commitCompress(targetText, keepText, targetRange, keepRange, onParamsChange)
                    },
                )
                val note = labels.modelRequiredNote
                if (note != null && !compressNowEnabled) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(labels.doneLabel) }
        },
        dismissButton = if (labels.compressNowLabel != null && onCompressNow != null) {
            {
                TextButton(
                    onClick = {
                        onCompressNow()
                        onDismiss()
                    },
                    // 任一框非法 ⇒ 屏上的值与库里的值不是一回事，此时压缩会用「看不见的旧值」，故禁用
                    enabled = compressNowEnabled && targetError == null && keepError == null,
                ) {
                    Text(labels.compressNowLabel)
                }
            }
        } else {
            null
        },
    )
}

/** 必填数字输入框：[error] 非空 = 标红并把报错顶掉 [hint]（同一行位置，避免报错时高度跳变）。 */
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

/** 报错口径：空 = [CompressDialogLabels.requiredError]；能解析但越界 = [CompressDialogLabels.rangeErrorFormat] 带入区间。 */
private fun fieldError(text: String, range: IntRange, labels: CompressDialogLabels): String? {
    val parsed = text.toIntOrNull() ?: return labels.requiredError
    return if (parsed in range) null else String.format(labels.rangeErrorFormat, range.first, range.last)
}

/** 两项都合法才回传（缺一即静默不动库）。 */
private fun commitCompress(
    targetText: String,
    keepText: String,
    targetRange: IntRange,
    keepRange: IntRange,
    onParamsChange: (Int, Int) -> Unit,
) {
    val target = targetText.toIntOrNull()?.takeIf { it in targetRange } ?: return
    val keep = keepText.toIntOrNull()?.takeIf { it in keepRange } ?: return
    onParamsChange(target, keep)
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun CompressParamsDialogPreview() {
    MineChatTheme {
        CompressParamsDialog(
            labels = CompressDialogLabels(
                title = "上下文压缩",
                targetLabel = "摘要目标 token",
                targetHint = "压到多大（200–8000）",
                keepLabel = "保留比例",
                keepHint = "压完保留多少（5–90）",
                doneLabel = "完成",
                requiredError = "必填",
                rangeErrorFormat = "需在 %1\$d–%2\$d 之间",
            ),
            targetTokens = 1000,
            keepPercent = 30,
            targetRange = 200..8000,
            keepRange = 5..90,
            onParamsChange = { _, _ -> },
            onDismiss = {},
        )
    }
}
